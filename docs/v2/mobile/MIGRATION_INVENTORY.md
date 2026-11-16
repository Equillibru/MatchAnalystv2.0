# Bet Analyst v2 — mobile migration inventory

Phase 0, Mobile agent, 13 Nov 2026. Based on a read of the v1.3 source at commit `f9354bf`
(`app/src/main/java`, 84 Kotlin files, about 20,000 lines). Nothing here was compiled or run.

Legend for the "v2" column:

- **Stays**: remains in the app, with at most small edits.
- **Server**: the job moves to the backend or the model jobs; the app copy is deleted once the server one is live.
- **Retired**: removed with no replacement in the app.
- **Split**: part stays, part moves or is retired; the reason says which.

The PRD's architecture line is the test applied to every file: "Android app: screens, local read cache,
unsent bet slip. Holds no provider keys; cannot change a balance."

## 1. Summary by package

| Package | Files | v2 | Reason |
| --- | --- | --- | --- |
| `(root)` | 1 | Split | Application class stays; it must stop scheduling on-device settlement |
| `core` | 3 | Split | Interfaces and models are the seams; several lose members (keys, learner, scan runner) |
| `data` | 9 | Split | Room becomes a read cache plus slip; key storage, learned state and on-device tracker are retired |
| `data.remote` | 9 | Server | Every provider call lives here; replaced by one backend client |
| `engine` | 18 | Server | Probabilities must be identical for all users (M5), so the model runs on the server |
| `engine.ml` | 6 | **Kept (reversed 16 Nov)** | Per-phone learning stays as "My model", display only, never used for prices (HYBRID_OPTIONS Option A). The server has its own shared model |
| `ai` | 3 | Server | Claude is called server-side only, under the server's cap |
| `work` | 6 | Split | Scan and settlement workers go to the server; a small notification/refresh shell may stay |
| `ui.*` | 29 | Split | Screens stay; anything that edits keys, balances or results on the device changes |

## 2. Where provider keys live today

All four keys are entered by the user and stored on the phone. None is compiled into the APK
(no `BuildConfig` field, no resource, no asset holds a key; checked by search).

| What | Where | Detail |
| --- | --- | --- |
| Key shape | `core/Contracts.kt` `ApiKeys` | Fields `anthropic`, `footballData`, `apiFootball`, `oddsApi` |
| Key contract | `core/Contracts.kt` `SettingsStore.keys()` / `saveKeys()` | The only API through which keys are read or written |
| Storage | `data/EncryptedSettingsStore.kt` | `EncryptedSharedPreferences` file `betanalyst_secure_prefs`, entries `key_anthropic`, `key_football_data`, `key_api_football`, `key_odds_api`. **Falls back to plain `SharedPreferences` file `betanalyst_prefs` if the keystore fails** (`usingFallback`), so keys can be on disk unencrypted |
| Entry and display | `ui/settings/SettingsViewModel.kt` (reads at line 51, saves at 127), `ui/settings/SettingsScreen.kt` (four text fields, "Get key" links) | Keys are loaded back into UI state as plain strings |
| Readers: football | `data/remote/ApiFootballClient.kt` (lines 42, 78; header `x-apisports-key` at 113), `FootballDataOrgClient.kt` (25, 32; header `X-Auth-Token` at 66), `OddsApiClient.kt` (36, 46; **query parameter `apiKey` at 64, so the key is part of the URL**) | Each client takes `SettingsStore` and reads the key per request |
| Reader: Claude | `ai/ClaudeAnalyst.kt` (lines 78, 101, 133, 170, 223; header `x-api-key` at 428 and 480) | Same pattern |
| Presence checks only | `ui/nav/AppRoot.kt:289`, `ui/scan/ScanViewModel.kt:146`, `work/ScanDiagnostics.kt:37-46` | Decide what to show; do not send the key anywhere |
| Not a key store | `ai/AiSettings.kt` (prefs file `ai_settings`) | Holds research on/off, limits, monthly budget and a spend estimate. **No key.** It moves to the server because the cap becomes the server's |

Other secrets: none found. `okhttp-logging` is a declared dependency but `HttpLoggingInterceptor` is not used
anywhere in `app/src/main`, so requests are not logged by the app.

