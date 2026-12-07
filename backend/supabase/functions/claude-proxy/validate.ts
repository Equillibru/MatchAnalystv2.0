// Input validation for the proxy. The client chooses neither the model, the system prompt, the tools nor max_tokens:
// it only sends task data. Agent history is checked so the client cannot smuggle in a system role or foreign tools.
import { AGENT_TOOL_NAMES } from "./tools.ts";

export const LIMITS = {
  bodyBytes: 200_000,
  inputChars: 60_000,
  agentMessages: 40,
  maxSearches: 5,
};

export type Task =
  | { task: "ping" }
  | { task: "review"; input: string }
  | { task: "research"; input: string; max_searches: number }
  | { task: "agent"; today: string; messages: unknown[] };

export class BadRequest extends Error {}

const USER_BLOCKS = new Set(["text", "tool_result"]);
const ASSISTANT_BLOCKS = new Set(["text", "tool_use", "thinking", "redacted_thinking"]);

function checkMessages(messages: unknown): unknown[] {
  if (!Array.isArray(messages) || messages.length === 0) throw new BadRequest("messages must be a non-empty array");
  if (messages.length > LIMITS.agentMessages) throw new BadRequest("too many messages");
  messages.forEach((m, i) => {
    // deno-lint-ignore no-explicit-any
    const msg = m as any;
    if (msg === null || typeof msg !== "object") throw new BadRequest(`message ${i} is not an object`);
    const keys = Object.keys(msg);
    if (keys.some((k) => k !== "role" && k !== "content")) throw new BadRequest(`message ${i} has extra fields`);
    if (msg.role !== "user" && msg.role !== "assistant") throw new BadRequest(`message ${i}: role must be user or assistant`);
    if (i === 0 && msg.role !== "user") throw new BadRequest("the first message must be from the user");
    if (typeof msg.content === "string") {
      if (msg.role !== "user") throw new BadRequest(`message ${i}: assistant content must be blocks`);
      return;
    }
    if (!Array.isArray(msg.content) || msg.content.length === 0) throw new BadRequest(`message ${i}: content must be blocks`);
    const allowed = msg.role === "user" ? USER_BLOCKS : ASSISTANT_BLOCKS;
    // deno-lint-ignore no-explicit-any
    msg.content.forEach((b: any, j: number) => {
      if (b === null || typeof b !== "object" || !allowed.has(b.type)) {
        throw new BadRequest(`message ${i} block ${j}: type not allowed`);
      }
      if (b.type === "tool_use" && !AGENT_TOOL_NAMES.has(b.name)) throw new BadRequest(`message ${i} block ${j}: unknown tool`);
      if (b.type === "tool_result" && Array.isArray(b.content)) {
        // deno-lint-ignore no-explicit-any
        if (b.content.some((c: any) => c?.type !== "text")) throw new BadRequest(`message ${i} block ${j}: tool results are text only`);
      }
    });
  });
  // deno-lint-ignore no-explicit-any
  if ((messages[messages.length - 1] as any).role !== "user") throw new BadRequest("the last message must be from the user");
  return messages;
}

export function parseTask(raw: string): Task {
  if (raw.length > LIMITS.bodyBytes) throw new BadRequest("request too large");
  let body: Record<string, unknown>;
  try {
    body = JSON.parse(raw);
  } catch {
    throw new BadRequest("body is not JSON");
  }
  if (body === null || typeof body !== "object" || Array.isArray(body)) throw new BadRequest("body must be an object");
  const str = (v: unknown, name: string) => {
    if (typeof v !== "string" || v.trim() === "") throw new BadRequest(`${name} must be a non-empty string`);
    if (v.length > LIMITS.inputChars) throw new BadRequest(`${name} too long`);
    return v;
  };
  switch (body.task) {
    case "ping":
      return { task: "ping" };
    case "review":
      return { task: "review", input: str(body.input, "input") };
    case "research": {
      const n = body.max_searches === undefined ? 3 : Number(body.max_searches);
      if (!Number.isInteger(n) || n < 1 || n > LIMITS.maxSearches) throw new BadRequest(`max_searches must be 1..${LIMITS.maxSearches}`);
      return { task: "research", input: str(body.input, "input"), max_searches: n };
    }
    case "agent": {
      const today = str(body.today, "today");
      if (today.length > 60 || /[\n`$]/.test(today)) throw new BadRequest("today is not a date");
      return { task: "agent", today, messages: checkMessages(body.messages) };
    }
    default:
      throw new BadRequest("task must be ping, review, research or agent");
  }
}
