# NOTES_AI — AI & scheduling agent

## Files
- `ai/ClaudeAnalyst.kt` — `ClaudeAnalyst(settings: SettingsStore) : AiAnalyst`
- `work/DefaultScanRunner.kt` — `DefaultScanRunner(context, football, engine, learner, ai, tracker, scans) : ScanRunner`
- `work/WorkManagerScanScheduler.kt` — `WorkManagerScanScheduler(context) : ScanScheduler`
- `work/ScanWorker.kt` — CoroutineWorker for scheduled and run-now scans
- `work/SettlementWorker.kt` — CoroutineWorker that settles bets/suggestions and runs the learner (also top-level `LegOutcome`)
- `work/Notifications.kt` — channels `alerts` (HIGH) and `results` (DEFAULT), `showSuggestionAlert`, `showResults`

## Claude Messages API (verified 2026-11-09 against platform.claude.com/docs — docs.claude.com redirects there)
- `POST https://api.anthropic.com/v1/messages`
- Headers: `x-api-key`, `anthropic-version: 2023-06-01`, `content-type: application/json`
- Body sent: `{"model": settings.claudeModel, "max_tokens": 1500, "system": "<rules>", "messages": [{"role":"user","content":"<text + compact JSON>"}]}`
  (`system` as a plain string; `content` as a plain string — both documented forms.)
- Response read: `content[]` blocks where `type == "text"` → `text` (concatenated). `stop_reason` checked:
  `"refusal"` → null; `"max_tokens"` → a "(Review cut short)" line is appended.
- Errors: `{"type":"error","error":{"type":"...","message":"..."},"request_id":"..."}` with HTTP 400/401/402/403/404/409/413/429/500/504/529.
  Logged (tag `ClaudeAnalyst`) and `review()` returns null. No retry inside the app (a scan just goes without review).
- Pricing (per million tokens, docs, Nov 2026): Sonnet 5.5 $2 in / $10 out; Haiku 5.5 $0.10 / $0.50; Opus 5.5 $4 / $20.
  A review is ~3–8k input tokens and ≤1.5k output → roughly $0.01–0.04 on Sonnet, <$0.005 on Haiku, $0.03–0.08 on Opus (approximate).
- `enrichNews()` returns null in v1: there is no licensed news-text source to feed Claude, and Claude must not invent news.

## Behaviour notes
- Runner caps at 25 fixtures (SCHEDULED, kickoff in the future, sorted by kickoff). matchInput errors skip that fixture with a note;
  if every fixture fails, the first error is returned. `missingKey` errors become "Add your <provider> key in Settings. (<message>)".
- Runner overload `run(request, notify, alertThreshold, alertTitle)` carries the schedule threshold; the interface `run()` uses 0.70.
  "Probability" for alerts = max of single, alternatives, same-game builder combined, multi builders combined.
- Runner does NOT check `settings.notificationsEnabled` (it has no SettingsStore); workers pass `notify = notify && settings.notificationsEnabled`.
  If the UI calls `runner.run(..., notify = true)` directly, it should check that setting itself.
- Scheduler: periodic 24 h per enabled schedule, unique name `scan-<id>`, tag `scan-schedule`, `ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE`
  (initial delay always recomputed to the next hh:mm in `ZoneId.systemDefault()`). Removed/disabled schedules are cancelled using
  the ids remembered in private SharedPreferences `work_scheduler`. Periodic work drifts a little over days (Doze/flex);
  re-calling `syncSchedules` (e.g. on app open) re-anchors it. UI should call `syncSchedules(all)` after every schedule change.
- Settlement: unique periodic `settlement-check` every 6 h, policy KEEP, network CONNECTED.
- Run-now: OneTimeWorkRequest with the ScanRequest JSON in input Data (instruction trimmed if JSON > 8 000 bytes).
  The worker always posts a "Scan ready"/"Scan failed" result notification for run-now scans (an alert if above 70%).
- Workers retry at most 2 times for transient-looking errors (timeouts/network/429/5xx); missing keys fail immediately with a notification.

## Settlement rules (never guess)
- Only legs whose kickoff is > 2.5 h ago are looked up; at most 30 `football.result()` lookups per run (quota).
- Settled from the final score: MATCH_RESULT (1/X/2), DOUBLE_CHANCE (1X/X2/12), TOTAL_GOALS (Over/Under, line from `line` or pick text),
  BTTS (Yes/No), TEAM_GOALS (team resolved from full name, "Home"/"Away", or unambiguous 3-letter prefix).
  Whole-line push → VOID; quarter lines → stay PENDING ("settle manually").