Phase 1 exit test ("no key found in the built app") therefore needs: `ApiKeys`, `keys()`, `saveKeys()` and the
four `K_*` entries deleted; the Settings key fields deleted; a one-time wipe of both prefs files' key entries
on upgrade so old keys do not stay on the phone; and a check of the APK for the four provider host names.

## 3. Every direct provider call

| Provider | Base URL constant | Called from | Reached through |
| --- | --- | --- | --- |
| API-Football v3 | `ApiFootballClient.BASE_URL` = `https://v3.football.api-sports.io/` | `data/remote/ApiFootballClient.kt` via `Http.get` | `CompositeFootballGateway` |
| football-data.org v4 | `FootballDataOrgClient.BASE_URL` = `https://api.football-data.org/v4/` | `data/remote/FootballDataOrgClient.kt` via `Http.get` | `CompositeFootballGateway` |
| The Odds API v4 | `OddsApiClient.BASE_URL` = `https://api.the-odds-api.com/v4/` | `data/remote/OddsApiClient.kt` via `Http.get` | `CompositeFootballGateway` |
| Claude Messages API | `ClaudeAnalyst.ENDPOINT` = `https://api.anthropic.com/v1/messages` | `ai/ClaudeAnalyst.kt`, its own `OkHttpClient` (line 81) | `AiAnalyst` |

There are exactly two `OkHttpClient` instances in the app: `data/remote/Http.kt` (three football providers) and
`ai/ClaudeAnalyst.kt`. No other file opens a network connection. The other `https://` strings in the source are
sign-up links shown in Settings and URL parsing helpers.

Callers of the gateway and analyst (all through `AppContainer`):

| Caller | Uses | Purpose |
| --- | --- | --- |
| `work/DefaultScanRunner.kt` | `football.fixtures`, `football.matchInput`, `ai.research`, `ai.review`, `ai.enrichNews` | The scan |
| `work/SettlementWorker.kt` | `football.result`, plus `matchStatistics` on the concrete gateway | Settling bets and suggestions every 6 hours |
| `work/ScanDiagnostics.kt` | `football.quotas`, `football.fixtures`, `ai` cast to `ClaudeAnalyst` | Diagnostics screen |
| `ui/scan/ScanViewModel.kt` | `football.fixtures` | Calendar of upcoming matches |
| `ui/settings/SettingsViewModel.kt` | `football.quotas` | Quota lines in Settings |

## 4. Seams

`core/AppContainer.kt` is a hand-written container (no DI framework). Every member is typed by an interface
from `core/Contracts.kt` except `mlStore` and `ml`. Workers and screens reach everything through
`(application as BetAnalystApp).container`. Swapping an implementation is one line in the container.

| Seam (interface) | v1.3 implementation | v2 implementation | How clean |
| --- | --- | --- | --- |
| `FootballDataGateway` | `CompositeFootballGateway(settings)` | Backend client reading fixtures, odds and results from the server | **Clean for reads.** `fixtures()` and `result()` map directly. `matchInput()` (raw engine input) and `quotas()` have no v2 meaning on the device and should leave the interface |
| `PredictionEngine` | `LearningPredictionEngine(DefaultPredictionEngine())` | None on the device. The app reads stored forecasts | **Seam is at the wrong level.** `analyse(MatchInput…)` and `suggest(…)` are computations. v2 needs a read interface ("forecast for fixture", "price this builder") that does not exist yet |
| `Learner` | `DefaultLearner()` | None on the device | Used by `SettlementWorker` and by `ui/tracker/TrackerViewModel` (lessons). Remove; lessons become the server's pattern report (P3) |
| `AiAnalyst` | `ClaudeAnalyst(settings, context)` | None on the device. Analysis text is a field of the server forecast | Interface is clean, but three callers cast to the concrete class (below) |
| `TrackerRepository` | `RoomTrackerRepository(db)` | Server-backed. Placing a bet is a server function; balance is read-only | **Shape must change.** `upsertBet`, `deleteBet`, `upsertTournament`, `currentBalance` let the device decide bets and balances (forbidden by T3). Read flows (`tournaments()`, `bets()`) can stay as cache-backed flows |
| `ScanRepository` | `RoomScanRepository(db)` | Mostly retired. `suggestions()`/`suggestion()` become reads of server forecasts; schedules, learned params and settled selections go | Split along its three groups of methods |
| `SettingsStore` | `EncryptedSettingsStore` | Small on-device store without keys; adds the signed-in session | Remove `keys()`, `saveKeys()`, `claudeModel`. `activeTournamentId` and `notificationsEnabled` stay |
| `ScanRunner` | `DefaultScanRunner` | Retired (scheduled fetches are server functions) | Remove |
| `ScanScheduler` | `WorkManagerScanScheduler` | Retired, or reduced to "refresh the cache" | `BetAnalystApp.onCreate` calls `scheduleSettlementCheck()`; that call must go in the same change that turns settlement off |
| `InstructionParser` | `DefaultInstructionParser` | Retired with free-text scans, unless UX keeps a search box | No network; could stay if wanted |

