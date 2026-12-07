// claude-proxy: the only path from the app to Claude.
//
// Why: the APK used to carry the Anthropic key (user-entered), both system prompts and the agent's tool set, and called
// api.anthropic.com directly. Anything in the APK can be extracted, so the prompts and key now live here only.
//
// Every request must pass, in order:
//   1. a valid Supabase session (Authorization: Bearer <user JWT>),
//   2. the 0010 allowlist (the user's session can read app_config only when private.is_approved() is true),
//   3. Play Integrity (X-Integrity-Token bound to this user and body; see integrity.ts), unless INTEGRITY_MODE=off,
//   4. the budget: the monthly cap in app_config.claude_monthly_cap_eur and a per-user hourly request limit.
// Each Claude call is logged to api_spend_log (provider anthropic) with the service role.
//
// Secrets (supabase secrets set ...): ANTHROPIC_API_KEY, PLAY_INTEGRITY_SA_JSON, ALLOWED_CERT_SHA256 (comma list).
// Settings: INTEGRITY_MODE (enforce | off, default enforce), ALLOW_SIDELOAD (true | false, default true),
// CLAUDE_MODEL (default claude-sonnet-5-5, the app's current default), PER_USER_HOURLY (default 30), EUR_PER_USD (default 0.92).
// SUPABASE_URL, SUPABASE_ANON_KEY and SUPABASE_SERVICE_ROLE_KEY are provided by the Edge runtime.

import Anthropic from "npm:@anthropic-ai/sdk@^0.137.0";
import { createClient } from "npm:@supabase/supabase-js@^2.120.0";
import { agentSystem, RESEARCH_SYSTEM, REVIEW_SYSTEM } from "./prompts.ts";
import { AGENT_TOOLS } from "./tools.ts";
import { checkVerdict, decodeToken, requestHash } from "./integrity.ts";
import { BadRequest, parseTask, type Task } from "./validate.ts";
import { costUsd } from "./cost.ts";

const env = (k: string, d?: string) => Deno.env.get(k) ?? d;
const PACKAGE = "com.rk.betanalyst";
const MODEL = env("CLAUDE_MODEL", "claude-sonnet-5-5")!;
const PER_USER_HOURLY = Number(env("PER_USER_HOURLY", "30"));
const EUR_PER_USD = Number(env("EUR_PER_USD", "0.92"));
const MAX_SEARCH_TURNS = 3;

const anthropic = new Anthropic({ apiKey: env("ANTHROPIC_API_KEY") });
const admin = createClient(env("SUPABASE_URL")!, env("SUPABASE_SERVICE_ROLE_KEY")!, { auth: { persistSession: false } });

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });

// One opaque refusal for every auth/attestation failure, so a prober learns nothing about which check failed.
const DENIED = () => json(403, { error: "FORBIDDEN" });

async function authorise(req: Request, raw: string): Promise<string | Response> {
  const jwt = req.headers.get("authorization")?.replace(/^Bearer\s+/i, "");
  if (!jwt) return DENIED();
  const userClient = createClient(env("SUPABASE_URL")!, env("SUPABASE_ANON_KEY")!, {
    global: { headers: { Authorization: `Bearer ${jwt}` } },
    auth: { persistSession: false },
  });
  const { data: u, error } = await userClient.auth.getUser(jwt);
  if (error || !u?.user) return DENIED();
  const userId = u.user.id;

  // 0010: app_config is visible to approved accounts only.
  const { data: cfg } = await userClient.from("app_config").select("id").limit(1);
  if (!cfg || cfg.length !== 1) return DENIED();

  if (env("INTEGRITY_MODE", "enforce") !== "off") {
    const token = req.headers.get("x-integrity-token");
    if (!token) return DENIED();
    try {
      const payload = await decodeToken(token, PACKAGE, JSON.parse(env("PLAY_INTEGRITY_SA_JSON")!));
      const v = checkVerdict(payload, {
        packageName: PACKAGE,
        allowedCertDigests: (env("ALLOWED_CERT_SHA256", "") ?? "").split(",").filter(Boolean),
        allowSideload: env("ALLOW_SIDELOAD", "true") === "true",
        maxAgeMs: 5 * 60_000,
      }, await requestHash(userId, raw), Date.now());
      if (!v.ok) {
        console.warn(`integrity refused for ${userId}: ${v.reason}`);
        return DENIED();
      }
    } catch (e) {
      console.error(`integrity check failed: ${(e as Error).message}`);
      return json(503, { error: "INTEGRITY_UNAVAILABLE" });
    }
  }
  return userId;
}

async function budgetError(userId: string): Promise<Response | null> {
  const monthStart = new Date();
  monthStart.setUTCDate(1);
  monthStart.setUTCHours(0, 0, 0, 0);
  const [{ data: cap }, { data: spent }, { count }] = await Promise.all([
    admin.from("app_config").select("claude_monthly_cap_eur").single(),
    admin.from("api_spend_log").select("cost_eur").eq("provider", "anthropic").gte("created_at", monthStart.toISOString()),
    admin.from("api_spend_log").select("id", { count: "exact", head: true })
      .eq("provider", "anthropic").eq("user_id", userId)
      .gte("created_at", new Date(Date.now() - 3600_000).toISOString()),
  ]);
  const total = (spent ?? []).reduce((s: number, r: { cost_eur: number }) => s + Number(r.cost_eur), 0);
  if (cap && total >= Number(cap.claude_monthly_cap_eur)) return json(429, { error: "MONTHLY_BUDGET_USED" });
  if ((count ?? 0) >= PER_USER_HOURLY) return json(429, { error: "HOURLY_LIMIT" });
  return null;
}