- All other markets (corners, cards, shots, fouls, saves, player props) stay PENDING with a note, because the gateway exposes no statistics.
- POSTPONED/CANCELLED → bet leg stays PENDING with a note (bookmaker rules differ); suggestions drop that selection from learning.
- Bet: any LOST leg → LOST (return 0); all VOID → VOID (return = stake); all decided, none void → WON (stake × bet.odds);
  mixed void → WON with odds recomputed from the winning legs' prices if all known, else PENDING with "enter the return manually".
  `balanceAfter` is left untouched (TrackerRepository computes balance).
- Learning rows: every settled WON/LOST selection of recent (≤14 days) SuggestionSets (deduped by fixture+market+pick+line),
  plus legs of bets that are NOT linked to a suggestion and have a probability. Dedupe keys are stored in SharedPreferences `settlement`.
  Then `learner.update` → `scans.saveLearnedParams`, and a "Results settled" notification with up to 2 lessons.

## Contract gaps / requests for the PM
1. `ScanRunner.run` has no alert-threshold parameter → worked around with a `DefaultScanRunner` overload (ScanWorker casts).
2. `ScanRepository` has no `request(id)` loader → run-now passes the ScanRequest JSON in WorkManager Data instead of an id.
3. `ScanRepository` has no `schedule(id)` → ScanWorker reads `schedules().first()` and filters.
4. `FootballDataGateway` exposes no fixture statistics (corners/cards/SOT/...) → those legs cannot be auto-settled. Suggest adding
   `suspend fun statistics(fixture: Fixture): DataResult<Map<String, Pair<Int?, Int?>>>` or similar.
5. `FootballDataGateway.result(fixture)` needs a Fixture; settlement only has `fixtureId`, `matchLabel` and `kickoff`, so it passes a
   stub Fixture (empty competition, team ids "", team names split from "Home v Away", `providerIds` from the id prefix, e.g.
   `"fd:123"` → `{"fd":"123"}`). The DATA agent's `result()` must work from `fixture.id` alone.
6. `SuggestionSet` has no "settled" flag and `SettledSelection.flags` has no source on stored suggestions (MatchAnalysis flags are not
   persisted) → flags are recorded as empty; settlement progress is tracked in SharedPreferences.
7. `Selection.pick` format for BTTS/TEAM_GOALS/TOTAL_GOALS is not fixed by the contract. Settlement accepts "Over 2.5"/"Under 2.5",
   "O2.5", "BTTS Yes"/"Yes"/"No", team name or "Home"/"Away" prefix; anything else stays PENDING.
8. No `ScanWorker` re-sync after reboot is needed (WorkManager persists jobs), but the UI should call `syncSchedules` on schedule edits.
9. CoroutineWorker has a ~10 min execution limit; 25 fixtures × several provider calls with the football-data.org 10 req/min limit
   could approach it if the DATA layer throttles by sleeping. If so, lower `DefaultScanRunner.MAX_FIXTURES`.

---

## Bug-fix round 2026-11-09: "Scan does not work" (Samsung S22 Ultra, Android 14)

### Root causes, most likely first
1. **The parser kept only the first time word (PM-confirmed).** "Nations League, tomorrow, this weekend, this week" became tomorrow only
   (Tue 10 Nov), but the Nations League games start Thu 12 Nov, so the user saw "No upcoming fixtures".
   Fixed in `engine/DefaultInstructionParser.timeWindow`:
   - every matched expression (date, tonight, today, tomorrow, weekend, next N days, next week, this week) is collected and their union is used;
   - the union is capped at 14 days (`MAX_SPAN_DAYS`) and never starts in the past;
   - past-only dates fall back to now..+2 days;
   - tests added: `severalTimeWordsGiveTheirUnion`, `windowIsCappedAtFourteenDaysAndNeverInThePast`.
2. **The "no fixtures" message hid the real reason.** The gateway's per-competition warnings were dropped: the API-Football
   free plan refusing season 2026, unknown competition, wrong sport key, quota. Now the runner's message gives the exact local window
   (e.g. "No Nations League fixtures between Mon 9 Nov 19:00 and Sun 15 Nov 23:59.") plus up to 8 data-source notes.
   - If fixtures were found but all have started or been postponed, it says so.
   - If none of the user-chosen fixtureIds were found, it says that.
3. **The API-Football free plan blocks the current season (2026).** For UEFA Nations League, Europa League and Conference League
   (no football-data.org coverage), fixtures then come only from The Odds API. That works only if the sport key is right; the keys were checked
   on the-odds-api.com sports list on 2026-11-09, see "For DATA". Users now see this through the warnings and Diagnostics.