Places that go around the interfaces (each needs handling before a swap is safe):

| Where | Bypass | Effect on the swap |
| --- | --- | --- |
| `work/SettlementWorker.kt` | Casts the gateway to `CompositeFootballGateway` for `matchStatistics`; uses `c.ml`, `LearningPredictionEngine`, `MlSettledMatch` | Whole worker is retired, so no fix needed, but it must be unscheduled |
| `work/DefaultScanRunner.kt:316,359,364` | `ai as? ClaudeAnalyst`, `AiSettings(context)` | Retired with the runner |
| `work/ScanDiagnostics.kt:161` | `container.ai as? ClaudeAnalyst`; imports `CompositeFootballGateway` constants | Diagnostics is rewritten for v2 (server reachable, signed in, cache age) |
| `ui/scan/ScanViewModel.kt` | `container.runner as? DefaultScanRunner` (progress), `CompositeFootballGateway.MAX_RANGE_DAYS`, `Competitions.noFreeOddsSource` | UI depends on two concrete data classes; replace with values from the server |
| `ui/settings/AiSettingsBridge.kt` | Creates `ai.AiSettings` directly, calls a method by reflection | Retired with the AI settings section |
| `data/remote/Http.kt` `ApiStore` | `AppDatabase.peek()` static access | Retired with `data.remote` |
| `work/Notifications.kt` | Imports `ui.MainActivity` for the tap intent | Fine; stays |

Overall: the container makes the *wiring* easy to change, and the read side of `FootballDataGateway` is a real
seam. The write side (`TrackerRepository`) and the prediction side (`PredictionEngine`, `ScanRepository`) are
not drop-in: their interfaces describe on-device computation and on-device authority, which v2 removes. Phase 1
needs new read-only contracts agreed with Backend before any implementation is swapped.

The core models (`core/Models.kt`) are plain `@Serializable` data classes with additive defaults, which helps:
`Fixture`, `Selection`, `MatchAnalysis`, `ModelView` and `SuggestionSet` are already what the screens draw, so
the server contract can start from them. Two things they lack: `Team` has no image field (M6), and screens mostly
carry a text `matchLabel` ("Georgia v Hungary") instead of team ids (`Selection`, `BetLeg`).

## 5. Local storage today and what remains

| Store | File / table | Holds | v2 |
| --- | --- | --- | --- |
| Room `betanalyst.db` v1 | `tournaments`, `bets` | The user's tournaments, bets and balances (source of truth today) | **Server.** Needed once for the v1.3 history import (phase 1), then a read cache only |
| Room | `scan_requests`, `suggestion_sets`, `schedules` | Scan history, saved suggestions, schedules | Retired; `suggestion_sets` replaced by cached server forecasts |
| Room | `settled_selections`, `learned_params` | On-phone learning input and state | Retired (may be part of the history import; owner/Model agent to decide) |
| Room | `api_cache`, `api_usage` | Provider response cache and quota counters | Retired |
| `EncryptedSharedPreferences` `betanalyst_secure_prefs` (fallback `betanalyst_prefs`) | — | Four keys, model name, active tournament, notifications flag | Keys and model retired and wiped; the two flags stay; session token is added (managed by the auth library, to be decided with Backend) |
| `SharedPreferences` `ai_settings`, `ai_research_cache` | — | AI limits, spend estimate, cached research | Retired |
| `SharedPreferences` `settlement`, `work_scheduler` | — | Dedupe keys, schedule bookkeeping | Retired |
| `SharedPreferences` `ui_scan_options`, `ui_onboarding` | — | Last scan options per tournament; onboarding done flag | Scan options retired or become server settings (P1); onboarding flag stays |
| File `filesDir/ml_state.json` | — | On-phone learned ratings | **KEPT (reversed 16 Nov, owner decision D1 / Option A).** The only copy of what this phone has learned; do not delete on upgrade |
| Assets `assets/ml/model_weights.json`, `team_aliases.json` | 65 KB + 91 KB | Seed model and aliases | **KEPT (reversed 16 Nov).** Seed of "My model"; the server's own model is separate |
| **Memory only** `ui/slip/BetSlip.kt` `BetSlipStore` | Kotlin `object` with a `MutableStateFlow<List<SlipItem>>` | The bet slip | **Must become persistent** (below) |

