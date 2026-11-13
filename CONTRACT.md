# Bet Analyst — build contract (read before writing code)

Android app, Kotlin 2.0, Jetpack Compose (Material 3), Room, WorkManager, OkHttp + kotlinx.serialization.
No Hilt/Retrofit/Ktor — only the libraries in gradle/libs.versions.toml. Package root: `com.rk.betanalyst`.
Nothing can be compiled in this workspace (Maven is blocked), so write code that compiles first time:
explicit imports, no guessed APIs, no wildcard imports of other agents' packages, prefer simple code.

## Fixed files (PM-owned, do not edit)
- `core/Models.kt`, `core/Contracts.kt`, `core/AppContainer.kt`, `BetAnalystApp.kt`, `AndroidManifest.xml`, Gradle files.
- If you need a change there, write it in `NOTES_<AGENT>.md` at the project root and work around it.

## Ownership
| Agent | Package(s) | Must provide (exact names) |
|---|---|---|
| UI | `ui/` | `ui.MainActivity` (ComponentActivity, gets container via `(application as BetAnalystApp).container`), all screens |
| DATA | `data/`, `data/remote/` | `data.AppDatabase` (with `companion fun get(context): AppDatabase`), `data.RoomTrackerRepository(db)`, `data.RoomScanRepository(db)`, `data.EncryptedSettingsStore(context)`, `data.remote.CompositeFootballGateway(settings: SettingsStore)` |
| ENGINE | `engine/` | `engine.DefaultPredictionEngine()`, `engine.DefaultLearner()`, `engine.DefaultInstructionParser()` + JVM unit tests in `app/src/test/java/com/rk/betanalyst/engine/` |
| AI | `ai/`, `work/` | `ai.ClaudeAnalyst(settings: SettingsStore)`, `work.DefaultScanRunner(context, football, engine, learner, ai, tracker, scans)`, `work.WorkManagerScanScheduler(context)`, `work.Notifications` object with `createChannels(context)` and `showSuggestionAlert(context, set: SuggestionSet, title: String)` |

Workers get dependencies via `(applicationContext as BetAnalystApp).container`.

## Product rules (from the user — apply them)
- Multiple tournaments per user, each with its own balance, rules and bet log. Start balance may be $0.
- Staking: at least 50% of balance per bet until balance > $100 (`TournamentRules.minStakeFraction`).
- Every suggestion request returns three parts (`SuggestionSet`):
  1. Single match outcome: 1, 2, 1X or X2 with odds > 1.35 (prefer double chance when > 1.35).
  2. Single match bet builder: one match, several markets (goals, cards, corners, shots on target,
     fouls won, goalkeeper saves, etc.), each leg with probability and fair price.
  3. Three multi-match builders: LOW, MEDIUM, HIGH risk/reward, with combined odds and chance and weakest leg.
- Competitions: Champions League, Europa League, Conference League, Nations League (+ domestic leagues).
- Scans run on request (instruction text) and on user-defined schedules (WorkManager); alert the user with
  a notification when a suggestion's probability >= the schedule's alertThreshold.
- Learning: after results, update LearnedParams (calibration per market, blend weights, draw inflation) and
  produce human-readable lessons.
- Never invent data: missing odds/stats => null + a note, never fabricated numbers.
- Hard rules from experience: skip matches where either team changed coach in the last 14 days; skip derbies;
  odds floor 1.35 for singles; draws are the main risk for straight wins; corners and player props are the
  weakest markets (only small add-ons); long accumulators add margin per leg.

## Data providers (free tiers; user supplies keys in Settings)
- football-data.org v4: `https://api.football-data.org/v4/` header `X-Auth-Token`. Fixtures/results/standings
  for CL (code CL), PL, PD, SA, BL1, FL1, PPL, DED, EC/WC. 10 requests/min.
- API-Football v3: `https://v3.football.api-sports.io/` header `x-apisports-key`. 100 requests/day. Fixtures,
  odds, team statistics, injuries, lineups, player stats, head-to-head. League ids: UCL 2, UEL 3, UECL 848,
  Nations League 5, PL 39, LaLiga 140, Serie A 135, Bundesliga 78, Ligue 1 61, Primeira 94, Eredivisie 88.
- The Odds API v4: `https://api.the-odds-api.com/v4/sports/{sport}/odds?regions=eu&markets=h2h,totals&apiKey=`.
  500 credits/month. Sport keys e.g. soccer_uefa_champs_league, soccer_uefa_europa_league,
  soccer_uefa_europa_conference_league, soccer_uefa_nations_league, soccer_epl, soccer_spain_la_liga,
  soccer_italy_serie_a, soccer_germany_bundesliga, soccer_france_ligue_one, soccer_portugal_primeira_liga,
  soccer_netherlands_eredivisie.
- Claude Messages API: `POST https://api.anthropic.com/v1/messages`, headers `x-api-key`,
  `anthropic-version: 2023-06-01`, `content-type: application/json`. Default model id `claude-sonnet-5-5` (user can change it in Settings).
Verify any endpoint detail you are unsure of against the provider's public docs (web search), and note it.