4. **Slow scans looked like failures.** football-data.org allows 10 requests/minute, and `fdMatchInput` needs about 3 per fixture, so 25 fixtures
   take about 7 minutes. The UI said "This can take a minute".
   - The runner now stops starting new fixtures after 6 minutes, adds a note, and returns what it has.
   - It also exposes `DefaultScanRunner.progress: StateFlow<String?>` for the UI.
5. **The new competitions were not recognised.** "Belgian Pro League", "Romanian SuperLiga", "Turkish Super Lig" and "Greek Super League" are now in
   `DEFAULT_COMPETITIONS`, but the parser and `data/remote/Competitions.kt` did not know them, so the gateway said "Unknown competition … skipped".
   The parser aliases are added; Competitions.kt is for DATA.
6. **The status filter was too strict.** The runner only accepted `SCHEDULED` with a future kickoff. Now `isUpcoming` accepts any status
   except FINISHED, CANCELLED or POSTPONED when the kickoff is in the future, and SCHEDULED up to 15 minutes after kickoff.
7. **Some failures were silent.** The AI review returned null without a reason. `ClaudeAnalyst.lastError` now feeds the note, for example
   "AI review not available: HTTP 404 not_found_error: … model name not found; reset the Claude model …".

### Other checks (no bug found)
- **Main thread:** OkHttp runs on `Dispatchers.IO`, both in `data/remote/Http.get` and in `ClaudeAnalyst.call`. `ScanViewModel` also wraps
  `runner.run` in `withContext(Dispatchers.IO)`. No NetworkOnMainThreadException is possible.
- **Engine:** reviewed for crashes.
  - OddsMath rejects odds ≤ 1.0. Lambdas are clamped to [0.15, 4.5], so the score-matrix sums are never 0.
  - Calibrator checks bin sizes. `efficiency()` clamps p. Kotlin's `Double.compareTo` is total, so sorting with NaN never throws.
  - Empty analyses give a SuggestionSet with notes.
  - No engine edits were needed for crashes.
  - Not a crash, but a data issue: NaN inputs from providers would spread silently. DATA should keep never emitting NaN.
- **Fixtures but no odds:** the engine still returns a set. Singles need a real price, so a note explains why there is no single.

### Runner behaviour now (`work/DefaultScanRunner.kt`)
- **Stages:** each stage is wrapped (load tournament → save request → fixtures → per fixture `matchInput` + `analyse` → suggest → AI → save → notify).
  - A failure that stops the scan returns `DataResult.Err("<stage> failed: <reason>")`.
  - Problems that affect only one fixture, the AI or a notification become notes on the set.
  - Everything is logged with tag `"Scan"`.
- **Fixture selection:** with `request.fixtureIds` non-empty, exactly those fixtures from the request window are analysed (cap 40), and any missing ones are noted.
  Otherwise the first 25 upcoming fixtures are analysed.
- **Empty result:** if there is no single and no builders, the set is still saved, with the first note
  "No picks passed the rules: N matches analysed, M excluded …". Notes are capped at 80, and `Ok.warnings` = the set's notes.
- **Window:** from = max(request.from, now − 30 min); if to ≤ from, to = from + 2 days.

### Diagnostics
`object com.rk.betanalyst.work.ScanDiagnostics` with **`suspend fun run(container: AppContainer): List<String>`**. Each line is prefixed `OK:` / `WARN:` / `FAIL:` / `INFO:`.
It never throws (except coroutine cancellation). It checks:
- keys (set, stray spaces) and the active tournament and balance;
- the parser window for "this week";
- `football.quotas()`, which makes no network call;
- one `football.fixtures(allowedCompetitions, now, now+7d)` call, cached and reused by the next scan, with per-competition counts and the reason when a competition has 0;
- a Claude ping (`ClaudeAnalyst.ping()`, max_tokens = 1);
- notification permission, the in-app notifications switch, battery optimisation and enabled schedules.

The scheduler exposes `val context: Context` for it.

### For DATA
1. **Add the 4 new competitions to `data/remote/Competitions.kt`**, or the gateway skips them as "Unknown competition".
   Odds API sport keys were verified on the-odds-api.com/sports-odds-data/sports-apis.html on 2026-11-09. The API-Football league ids are from memory, please verify:
   - Belgian Pro League: AF 144, odds `soccer_belgium_first_div`, aliases "jupiler pro league", "belgian first division a"
   - Turkish Super Lig: AF 203, odds `soccer_turkey_super_league`, aliases "super lig", "süper lig", "trendyol super lig"
   - Greek Super League: AF 197, odds `soccer_greece_super_league`, aliases "super league greece", "super league 1"
   - Romanian SuperLiga: AF 283, **The Odds API has no Romanian key**, so oddsSport = null; aliases "liga 1", "superliga"
   - None of the four is on the football-data.org free tier.
