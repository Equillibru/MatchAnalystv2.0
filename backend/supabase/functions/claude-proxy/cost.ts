// USD cost of one Messages API response, for api_spend_log. Prices per million tokens (Anthropic first-party, Dec 2026).
// Unknown models are priced at the most expensive row so the budget errs on the safe side.
const PRICES: Record<string, { input: number; output: number; cacheRead: number }> = {
  "claude-haiku-5-5": { input: 0.10, output: 0.50, cacheRead: 0.01 },
  "claude-sonnet-5-5": { input: 2.00, output: 10.00, cacheRead: 0.10 },
  "claude-sonnet-5": { input: 2.00, output: 10.00, cacheRead: 0.20 },
  "claude-opus-5-5": { input: 4.00, output: 20.00, cacheRead: 0.20 },
  "claude-opus-5": { input: 5.00, output: 25.00, cacheRead: 0.50 },
  "claude-opus-4-8": { input: 5.00, output: 25.00, cacheRead: 0.50 },
};
const FALLBACK_PRICE = { input: 10.00, output: 50.00, cacheRead: 1.00 };
const WEB_SEARCH_USD = 10 / 1000;

export interface UsageLike {
  input_tokens: number;
  output_tokens: number;
  cache_read_input_tokens?: number | null;
  cache_creation_input_tokens?: number | null;
  server_tool_use?: { web_search_requests?: number | null } | null;
}

export function costUsd(model: string, u: UsageLike): number {
  const p = PRICES[model] ?? FALLBACK_PRICE;
  const tokens = (u.input_tokens + (u.cache_creation_input_tokens ?? 0) * 1.25) * p.input +
    (u.cache_read_input_tokens ?? 0) * p.cacheRead + u.output_tokens * p.output;
  return tokens / 1_000_000 + (u.server_tool_use?.web_search_requests ?? 0) * WEB_SEARCH_USD;
}
