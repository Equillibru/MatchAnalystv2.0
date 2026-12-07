// Agent tool definitions, moved from AgentData.toolsJson() so the APK no longer carries them.
// The app still RUNS the tools (they read data already on the phone); it only stops defining them.
import type Anthropic from "npm:@anthropic-ai/sdk@^0.137.0";

export const PICK_CODES = ["1", "X", "2", "1X", "X2", "12", "o25", "btts"] as const;

export const AGENT_TOOL_NAMES = new Set(["list_competitions", "scan_competition", "find_match", "propose_bet"]);

export const AGENT_TOOLS: Anthropic.Tool[] = [
  {
    name: "list_competitions",
    description: "List the competitions that have upcoming matches loaded in the app, with match counts.",
    input_schema: { type: "object", properties: {} },
  },
  {
    name: "scan_competition",
    description:
      'Scan one competition (or "all") for the next days. Returns each match with fixture_id and every market: pick code, ' +
      "Shared forecast chance, bookmaker quote and value (chance x quote - 1; above 0 means the quote beats the forecast).",
    input_schema: {
      type: "object",
      properties: {
        competition: { type: "string", description: 'Competition name or part of it, e.g. "Premier League", or "all"' },
        days_ahead: { type: "integer", description: "1 to 14, default 7" },
      },
      required: ["competition"],
    },
  },
  {
    name: "find_match",
    description: 'Find an upcoming match by team name ("Arsenal" or "Arsenal v Chelsea"). Returns the same data as scan_competition.',
    input_schema: {
      type: "object",
      properties: { query: { type: "string" } },
      required: ["query"],
    },
  },
  {
    name: "propose_bet",
    description:
      "Show the user a bet they can add to their bet slip with one tap. Use it for every bet you recommend. type single_match = " +
      "several picks in ONE match; multi_match = picks across two or more matches. Each leg is a fixture_id and a pick code " +
      `(${PICK_CODES.join(", ")}). The app checks it and answers with the combined chance, or with problems to fix.`,
    input_schema: {
      type: "object",
      properties: {
        type: { type: "string", enum: ["single_match", "multi_match"] },
        title: { type: "string", description: 'Short name, e.g. "Safer Saturday treble"' },
        legs: {
          type: "array",
          items: {
            type: "object",
            properties: {
              fixture_id: { type: "integer" },
              pick: { type: "string", enum: [...PICK_CODES] },
            },
            required: ["fixture_id", "pick"],
          },
        },
        risk: { type: "string", enum: ["low", "medium", "high"] },
        reasoning: { type: "string", description: "Two or three short sentences, using only numbers from the tools" },
      },
      required: ["type", "legs", "reasoning"],
    },
  },
];