2. **Existing sport keys are confirmed:** `soccer_uefa_nations_league`, `soccer_uefa_europa_league`, `soccer_uefa_europa_conference_league` and `soccer_uefa_champs_league`
   all exist (verified on the page above).
3. **Never emit NaN or Infinity in TeamStats or MarketOdds.** Convert to null instead.
4. **`fdMatchInput` costs 3 football-data.org requests per fixture.** Head-to-head could be skipped when the form caches are cold, or a cheaper
   ordering used, so a 25-fixture scan fits in fewer minutes. Team form is already cached 6 h.
5. **Optional: put the plan refusal in the fixtures warnings.** When `fixtures()` succeeds only through The Odds API because the API-Football plan
   refuses the season, a warning that says "API-Football free plan: current season not available" lets the user see why (the runner now shows warnings).

### For UI
1. **Add a "Run diagnostics" button in Settings** that calls `ScanDiagnostics.run(container)` from `viewModelScope.launch` and lists the lines.
   Colour by prefix: `FAIL:` error, `WARN:` amber, `OK:` normal, `INFO:` muted.
2. **Show the scan error text in full.** It is now multi-line: a header plus "• …" lines with data-source notes.
3. **Optional: show live progress.** `(container.runner as? com.rk.betanalyst.work.DefaultScanRunner)?.progress` is a `StateFlow<String?>`; collect it while running.
   Replace "This can take a minute" with "This can take several minutes (provider rate limits)".
4. **Show the first note prominently.** When a scan returns Ok with no single or builders, `notes[0]` explains why ("No picks passed the rules …").
5. **The scan runs in `viewModelScope`,** so leaving the screen or the process dying on Samsung's aggressive background limits cancels it.
   For a long scan, `container.scheduler.runNow(request)` is the alternative: WorkManager posts a "Scan ready" notification that opens the suggestion.
6. **The calendar can send `ScanRequest.fixtureIds`;** the runner honours them (max 40).

---

## Round 2026-11-10: AI web research to optimise builders

### Web search tool (verified 2026-11-10 at platform.claude.com/docs/en/agents-and-tools/tool-use/web-search-tool)
- **Tool sent:** `{"type":"web_search_20250305","name":"web_search","max_uses":N}` in `tools`.
  - This is the basic version and works on all models.
  - `web_search_20260209` (dynamic filtering) defaults `allowed_callers` to code execution, so it is not used.
  - Optional params, not used: `allowed_domains` / `blocked_domains` (never both, or HTTP 400), `user_location` (`type:"approximate"`).
  - No beta header is needed. Request headers are unchanged.
- **Response blocks:**
  - `server_tool_use` (`input.query`).
  - `web_search_tool_result` with `content` = list of `web_search_result{url,title,page_age,encrypted_content}`.
    On error, `content` is a single object `web_search_tool_result_error{error_code}` (too_many_requests, invalid_tool_input,
    max_uses_exceeded, query_too_long, request_too_large, unavailable), still HTTP 200.
  - `text` blocks may carry `citations[]` of type `web_search_result_location{url,title,cited_text,encrypted_index}`.
- **Usage:** `usage.server_tool_use.web_search_requests` counts the searches.
- **stop_reason `pause_turn`:** handled by sending the assistant `content` back unchanged, up to 3 turns.
- **Errors:** org-level "web search disabled" comes back as HTTP 400 `invalid_request_error`, which Diagnostics reports.
- **Pricing:** **$10 per 1,000 searches** ($0.01 each), plus normal token prices. Search results count as input tokens. Failed searches are not billed.

### Implementation
- **`ai/ClaudeAnalyst(settings, context: Context? = null)`.** `AppContainer`'s `ClaudeAnalyst(settings)` still compiles.
  **PM: please change AppContainer to `ClaudeAnalyst(settings, appContext)`.** Without a context, the budget, spend and research cache live in memory only.