async function logSpend(userId: string, purpose: string, usage: Anthropic.Usage, usd: number) {
  const { error } = await admin.from("api_spend_log").insert({
    provider: "anthropic",
    purpose,
    user_id: userId,
    input_tokens: usage.input_tokens,
    output_tokens: usage.output_tokens,
    cost_eur: Math.round(usd * EUR_PER_USD * 100000) / 100000,
  });
  if (error) console.error(`spend log failed: ${error.message}`);
}

// Server-side refusal fallback (see the Claude API docs: refusals and fallback). Typed loosely: the field is a beta.
// deno-lint-ignore no-explicit-any
const FALLBACK: any = { betas: ["server-side-fallback-2026-07-01"], fallbacks: "default" };

async function call(userId: string, purpose: string, params: Anthropic.MessageCreateParamsNonStreaming) {
  // deno-lint-ignore no-explicit-any
  const res = await anthropic.beta.messages.create({ ...params, ...FALLBACK } as any) as unknown as Anthropic.Message;
  const usd = costUsd(res.model ?? params.model, res.usage);
  await logSpend(userId, purpose, res.usage, usd);
  return { res, usd };
}

async function run(userId: string, t: Task): Promise<Response> {
  if (t.task === "ping") {
    // Diagnostics: proves session, allowlist, app check, budget and the Anthropic key in one tiny call.
    const { res, usd } = await call(userId, "ping", {
      model: MODEL,
      max_tokens: 16,
      system: "Reply with OK.",
      messages: [{ role: "user", content: "ping" }],
    });
    return json(200, { ok: res.content.some((b) => b.type === "text"), cost_usd: usd });
  }
  if (t.task === "review") {
    const { res, usd } = await call(userId, "review", {
      model: MODEL,
      max_tokens: 1500,
      system: REVIEW_SYSTEM,
      messages: [{ role: "user", content: t.input }],
    });
    const text = res.content.filter((b) => b.type === "text").map((b) => (b as Anthropic.TextBlock).text).join("\n").trim();
    return json(200, { text, stop_reason: res.stop_reason, cost_usd: usd });
  }

  if (t.task === "research") {
    const messages: Anthropic.MessageParam[] = [{ role: "user", content: t.input }];
    const citations = new Set<string>();
    const retrieved = new Set<string>();
    let all = "", last = "", usdTotal = 0, searches = 0, searchError: string | null = null;
    for (let turn = 1; turn <= MAX_SEARCH_TURNS; turn++) {
      const { res, usd } = await call(userId, "research", {
        model: MODEL,
        max_tokens: 2000,
        system: RESEARCH_SYSTEM,
        messages,
        // deno-lint-ignore no-explicit-any
        tools: [{ type: "web_search_20260318", name: "web_search", max_uses: t.max_searches } as any],
      });
      usdTotal += usd;
      searches += res.usage?.server_tool_use?.web_search_requests ?? 0;
      for (const b of res.content) {
        if (b.type === "text") {
          if (b.text.trim()) {
            last = b.text;
            all += b.text + "\n";
          }
          // deno-lint-ignore no-explicit-any
          for (const c of (b.citations ?? []) as any[]) if (c?.url) citations.add(c.url);
        } else if (b.type === "web_search_tool_result") {
          if (Array.isArray(b.content)) for (const r of b.content) retrieved.add(r.url);
          // deno-lint-ignore no-explicit-any
          else searchError = (b.content as any)?.error_code ?? "unknown";
        }
      }
      if (res.stop_reason === "pause_turn" && turn < MAX_SEARCH_TURNS) {
        messages.push({ role: "assistant", content: res.content });
        continue;
      }
      const error = res.stop_reason === "refusal"
        ? "Claude declined the request"
        : all.trim() ? null : (searchError ? `web search error: ${searchError}` : "empty answer");
      return json(200, {
        text: last, all, citations: [...citations], retrieved: [...retrieved, ...citations],
        searches, cost_usd: usdTotal, error,
      });
    }
    return json(200, {
      text: last, all, citations: [...citations], retrieved: [...retrieved, ...citations], searches, cost_usd: usdTotal,
      error: all.trim() ? null : `research did not finish within ${MAX_SEARCH_TURNS} turns`,
    });
  }

  // agent: one model turn; the app runs the tools on its own data and calls again with the results.
  const { res, usd } = await call(userId, "agent", {
    model: MODEL,
    max_tokens: 4096,
    system: agentSystem(t.today),
    tools: AGENT_TOOLS,
    messages: t.messages as Anthropic.MessageParam[],
  });
  return json(200, { content: res.content, stop_reason: res.stop_reason, cost_usd: usd });
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return json(405, { error: "METHOD_NOT_ALLOWED" });
  const raw = await req.text();
  const who = await authorise(req, raw);
  if (who instanceof Response) return who;
  let task: Task;
  try {
    task = parseTask(raw);
  } catch (e) {
    if (e instanceof BadRequest) return json(400, { error: "INVALID_REQUEST", detail: e.message });
    throw e;
  }
  const over = await budgetError(who);
  if (over) return over;
  try {
    return await run(who, task);
  } catch (e) {
    if (e instanceof Anthropic.APIError) {
      console.error(`anthropic ${e.status}: ${e.message}`);
      return json(502, { error: "UPSTREAM", status: e.status ?? null });
    }
    console.error(`proxy error: ${(e as Error).message}`);
    return json(500, { error: "INTERNAL" });
  }
});