The bet slip: `BetSlipStore` is a process-wide singleton, documented in the file as "in memory; cleared when the
app process ends", and listed as an open gap in the v1.3 handoff ("Lost if Android kills the app"). The PRD
makes the unsent slip one of only two things the device stores. In v2 it also changes meaning: today "confirm"
writes a PENDING bet to Room through `container.tracker.upsertBet`; in v2 confirm calls the server's place-bet
function, and the slip must survive process death, be retried safely (an idempotency key per slip item, to agree
with Backend) and be re-priced if odds moved or a leg kicked off.

What remains on the device in v2:

1. **Read cache** of server data (fixtures, forecasts, the user's bets and tournaments, leaderboard), so screens
   open offline and fast. Room is already present; the v1 schema does not fit, so this is a new schema with a
   real `Migration` (the database must not be wiped before the history import has been confirmed).
2. **Unsent bet slip**, persisted (a small Room table or a JSON file), with an idempotency key.
3. **Small settings**: active tournament, notifications flag, onboarding flag, session.
4. **Image cache** for badges and flags (section 7).

## 6. File-by-file inventory

### `com.rk.betanalyst` and `core`

| File | v2 | Reason |
| --- | --- | --- |
| `BetAnalystApp.kt` | Split | Stays as the Application; drop `scheduler.scheduleSettlementCheck()` when settlement moves |
| `core/AppContainer.kt` | Split | Stays as the wiring point; engine, ML, AI, runner and scheduler members are removed, server client added |
| `core/Contracts.kt` | Split | Read interfaces stay; `ApiKeys`, key methods, `PredictionEngine`, `Learner`, `AiAnalyst`, `ScanRunner` leave the app |
| `core/Models.kt` | Split | Display models stay as the base of the server contract; `MatchInput`, `TeamStats`, `LearnedParams`, `Calibration`, `SettledSelection` are server-side inputs |

### `data`

| File | v2 | Reason |
| --- | --- | --- |
| `data/AppDatabase.kt` | Split | Room stays for the cache and slip; schema changes, needs a Migration |
| `data/Daos.kt` | Split | Cache DAOs stay in new form; `ApiDao` (provider cache, quotas) retired |
| `data/Entities.kt` | Split | Tournament and bet rows become cache rows; scan, learning and API tables retired |
| `data/Mappers.kt` | Split | JSON codec (`DataJson`) and display mappers stay; also needed to read v1.3 rows for the one-time import |
| `data/EncryptedSettingsStore.kt` | Split | Store stays for small settings; all four key entries and the model name are removed and wiped |
| `data/RoomTrackerRepository.kt` | Server | Bets and balances are decided by the server; a cache-backed reader replaces it |
| `data/RoomScanRepository.kt` | Retired | Scans, schedules and learned params no longer exist on the device |
| `data/MlFileStateStore.kt` | **Kept (reversed 16 Nov)** | On-phone learned model state |
| `data/FakeFootballGateway.kt` | Split | Not wired into the app today; worth keeping only as a fake for UI previews and tests |

### `data.remote`

| File | v2 | Reason |
| --- | --- | --- |
| `data/remote/ApiFootballClient.kt` | Server | Direct provider call with a user key |
| `data/remote/FootballDataOrgClient.kt` | Server | Direct provider call; PRD lists only API-Football, Claude and The Odds API as v2 providers, so this may be retired outright |
| `data/remote/OddsApiClient.kt` | Server | Direct provider call; key travels in the URL |
| `data/remote/CompositeFootballGateway.kt` | Server | Provider fallback, matching and caching logic belongs to the scheduled fetches |
| `data/remote/Dtos.kt` | Server | Provider response shapes |
| `data/remote/Competitions.kt` | Server | Provider ids per competition; the app gets the competition list from the server |
| `data/remote/TeamNames.kt` | Server | Cross-provider name matching |
| `data/remote/Http.kt` | Split | Provider cache (`ApiStore`) retired; a plain OkHttp wrapper is still needed for the backend client |
| `data/remote/JsonUtil.kt` | Stays | Small JSON helpers, reusable for the backend client |

### `engine` and `engine.ml`

All of these compute or adjust probabilities. M5 requires every user to see the same numbers, and the PRD's
builder-pricing and settlement rules are server rules, so none of it may decide anything on the device. The
Kotlin code remains valuable as the reference the server implementation is tested against (golden tests).

| File | v2 | Reason |
| --- | --- | --- |
| `engine/DefaultPredictionEngine.kt` | Server | Entry point of the v1 engine |
| `engine/MatchAnalyser.kt` | Server | Per-match probabilities |
| `engine/GoalModel.kt` | Server | Goal expectation model |
| `engine/ScoreMatrix.kt` | Server | Scoreline table; the base of v2 builder pricing (B3) |
| `engine/Distributions.kt` | Server | Poisson and related maths |
| `engine/Calibrator.kt` | Server | Calibration from learned params |
| `engine/Correlation.kt` | Server | Same-match leg correlation |
| `engine/BuilderOptimiser.kt` | Server | Builds multi-leg suggestions |
| `engine/SuggestionBuilder.kt` | Server | Three-part suggestion output; v2 ordering is the assistant's job (P2) |
| `engine/NewsAdjuster.kt` | Server | Applies AI news nudges; in v2 a shadow forecast only |
| `engine/DerbyDetector.kt` | Server | Engine input rule |
| `engine/MatchContext.kt` | Server | Motivation and standings context |
| `engine/DefaultLearner.kt` | Retired | Per-phone learning is retired |
| `engine/DefaultInstructionParser.kt` | Retired | Free-text scan requests; keep only if UX wants a search box |
| `engine/Staking.kt` | Split | Stake rule is enforced by the server; the app may keep a copy to pre-fill the stake field |
| `engine/OddsMath.kt` | Split | Server prices; the app may keep the small helpers for display (implied probability, combined odds preview) |
| `engine/EngineFlags.kt` | Split | Flag codes are part of the contract; `ui/suggestions/Explain.kt` needs them to word warnings such as "Below break-even" (M4) |
| `engine/Fmt.kt` | Server | Internal formatting for engine reason text |
| `engine/ml/MlEngine.kt` | **Kept on the phone** (My model; reversed 16 Nov) | Learning ratings model |
| `engine/ml/LearningPredictionEngine.kt` | **Kept on the phone** (My model; reversed 16 Nov) | Blend of engine and ratings model |
| `engine/ml/MlMath.kt` | **Kept on the phone** (My model; reversed 16 Nov) | Model maths |
| `engine/ml/MlJson.kt` | **Kept on the phone** (My model; reversed 16 Nov) | Model state codec |
| `engine/ml/MlTeamResolver.kt` | **Kept on the phone** (My model; reversed 16 Nov) | Team alias resolution |
| `engine/ml/MlTypes.kt` | **Kept on the phone** (My model; reversed 16 Nov) | Model types, including the `MlStateStore` interface |

### `ai`

| File | v2 | Reason |
| --- | --- | --- |
| `ai/ClaudeAnalyst.kt` | Server | Calls the Claude API with a user key; in v2 one stored analysis per fixture |
| `ai/AiSettings.kt` | Server | Budget and spend tracking become the server's monthly cap |
| `ai/ResearchParser.kt` | Server | Parses Claude's research output |

### `work`

| File | v2 | Reason |
| --- | --- | --- |
| `work/DefaultScanRunner.kt` | Server | Fetch, analyse, suggest, review: now scheduled server functions |
| `work/ScanWorker.kt` | Retired | Runs scans on the phone |
| `work/SettlementWorker.kt` | Server | Settlement is automatic and server-side (T5); the device must not settle or teach a model |
| `work/WorkManagerScanScheduler.kt` | Retired | Could be reduced to a periodic cache refresh if wanted |
| `work/ScanDiagnostics.kt` | Split | Key and quota checks retired; a short "can I reach the server, am I signed in" check stays |
| `work/Notifications.kt` | Split | Channels and helpers stay; PRD rules out push and notifications that urge betting, so pick alerts go and only neutral local notices may remain (for UX to decide) |

### `ui`

| File | v2 | Reason |
| --- | --- | --- |
| `ui/MainActivity.kt` | Stays | Host activity; gains the signed-out state |
| `ui/nav/AppRoot.kt` | Split | Navigation stays; the "has a key" check (line 289) is replaced by "is signed in"; new destinations added |
| `ui/theme/Theme.kt` | Stays | Theme |
| `ui/common/Components.kt` | Stays | Shared composables; the natural home of a team-badge composable (M6) |
| `ui/common/Format.kt` | Stays | Display formatting |
| `ui/common/Infra.kt` | Stays | ViewModel factory, active-tournament holder, error text |
| `ui/onboarding/Onboarding.kt` | Split | Mechanism stays; content changes to sign-in, 18+ confirmation and terms (A1) |
| `ui/match/MatchDetailScreen.kt` | Split | Screen stays (M2, M3); reads the server forecast instead of a saved `SuggestionSet` |
| `ui/scan/ScanScreen.kt` | Split | The fixture calendar becomes the fixture list (M1); scan options, AI toggle and schedules are retired |
| `ui/scan/ScanViewModel.kt` | Split | Fixture loading stays against the server; runner, scheduler and key checks go |
| `ui/scan/ScanPrefsStore.kt` | Retired | Per-tournament scan options; any survivor becomes a server setting (P1) |
| `ui/settings/SettingsScreen.kt` | Split | Key fields, model name, AI budget and quota lines are removed; profile, preferences, delete account are added |
| `ui/settings/SettingsViewModel.kt` | Split | Same; the only UI code that reads and writes keys |
| `ui/settings/AiSettingsBridge.kt` | Retired | Bridge to on-device AI budget settings |
| `ui/settings/DiagnosticsReport.kt` | Split | Report layout can stay for the shorter v2 diagnostics |
| `ui/slip/BetSlip.kt` | Split | Slip UI stays; `BetSlipStore` becomes persistent and confirm calls the server instead of `tracker.upsertBet` |
| `ui/suggestions/SuggestionsScreen.kt` | Split | List of picks stays; fed by server forecasts, ordered by the assistant |
| `ui/suggestions/SuggestionDetailScreen.kt` | Split | Detail stays; "Track this" becomes "add to slip / place" |
| `ui/suggestions/SuggestionsViewModel.kt` | Split | `TrackDraft.toPendingBet()` writes a bet locally today; becomes a place-bet request |
| `ui/suggestions/Explain.kt` | Stays | Turns flag codes and reason lines into wording |
| `ui/stats/StatsScreen.kt` | Split | Stays for the user's record (A2, P3); model-accuracy panels show server scoring instead of on-phone Brier |
| `ui/stats/StatsViewModel.kt` | Split | Reads the server's figures instead of local settled rows |
| `ui/stats/StatsMath.kt` | Split | Simple display sums can stay; record, return and calibration become server numbers so all devices agree |
| `ui/stats/Charts.kt` | Stays | Chart drawing |
| `ui/tournaments/TournamentsScreen.kt` | Split | Stays; create form gains T2 rules, invite code; local delete and edit go |
| `ui/tournaments/TournamentsViewModel.kt` | Split | Calls the server instead of `tracker.upsertTournament` / `deleteTournament` |
| `ui/tracker/TrackerScreen.kt` | Split | Bet log stays; quick Won/Lost, manual settle, balance edits and Undo are removed (T3, T5) |
| `ui/tracker/TrackerViewModel.kt` | Split | Reads bets from the server; all local writes and the `learner` lessons go |
| `ui/tracker/BalanceChart.kt` | Stays | Chart drawing |

Tests (`app/src/test`, 15 files plus `GoldenVectors.json`): engine, ML and provider-parser tests follow their
code to the server as reference tests; `StoredDataCompatTest` stays as long as v1.3 rows must be read for the import.

## 7. Team badges and flags (requirement M6)

M6: wherever a match or team is shown, show the club badge or the country flag, from a URL supplied by the
server, cached, with a neutral placeholder when there is none.

**State today.** v1.3 loads no images at all. `gradle/libs.versions.toml` has no image loading library (no Coil,
Glide or Picasso; the only network library is OkHttp 4.12.0), and `app/build.gradle.kts` declares none. The
only pictures are the launcher vector drawables. `core.Team` is `Team(id, name, country)` with no image field.

**Screens affected** (every place a team or match is drawn today):

| Screen | File | What shows a team or match |
| --- | --- | --- |
| Fixture calendar / list | `ui/scan/ScanScreen.kt` | Fixture rows (has `Fixture.home` / `.away`) |
| Picks list | `ui/suggestions/SuggestionsScreen.kt` | Pick cards, by `matchLabel` text |
| Pick detail | `ui/suggestions/SuggestionDetailScreen.kt` | Single, same-game and multi-match legs, by `matchLabel` |
| Match detail | `ui/match/MatchDetailScreen.kt` | Header and per-team sections |
| Bet slip | `ui/slip/BetSlip.kt` | Slip items and legs, by `BetLeg.matchLabel` |
| Bet log | `ui/tracker/TrackerScreen.kt` | Bets and legs, by `matchLabel` |
| Shared cards | `ui/common/Components.kt` | The right place for one `TeamBadge` composable used by all of the above |
| New in v2 | builder, feed of shared bets, leaderboard-linked bets, favourite teams in settings (P1) | Not built yet; should use the same composable |

`ui/stats/` shows figures per market and odds band, not per team, so it is not affected today.

**What the device needs.**

1. Data: an image URL per team in the server contract (and a flag URL or country code for national teams).
   Most v1.3 screens only hold a `matchLabel` string, so legs and bets must also carry home and away team ids or
   the two image URLs; otherwise the app cannot know which badge to draw. This is a contract item for Backend.
2. One composable, for example `TeamBadge(url, name, size)`, with a fixed size (no layout jump), a neutral
   placeholder (shield or initials) for a null URL, a failed load and while loading, and a content description.
3. Memory and disk cache, so lists scroll smoothly and badges show offline.
4. No new permission: `INTERNET` is already in the manifest.

**Options for loading and caching in Compose.**

| Option | For | Against |
| --- | --- | --- |
| Coil (`AsyncImage`) | Written for Kotlin and Compose; memory and disk cache built in; placeholder and error slots; can share the app's existing OkHttp client; optional SVG decoder | One or two new dependencies |
| Glide with its Compose integration | Mature, very good caching | Compose integration is a separate artifact that has long been pre-release (status unverified); needs KSP/annotation setup for full use; heavier |
| Picasso | Small | No first-party Compose support; little active development |
| Hand-written (OkHttp disk cache + `BitmapFactory` + an in-memory LRU) | No new dependency | We would own decoding, downsampling, cancellation on scroll and cache eviction; easy to get wrong; no SVG |
| Bundle images in the APK | Works offline, no library | Contradicts M6 ("from the data feed"); hundreds of clubs across 22 competitions; rights question for official badges |

**Recommendation: Coil.** It is the least code for exactly this need and the placeholder and cache rules of M6
map onto its parameters. Open points to settle when it is added, all unverified today:

- Which major version. Coil 3 splits networking into a separate artifact and can use OkHttp; Coil 2 is a single
  artifact built on OkHttp. Either must be checked against this project's Kotlin 2.2.10, Compose BOM 2024.09.03,
  OkHttp 4.12.0 and compileSdk 34.
- Whether the feed's images are PNG or SVG (flags often are SVG); SVG needs Coil's extra decoder artifact.
- Whether images are loaded straight from the provider's image host or through the backend's storage. That is a
  Backend and QA decision (rate limits, hot-linking terms, and the rights check the PRD asks for before any
  public release).

**Verification.** A new dependency cannot be resolved or compiled in an agent workspace (Maven Central and
Google's Maven are blocked). The only proof that the chosen artifact and version resolve, compile and pass
AGP's metadata checks is a green run of `.github/workflows/android.yml`. The dependency is **not** added in this
task.

## 8. Proposed order of work for phase 1

Phase 1 delivers accounts, server fetches, the server model, app reading predictions from the server, keys
removed, and the v1.3 history import (A1–A4, M1–M6).

1. **Get the automated build green on the unchanged v1.3 code.** Nothing else can be verified until then
   (see `HANDOFF.md` for the risks found). Decide the debug signing question before anyone installs a CI build.
2. **Agree the read contract with Backend, in writing:** fixture list with odds and fetch time (M1), forecast
   per fixture and market with reasoning (M2, M3, M4), team image URLs (M6), profile (A2). Start from
   `Fixture`, `Selection`, `ModelView`, `MatchAnalysis`.
3. **Add the backend client and sign-in** behind new read-only interfaces in `core/Contracts.kt`; wire them in
   `AppContainer` next to the old ones. Build stays green; old paths still work.
4. **Read cache**: new Room schema with a real `Migration(1,2)` that keeps the v1 tables untouched for the import.
5. **Switch screens one at a time** to the server reads: fixture list, match detail, picks. Add `TeamBadge`.
6. **One-time import of v1.3 history** from the old tables (and `settled_selections` if wanted), with a
   visible result and no deletion of local data until the server confirms.
7. **Turn off on-device work in one change:** unschedule `SettlementWorker` and scan workers (cancel the
   existing WorkManager jobs by name, since they survive an upgrade), remove the `scheduleSettlementCheck()` call.
8. **Remove keys:** delete `ApiKeys`, key methods and Settings fields; wipe stored keys, `ai_settings`,
   `ai_research_cache`, `ml_state.json`; delete `data.remote` provider clients, `ai/`, `engine/` from the app
   module (after the server reference tests exist elsewhere); remove the ML assets.
9. **Key check in CI:** a step that fails the build if the APK contains a provider host name or key-like
   string (with QA).
10. Persist the bet slip. It is only needed for placing bets (phase 2), but it is small and independent, and
    doing it early removes a known data-loss gap.

## 9. Risks

| Risk | Why it matters | Suggested handling |
| --- | --- | --- |
| The automated build has never run | Every later step depends on it | First task of phase 1; fix build-file issues listed in `HANDOFF.md` |
| CI debug APK is signed with a different debug key than the owner's Android Studio build | Android refuses to install it over the existing app; uninstalling deletes the v1.3 tournaments and bets before they are imported | Decide a shared signing key (owner-provided secret) before the phase 0 gate install; until then tell the owner not to uninstall |
| Room schema change without a Migration | v1.3 deliberately fails loudly instead of wiping (`NOTES_QA.md` C1); a careless version bump crashes on start | Write `Migration(1,2)`; keep `app/schemas` in git; the workflow warns on schema drift |
| WorkManager jobs survive the upgrade | Old periodic settlement could keep running against retired code or settle bets locally | Cancel by unique work name in the first v2 start |
| Keys left on the phone after upgrade, possibly in the plain fallback file | "No key in the app" would be true of the APK but not of the device | Explicit wipe of both prefs files' key entries |
| `TrackerRepository` and prediction seams are not drop-in | Screens call `upsertBet`, `currentBalance`, manual settle; replacing the implementation alone would leave device authority in the UI | New read-only contracts first; remove write paths screen by screen |
| Screens identify matches by text label | Badges (M6), copying bets (S3) and kickoff locks need ids | Put fixture and team ids in every leg in the contract |
| Engine deleted from the app before the server matches it | Loses the only tested reference | Keep engine and golden tests in the repository (moved, not deleted) until server parity is shown to 1e-6 |
| `tools/jvm-check` and Gradle unit tests cover on-device engine code | "Existing tests must keep passing" conflicts with deleting that code from `app/` | Agree with QA and Model where the tests live after the move |
| Offline and stale data | v1.3 worked offline from Room; v2 shows server data | Cache with visible fetch time (M1 already asks for it) |
| New libraries (auth, backend client, image loading) cannot be tried locally | Version conflicts with Kotlin 2.2.10 / AGP 9.1.1 / Compose BOM 2024.09.03 surface only in CI | Add one dependency per change so a red build points at one cause |
| Official badge rights | PRD flags this before any public release | Keep the placeholder path first-class so badges can be switched off server-side |


## Reversal of 16 Nov (owner decision D1, Option A): on-device learning model stays

Rows above that said "retired" or "Server" for `engine/ml/*`, `ml_state.json`, `MlFileStateStore` and the two seed assets are
reversed: they stay in the APK. What changed in v2: the phone's model is fed by server results (read only), shown as
"My model" under the Shared forecast, and nothing it produces is sent to the server or used for a price. New files:
`v2/MyModel.kt` (mapping, disagreement text), `v2/MyModelController.kt` (feed and forecasts). `MlEngine` gained
`knownCompetition`, `resolveTeamExact` and `hasSeen` (additive). The old form engine, `SettlementWorker.teachModel`
and the provider-key path are unchanged and still retire with the key-removal gate; after that the server feed is the
only teacher.