- **`research(input, instruction)`:**
  - Order of checks: 6 h cache (memory + SharedPreferences `ai_research_cache`), key, `researchEnabled`, `overBudget`.
  - Then one Messages call with web_search (`max_uses = maxSearchesPerFixture`, `max_tokens` 2000) and a strict-JSON system prompt.
  - The JSON is extracted with `ResearchParser.extractJsonObject`: brace matching that respects strings, tried on the last text block, then on all text.
  - It is validated by `ResearchParser.toInsight`:
    - an adjustment needs a key in the candidate list, a finite non-zero delta clamped to ±0.05, a reason, and an http(s) source URL that Claude actually retrieved (citation or search-result URL);
    - confidence is clamped to 0..1;
    - `coachAppointed` "YYYY-MM-DD" maps to `coachChangedAt` (UTC midnight), ignored if in the future;
    - `sources` = citation URLs plus the URLs backing kept adjustments.
  - On failure `lastResearchError` holds the reason; `lastResearchCostUsd` and `lastResearchCached` are also set.
  - Note: Claude's final JSON text often has no citations of its own, so search-result URLs also count as "retrieved".
- **Candidate keys travel inside `instruction`** as a line `CANDIDATES: MARKET|pick ;; MARKET|pick`, built by `ResearchParser.researchInstruction`.
  The interface has no candidates parameter.
- **`ai/AiSettings(context)`** (SharedPreferences `ai_settings`):
  - `researchEnabled` (true), `maxFixturesResearchedPerScan` (6, 0..25), `maxSearchesPerFixture` (3, 1..10), `monthlyBudgetUsd` (5.0).
  - Spend: `monthSpendUsd()`, `addSpend()`, `resetMonthSpend()`, `overBudget()`, `spendLine()`.
  - Static helpers: `estimateUsd(model, in, out, searches)`, `pricePerMTok(model)`, `usd()`.
  - Spend is recorded from every response's `usage`, for reviews, research and pings. Cache tokens count as normal input (a slight over-estimate).
- **Runner (`DefaultScanRunner`), stage 2b, when `request.useAiResearch`:**
  1. Preliminary `engine.suggest`.
  2. Fixture order: those in the single, same-game builder, alternatives and multi legs first, then the other non-excluded fixtures by their best probability.
     Up to `maxFixturesResearchedPerScan`; 5 min research limit; skipped if the data stage took more than 7 min.
  3. Per fixture: progress "Researching A v B (n/N)…", candidate keys (its legs plus its top selections in result/goals/cards/SOT markets, max 15),
     `ai.research`, then `input.copy(insight, homeNews/awayNews merged)`.
     The merge unions missing players by name, keeps the existing coach date first, and prefixes AI notes with "News: ".
  4. Re-analyse that fixture, then the final suggest.
  5. Stops early on budget or `HTTP 40x` errors.
  - Notes, all with "News: " lines and plain URLs: researched fixtures (nudges, confidence, source count), summary, motivation,
    each nudge with its reason, sources; plus research problems, the cost this scan and the month's spend.
  - The review prompt now receives the "News:" notes as `researchedNews`.
- **SettlementWorker:** adds `"AI_ADJ"` to `SettledSelection.flags` when a selection has a reason starting with "News:" or "AI_ADJ".
- **ScanDiagnostics:** after a successful Claude ping, `claude.researchPing()` makes one web-search request (`max_uses = 1`, max_tokens 120).
  It reports OK, FAIL (e.g. web search disabled for the org) or "did not search", then the month's spend and the research limits.

### Cost estimates (approximate)
- **Per researched fixture:** search results add about 3–8k input tokens per search. With 3 searches the input is about 15–30k tokens
  (the UI's 15k is the low end), output about 1–1.5k, plus 3 × $0.01 for the searches.
  | Model | Approx. cost per fixture |
  |---|---|
  | Haiku 5.5 | ≈ $0.03–0.04 (mostly the searches) |
  | Sonnet 5.5 (default) | ≈ $0.07–0.10 (up to ~$0.15 with long results) |
  | Opus 5.5 | ≈ $0.12–0.20 |
- **Per scan:** with 6 researched fixtures on Sonnet, about $0.40–0.90, plus the review (~$0.02). The default $5 monthly budget covers about 6–12 researched scans.
- **Cache:** fixtures researched again within 6 h are free.
- **Diagnostics check:** about $0.01–0.02.

### PM / contract needs
1. AppContainer: `ClaudeAnalyst(settings, appContext)`, so the budget, spend and cache persist.
2. Optional: an explicit `candidates: List<String>` parameter on `AiAnalyst.research`, instead of the CANDIDATES line inside `instruction`.
3. ENGINE: please mark AI-adjusted selections with a reason starting with "News:"; SettlementWorker relies on it for "AI_ADJ".
   Scale each nudge by `insight.confidence`. The runner's notes show the nudge "before confidence scaling".
4. UI: AI settings screen fields = the `AiSettings` properties, plus `resetMonthSpend()` and `spendLine()`.
   The research cache ignores which candidates were asked for, so a re-scan within 6 h reuses the earlier nudges.
