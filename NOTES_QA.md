# NOTES_QA — QA / data reliability (v1.3, 2026-11-10)

Scope: free keys end to end (calendar → ScanRequest → DefaultScanRunner → CompositeFootballGateway → engine → saved
SuggestionSet → SettlementWorker → Learner), provider shapes, diagnostics. Nothing compiled here; every edit was re-read
and symbol-checked. Data fixes are in commit `data: settle odds-only fixtures …`.

## 1. Findings by severity

### WOULD-CRASH / DATA-LOSS
| # | Where | Problem | Status |
|---|---|---|---|
| C1 | `data/AppDatabase.kt` | `.fallbackToDestructiveMigration()` at version 1: the first schema version bump without a `Migration` silently **wipes all tournaments and bets** on the user's phone. | **Fixed** → `.fallbackToDestructiveMigrationOnDowngrade()`. A version bump now needs a real `Migration` (it fails loudly instead of wiping). **No entity was changed; DB stays version 1.** v1.3 core fields are additive inside JSON columns (DataJson has `ignoreUnknownKeys`, `coerceInputValues`, `encodeDefaults`), so they need no migration. **Rule for everyone: do not touch `data/Entities.kt` columns without writing a Migration(1,2) and bumping the version.** |

### WRONG-RESULT
| # | Where | Problem | Status |
|---|---|---|---|
| W1 | `data/remote/CompositeFootballGateway.kt` `oddsResult` + `work/SettlementWorker.kt:254-276` | Settlement builds a stub Fixture with `competition = ""` and `providerIds = {"odds": id}`. The gateway needed `oddsSport` or a resolvable competition, so **every odds-only fixture (Nations League, UEL, UECL on free keys) failed with "No The Odds API sport key" and never settled** — bets stayed PENDING and the learner got nothing. | **Fixed in data**: `fixtures()` remembers eventId→sport (cache table, 8-day prune) and `oddsResult` falls back to it. Patch P2a also passes `Selection.competition`. |
| W2 | `data/remote/OddsApiClient.request` | Quota exhaustion is **HTTP 401** with `{"message":"Usage quota has been reached…","error_code":"OUT_OF_USAGE_CREDITS"}`. The app mapped every 401 to "rejected the key" + `missingKey`, so the runner told the user **"Add your The Odds API key in Settings"** when the key was fine. | **Fixed**: body is parsed (`OddsError`), only INVALID_KEY/MISSING_KEY/DEACTIVATED_KEY (or unknown 401) set `missingKey`; quota sets remaining = 0 and says when it resets. |
| W3 | `work/SettlementWorker.kt:102-119` | Dedupe keys are saved to prefs **after** `addSettled` + `learner.update`. If either throws, `Result.retry()` re-feeds the same selections → calibration bins double-counted (Learner expects only new items). | Patch P2b (commit keys first). |
| W4 | `work/SettlementWorker.kt:62-66` | Bet snapshot is read once; if the user settles/edits the bet while results are fetched, `upsertBet(updated)` overwrites the user's result. | Patch P2c (re-read, skip if no longer PENDING or legs changed). |
| W5 | `work/SettlementWorker.kt:221-226` | `SettledSelection.flags` ignores v1.3 `Selection.flags` (DRAW_RISK, LOW_INFO …) and `learnedProbability` is not copied → per-flag lessons and model-accuracy charts stay empty. RESULT_HOME/DRAW/AWAY and AI_ADJ **are** already added (NOTES_ENGINE gap #1 done). | Patch P2d. |
| W6 | `data/remote/TeamNames.kt` | football-data.org → The Odds API odds matching failed for names sharing no token: "Olympique Lyonnais"/"Lyon", "Stade Rennais FC 1901"/"Rennes", "Stade Brestois 29"/"Brest" → those Ligue 1 fixtures had **no odds** on free keys. | **Fixed** (aliases + tests). |

### EMPTY-RESULT / CREDIT DRAIN
| # | Where | Problem | Status |
|---|---|---|---|
| E1 | `OddsApiClient.scoreEvent` | One `/scores?eventIds=<id>` call (2 credits) **per fixture**; a 28-match Nations League round = 56 credits per settlement pass. Events missing from the response (older than 3 days / postponed) were re-requested every 6 h for 14 days (2 credits × 4/day each). | **Fixed**: one call per sport (same 2 credits) cached 30 min, completed events cached 7 days; no request once kickoff is > 3 d 6 h ago (readable Err "settle manually"). |
| E2 | `OddsApiClient` / `FootballDataOrgClient` | HTTP 429 returned an error immediately. | **Fixed**: Odds API retries once after 2.5 s (docs: "space out requests over several seconds"); football-data.org waits the "Wait N seconds" from the body (≤ 61 s) and retries once; local minute counter now syncs with `X-Requests-Available-Minute`. |
| E3 | `ApiFootballClient.call` | HTTP 200 envelopes `errors.token` (bad key), `errors.requests` (daily limit), `errors.rateLimit` were generic errors; a bad key was not flagged as `missingKey`, and after the daily limit the app kept spending calls. | **Fixed** (key → missingKey; daily limit → remaining 0, "resets 00:00 UTC"). |

### UX
| # | Where | Problem | Status |
|---|---|---|---|
| U1 | gateway warnings | "API-Football: API-Football free plan: …" repeated for each of 10 competitions. | **Fixed in data**: one leading warning starting with `CompositeFootballGateway.AF_FREE_PLAN_NOTE`; no per-competition line; no doubled provider prefix. |
| U2 | gateway warnings | "no fixtures found between …" read like a failure during the international break. | **Fixed in data**: `"<comp>: no matches scheduled between <d1> and <d2> (the providers answered with no matches: international break …)"` plus `"<comp>: next match listed by The Odds API: <date>."` when known. Marker constant `CompositeFootballGateway.NO_MATCHES_MARKER`. Inactive Odds API sport now says "no matches scheduled on The Odds API right now (… between matchdays …)". |
| U3 | `work/ScanDiagnostics.kt:86-128` | Free-plan line is WARN; 0-fixture competitions are WARN even when providers answered; 7-day line does not say it only covers the tournament's competitions; no hint to add Nations League. | Patch P1. |
| U4 | warnings use UTC days (`utcDay`) while the user is in Europe/Berlin | Cosmetic: a window starting at Berlin midnight shows the previous UTC date. | Not changed (runner/diagnostics already print local windows). |

## 2. End-to-end trace on free keys (all four keys set, AF free plan)
1. **Calendar** (`ui/scan/ScanViewModel.windowMillis`): local Berlin day boundaries → `fixtures(comps, from, to)`. OK.
2. **Gateway per competition**: AF `fixtures?league&season=2026&from&to` → `errors.plan` ("Free plans do not have access to this season…") → `season:2026` blocked 24 h, later competitions spend nothing → football-data.org (CL, PL, PD, SA, BL1, FL1, PPL, DED; `dateFrom/dateTo` in UTC days, then filtered by kickoff) → The Odds API free `/events` (UEL, UECL, UNL, BEL, TUR, GRE). Romania has no source on free keys (expected, says so).
3. **Runner** (`DefaultScanRunner`): `from = max(request.from, now-30 min)`; `fixtureIds` honoured; ids are stable across the calendar and the scan (fd/odds caches 6 h/30 min).
4. **matchInput**: fd fixtures → form 2 + H2H 1 fd requests (10/min limit, cached), odds from The Odds API (`/odds`, 2 credits per sport per 30 min) + BTTS/DC per event (≤ 2 credits, only ≤ 72 h before kickoff and > 200 credits left). Odds-only fixtures → odds only (+ fd form when a certain fd match exists). Season values are not used on this path.
5. **Engine → SuggestionSet** saved. Odds-only fixtures carry LOW_INFO; singles need a DC/1X2 price.
6. **Settlement**: was broken for odds-only fixtures (W1) — fixed.

Seasons: AF season = start year (Nov 2026 → 2026 = 2026/27 clubs; UNL 2026/27 → 2026, 2024/25 edition was 2024). Correct; only matters on Pro keys.

## 3. Verified vs assumed API facts
| Fact | Status | Source |
|---|---|---|
| Odds API sport keys: `soccer_epl`, `soccer_spain_la_liga`, `soccer_italy_serie_a`, `soccer_germany_bundesliga`, `soccer_france_ligue_one`, `soccer_portugal_primeira_liga`, `soccer_netherlands_eredivisie`, `soccer_belgium_first_div`, `soccer_turkey_super_league`, `soccer_greece_super_league`, `soccer_uefa_champs_league`, `soccer_uefa_europa_league`, `soccer_uefa_europa_conference_league` (title "UEFA Europa Conference League"), `soccer_uefa_nations_league`; **no Romanian key** | Verified 2026-11-10 | https://the-odds-api.com/sports-odds-data/sports-apis.html |
| UECL key still `soccer_uefa_europa_conference_league` for 2026/27 (public datasets with events/scores under that key); "not active" on 10 Nov = no open markets between matchdays (UECL MD4 is 26 Nov) | Verified key; inactive reason inferred | sports list above; https://uefa.com/uefaconferenceleague/news/02a6-20d57d15f093-a90cf54c928f-1000--2026-27-conference-league-teams-dates-draws-format-final/ |
| `/v4/sports` and `/v4/sports/{sport}/events` do not count against the quota; `/scores` `daysFrom` 1–3, cost 2 with daysFrom (1 without); event-odds cost = unique markets returned × regions; empty responses free; `commenceTimeFrom/To` exist | Verified | https://the-odds-api.com/liveapi/guides/v4/ |
| 429 = EXCEEDED_FREQ_LIMIT ("space out requests over several seconds"); error codes incl. OUT_OF_USAGE_CREDITS, INVALID_KEY, UNKNOWN_SPORT, EVENT_NOT_FOUND | Verified | https://the-odds-api.com/liveapi/guides/v4/api-error-codes.html |
| OUT_OF_USAGE_CREDITS arrives as **HTTP 401** with `{"message":"Usage quota has been reached…","error_code":…}` | Verified from public logs/code (several repos, Oct 2026) | GitHub code search "OUT_OF_USAGE_CREDITS" (e.g. dmboynton56/sports-edge `odds_api_errors.py`: "return HTTP 401 with error_code OUT_OF_USAGE_CREDITS") |
| `btts` outcomes "Yes"/"No"; `double_chance` listed under "Other soccer markets", outcome names **not documented** (parser accepts several spellings); `alternate_totals_corners`, `alternate_totals_cards` exist for soccer | Verified (names) / assumed (DC format) | https://the-odds-api.com/sports-odds-data/betting-markets.html |
| football-data.org: shoot-out `fullTime` = regular + extra + penalties (7-6 for a 1-1); 90-min score = `regularTime` (code uses it) | Verified | https://docs.football-data.org/general/v4/overtime.html |
| football-data.org match filters `dateFrom/dateTo/status`; dateTo appears inclusive; no max range stated; `limit` on `/teams/{id}/matches` not on that page | Partly verified | https://docs.football-data.org/general/v4/match.html |
| football-data.org free tier: CL, PPL, PL, DED, BL1, FL1, SA, PD, ELC, BSA, WC, EC — no UEL/UECL/UNL/BEL/TUR/GRE/ROU | Verified (names) | https://www.football-data.org/coverage |
| API-Football free plan: `errors.plan` "Free plans do not have access to this season, try from X to Y" and also refuses the **`last`/`next` parameters**; `fixtures?date=` works only ~today-2…today+1 | Verified from public client code 2026 | junior14700/Api `main_api.py` (`_parametro_no_permitido(msg,"last")`), prenticeleogomez466-sys `backfill-halftime-apifootball.mjs` (2026-06) |
| API-Football `errors.token` / `errors.requests` / `errors.rateLimit` envelope keys | Assumed (long-standing behaviour) | docs site refuses automated fetches |
| API-Football predictions (`percent.home "45%"`, `under_over`, `advice`), standings (`league.standings[[…]]`), coachs (`career[].start/end`), odds bet names ("Match Winner", "Double Chance" Home/Draw…, "Goals Over/Under", "Both Teams Score") | **Assumed**, not re-verifiable (api-football.com / api-sports.io return client errors to fetchers). Pinned by JVM tests; all DTO fields nullable. Only used with a Pro key. | — |
| International break 9–17 Nov 2026; PL returns Sat 21 Nov; UCL MD 24/25 Nov; UEL MD5 26 Nov; UECL MD4 26 Nov | Verified | https://www.premierleague.com/en/news/4689113/when-are-the-international-breaks-for-202627 , https://www.liverpoolfc.com/news/2026-27-key-dates-premier-league-ucl-cups-transfer-windows-and-internationals , https://uefa.com/uefaeuropaleague/news/02a6-20d57d095740-e1e0b3de85df-1000--2026-27-europa-league-teams-dates-draws-format-final/ |

**PM device report (10 Nov 09:46):** "0 fixtures in the next 7 days" for tournament "Europe" is **correct** — 10–17 Nov is the international break and Nations League is not in that tournament's competitions. UECL "not active" is expected (next matchday 26 Nov). P1 makes diagnostics say so.

## 4. Patches for files I do not own

### P1 — `work/ScanDiagnostics.kt` (diagnostics UX; depends on the data commit for the two constants)
```diff
--- a/app/src/main/java/com/rk/betanalyst/work/ScanDiagnostics.kt
+++ b/app/src/main/java/com/rk/betanalyst/work/ScanDiagnostics.kt
@@ -8,6 +8,7 @@
 import com.rk.betanalyst.core.DEFAULT_COMPETITIONS
 import com.rk.betanalyst.core.DataResult
 import com.rk.betanalyst.core.Tournament
+import com.rk.betanalyst.data.remote.CompositeFootballGateway
 import kotlinx.coroutines.CancellationException
 import kotlinx.coroutines.flow.first
 
@@ -88,7 +89,9 @@
                 val lower = text.lowercase()
                 val level = when {
                     lower.startsWith("no key") -> "INFO"
-                    lower.contains("free-plan mode") || lower.startsWith("0 of") -> "WARN"
+                    lower.startsWith("0 of") -> "WARN"
+                    // The free plan refusing the current season is expected; the fallback providers cover it.
+                    lower.contains("free-plan mode") -> "INFO"
                     else -> "OK"
                 }
                 out += "$level: $provider quota: $text"
@@ -109,22 +112,41 @@
                 }
                 is DataResult.Ok -> {
                     val byComp = r.value.groupBy { it.competition }
-                    out += "OK: ${r.value.size} fixtures in the next 7 days " +
-                        "(${DefaultScanRunner.windowLabel(now, now + 7 * DAY_MS)})."
+                    val scope = if (tournament != null) "the ${comps.size} competitions of \"${tournament?.name}\"" else "the default competitions"
+                    out += (if (r.value.isEmpty()) "INFO: " else "OK: ") + "${r.value.size} fixtures in the next 7 days for $scope " +
+                        "(${DefaultScanRunner.windowLabel(now, now + 7 * DAY_MS)}). Other competitions are not checked here."
+                    // One line per provider-wide note (e.g. API-Football free plan), not repeated per competition.
+                    r.warnings.filter { w -> comps.none { w.startsWith("$it:") } && !w.startsWith("Failed competitions") }
+                        .distinct().take(5).forEach { w ->
+                            out += (if (w.startsWith(CompositeFootballGateway.AF_FREE_PLAN_NOTE)) "INFO: " else "WARN: ") + w
+                        }
+                    var quiet = 0
                     for (c in comps) {
                         val list = byComp[c].orEmpty()
                         val upcoming = list.count { DefaultScanRunner.isUpcoming(it, now) }
                         if (list.isNotEmpty()) {
                             out += "OK: $c — ${list.size} fixtures ($upcoming not started yet)."
+                            continue
+                        }
+                        val mine = r.warnings.filter { it.startsWith("$c:") }.map { it.removePrefix("$c:").trim() }.distinct()
+                        val noMatches = mine.any { it.contains(CompositeFootballGateway.NO_MATCHES_MARKER) }
+                        val next = mine.firstOrNull { it.startsWith("next match listed") }
+                        val problems = mine.filter { !it.contains(CompositeFootballGateway.NO_MATCHES_MARKER) && !it.startsWith("next match listed") }
+                        if (noMatches && problems.isEmpty()) {
+                            quiet++
+                            out += "INFO: $c — no matches in the next 7 days (providers answered; international break or no matchday)" +
+                                (if (next != null) "; $next" else ".")
                         } else {
-                            val why = r.warnings.filter { it.contains(c) }.distinct().take(2)
-                            out += if (why.isEmpty()) "WARN: $c — 0 fixtures (maybe no games this week)."
-                            else "WARN: $c — 0 fixtures: " + why.joinToString("; ")
+                            out += "WARN: $c — 0 fixtures: " + (problems.ifEmpty { mine }).take(2).joinToString("; ")
                         }
                     }
-                    // Competitions reported under a name not in the list (should not happen) and generic warnings.
+                    if (quiet > 0 && quiet == comps.size) {
+                        out += "INFO: none of the tournament's competitions play in the next 7 days. " +
+                            "To scan international matches, add \"UEFA Nations League\" to the tournament's competitions (or pick it in the scan calendar)."
+                    } else if (tournament != null && "UEFA Nations League" !in comps) {
+                        out += "INFO: \"UEFA Nations League\" is not in this tournament's competitions, so it is not checked here."
+                    }
                     byComp.keys.filter { it !in comps }.forEach { out += "INFO: extra competition \"$it\": ${byComp[it]?.size ?: 0} fixtures." }
-                    r.warnings.filter { w -> comps.none { w.contains(it) } }.distinct().take(5).forEach { out += "WARN: $it" }
                 }
             }
         } catch (e: CancellationException) {
```
Further diagnostics suggestions (no patch): show `missingKey` from a *probe* per provider — today a bad key is only discovered when a call fails. A cheap per-key probe: The Odds API `GET /v4/sports` (free) → 401 INVALID_KEY vs OUT_OF_USAGE_CREDITS now readable; football-data.org `GET /v4/competitions/PL` (1 of 10/min); API-Football `GET /status` (does not count against the quota, from knowledge). I can add `CompositeFootballGateway.probeKeys(): Map<String,String>` in data if you want it — say so.

### P2 — `work/SettlementWorker.kt` (a: competition into stub, b: commit dedupe keys first, c: never overwrite user-edited bets, d: copy v1.3 flags + learnedProbability)
```diff
--- a/app/src/main/java/com/rk/betanalyst/work/SettlementWorker.kt
+++ b/app/src/main/java/com/rk/betanalyst/work/SettlementWorker.kt
@@ -62,6 +62,9 @@
             val bets = c.tracker.bets(t.id).first().filter { it.status == BetStatus.PENDING }
             for (bet in bets) {
                 val updated = settleBet(c, bet, now) ?: continue
+                // The user may have settled/edited the bet while results were being fetched: never overwrite that.
+                val fresh = c.tracker.bets(t.id).first().firstOrNull { it.id == bet.id }
+                if (fresh == null || fresh.status != BetStatus.PENDING || fresh.legs != bet.legs) continue
                 c.tracker.upsertBet(updated)
                 if (updated.status != BetStatus.PENDING) {
                     val ret = updated.returnAmount ?: 0.0
@@ -99,6 +102,10 @@
             }
         }
 
+        // Persist the dedupe keys BEFORE storing/learning: if the learner or the DB write throws, Result.retry()
+        // must not feed the same selections again (Learner.update expects only NEW items; bins are cumulative).
+        prefs.edit().putStringSet(KEY_DONE, capKeys(done)).commit()
+
         if (newlySettled.isNotEmpty()) {
             c.scans.addSettled(newlySettled)
             val params = c.scans.learnedParams()
@@ -207,7 +214,7 @@
             val key = "s:${set.id}:${s.fixtureId}:${s.market}:${s.pick}:${s.line}"
             if (key in done) continue
             if (s.kickoff + MATCH_DURATION_MS > now) { complete = false; continue }
-            val fx = finalResult(c, s.fixtureId, s.matchLabel, s.kickoff)
+            val fx = finalResult(c, s.fixtureId, s.matchLabel, s.kickoff, s.competition.orEmpty())
             if (fx == null) { complete = false; continue }
             if (fx.status != FixtureStatus.FINISHED) {
                 // Postponed/cancelled matches teach nothing; drop them once clearly abandoned.
@@ -221,7 +228,8 @@
                     SettledSelection(
                         market = s.market, pick = s.pick, predicted = s.modelProbability,
                         marketProbability = s.marketProbability, won = outcome.result == LegResult.WON,
-                        flags = listOfNotNull(resultFlag(fx), aiFlag(s)), settledAt = now,
+                        flags = (s.flags + listOfNotNull(resultFlag(fx), aiFlag(s))).distinct(), settledAt = now,
+                        learnedProbability = s.learnedProbability,
                     )
                 )
                 else -> Unit // VOID or unsettleable (no stats): nothing to learn
@@ -251,14 +259,20 @@
 
     // ------------------------------------------------------------------ results
 
-    private suspend fun finalResult(c: AppContainer, fixtureId: String, label: String, kickoff: Long): Fixture? {
+    private suspend fun finalResult(
+        c: AppContainer,
+        fixtureId: String,
+        label: String,
+        kickoff: Long,
+        competition: String = "",
+    ): Fixture? {
         if (resultCache.containsKey(fixtureId)) return resultCache[fixtureId]
         if (lookups >= MAX_LOOKUPS) return null
         lookups++
         val (home, away) = splitLabel(label)
         val stub = Fixture(
             id = fixtureId,
-            competition = "",
+            competition = competition,
             home = Team(id = "", name = home),
             away = Team(id = "", name = away),
             kickoff = kickoff,
```
Other settlement review notes (correct as is): only PENDING bets/legs are touched; LOST/VOID/WON aggregation and quarter-line PENDING are right; postponed suggestion legs are dropped from learning; the AF/fd 90-minute score is used (AF `score.fulltime`, fd `regularTime`). Known limits: The Odds API score may include extra time (not documented) — knockout legs could settle on 120 min; corners/cards/SOT legs stay PENDING for non-AF fixtures. **Run settlement within 3 days of kickoff** for odds-only fixtures (the 6 h periodic job does).

## 5. Data-layer changes in this round (commit `data: …`)
- `OddsApiClient`: `oddsApiError()` (body-aware errors), 429 retry, `rememberSport/sportOf`, `scoreEvent` one call per sport, `dcKind`/inactive wording.
- `CompositeFootballGateway`: single AF free-plan note, `prefixed()` (no doubled provider), `NO_MATCHES_MARKER`, "next match listed …", sport memory on fixtures, 3-day guard + sport fallback in `oddsResult`.
- `ApiFootballClient`: `afIsPlanError`, `afEnvelopeErrorKind` (token/requests/rateLimit), `parseOdds` internal (tests).
- `FootballDataOrgClient`: 429 wait-and-retry (`fdWaitSeconds`), minute counter synced with `X-Requests-Available-Minute`.
- `TeamNames`: Lyon/Rennes/Brest/Vitória/Ajax aliases. `Dtos`: `OddsError`. `AppDatabase`: no destructive migration on upgrade.
- Tests (`app/src/test/java/com/rk/betanalyst/data/remote/`): `OddsApiParsingTest`, `ApiFootballParsingTest`, `FootballDataAndNamesTest`, `TestSettings` — JUnit4, no Android APIs.

## 6. Remaining risks
- API-Football Pro-only shapes (predictions, standings, coachs, odds bet names) are unverified; parsers never throw, worst case those inputs are null.
- `double_chance` outcome naming on The Odds API is undocumented; if none of the accepted spellings match, DC stays null (no DC singles on free keys).
- If The Odds API events listing omits Nations League matches until odds are posted, the calendar shows fewer matches (a warning says "only lists matches with posted odds").
- JVM tests rely on `ApiStore()` not touching Room when only parsers are called (true today: `dao()` is lazy).

## 7. Gaps that extra (prefer free) resources would close
- **Free:** API-Football free key used by *date* (`fixtures?date=today/tomorrow`, no season) would give AF fixture ids for matches within ~1 day, unlocking `odds?fixture=` (DC, BTTS, corners, cards), `injuries`, `predictions` on match day — needs a live test with the user's key before coding (5–6 requests per matchday).
- **Free:** The Odds API `alternate_totals_corners` / `alternate_totals_cards` (soccer "other markets") could price corners/cards on the existing per-event call (+0–2 credits each); worth it only with more credits.
- **Paid, cheapest big win:** API-Football Pro (from memory ≈ $19/month, 7 500 req/day, current season — check api-football.com/pricing) — form, stats, injuries, coaches, standings, DC odds and stat-based settlement for every competition incl. Nations League and Romania.
- **Paid:** The Odds API 20K plan (from memory ≈ $30/month — check the-odds-api.com pricing) removes the 500-credit ceiling for odds + settlement.

## 8. UI compile review (diff c82508b..HEAD, ui/** + res/**, 2026-11-10)

Read in full: `slip/BetSlip.kt`, `match/MatchDetailScreen.kt`, `nav/AppRoot.kt`, `onboarding/Onboarding.kt`, `stats/*`, `settings/DiagnosticsReport.kt`; diffs of every other changed UI file and `res/`.

**Fixed (commit `fix(ui): …`)**
- `stats/Charts.kt:237` local `val by = …` (soft keyword used as a name). It probably compiles, but renamed to `dotY` to remove any parser risk.

**Checked, no problem found**
- **Imports.** All icons exist in material-icons-extended 1.7, incl. `Receipt`, `Analytics`, `TravelExplore`, `Newspaper`, `SportsSoccer` and AutoMirrored `ArrowBack`/`ArrowForward`. `FontFamily(android.graphics.Typeface)` is the real `androidx.compose.ui.text.font` factory. `HorizontalDivider` is used everywhere (no `Divider`). `LocalClipboardManager` is still valid in ui 1.7. `R.style.Theme_BetAnalyst` is defined in `values/` and `values-night/`; `@color/window_background(_night)` are defined; there are no other `R.` references.
- **Opt-ins.**
  - `ModalBottomSheet`, `rememberModalBottomSheetState(skipPartiallyExpanded = true)`, `TopAppBar` and `FilterChip` are in files with `@file:OptIn(ExperimentalMaterial3Api::class)`.
  - `stickyHeader(key = …)` (foundation 1.7 signature) has `ExperimentalFoundationApi`.
  - `FlowRow` has `ExperimentalLayoutApi`.
  - `flatMapLatest` has `ExperimentalCoroutinesApi`.
- **Project signatures.**
  - `TrackDraft`/`toPendingBet`/`draftFor*`, `Fmt.*` (signedPct, pct1, plain, parseNum, money(Double?)), `NumberField`, `ProbChip(suffix=)`, `AppCard(container=, onClick=)`, `Pill`, `Stat(valueColor=)` and `EmptyState`.
  - `ExplainLine(news=)`, `WhyThisPick`, `isNewsLine`, `isResearchNote`, `flagsOf`, `isWeakPick` and `BetMath.net/series`.
  - `ActiveTournamentStore.id`, the repository methods and the AiSettingsBridge fields (`available`, `costPerFixtureUsd`, `maxFixturesPerScan`).
  - All screen signatures used by `AppRoot` match, and `BetColors` has the new `series*`/`chartGrid` fields.
- **Kotlin rules.**
  - There are no duplicate top-level classes or functions (public or private) in any UI package.
  - Smart casts are only on local vals; delegated state is copied to locals first (e.g. `ui.undoLabel`).
  - The `when` over `OnboardingTarget?` is exhaustive (3 entries + null) and the `when (level)` over `DiagLevel` is exhaustive.
  - Composables are never called from DrawScope or `remember {}`: colours are read before the `Canvas`.
  - Lambdas returning `Boolean` (`BetSlipStore.toggle`) are passed where `() -> Unit` is expected, which is legal (Unit coercion).
- **Runtime.**
  - `Routes.match` URL-encodes fixture ids (`odds:…`, `fd:…`) and navigation decodes path arguments.
  - LazyColumn keys are unique: the match-pick keys come from the same dedupe key as `picksFor`; day/group keys include the date.
  - Charts guard empty data: `LineChart` needs ≥ 2 points and widens a zero range; Brier max is clamped ≥ 0.0001; calibration `hi − lo ≥ 0.1`; `count − 1` is guarded.
  - Zero-size canvases are harmless.

**Uncertain (can only be confirmed by compiling)**
1. `TabRow` (ScanScreen) may be deprecated in material3 1.3 in favour of `PrimaryTabRow`. That would only be a warning; warnings are not errors in this build.
2. If `FlowRow` is already stable in foundation 1.7, the `@OptIn(ExperimentalLayoutApi::class)` is just an unused opt-in (warning).
3. `leadingIcon = if (cond) { { Icon(…) } } else null` (BetSlip, AppRoot, ScanScreen) relies on the expected type making the inner lambda `@Composable`. This is a common pattern and should compile.
4. `AnimatedVisibility` inside a `LazyColumn` `item {}` (TrackerScreen) resolves to the scope-less overload, because no outer ColumnScope is an implicit receiver there. It compiles; the animation is fine.

**Overall compile risk:** low. I found no definite compile error. The main residual risk is version-specific API detail in items 1–3 above.

## 9. ML compile/runtime review (e11039d: engine/ml/**, data/MlFileStateStore.kt, AppContainer.ml, SettlementWorker.teachModel, ml tests, assets)

**Port vs golden values.** I re-implemented the Kotlin `raw`/`effective`/`scoreProbs`/`calibrate` path line by line in Python (`/tmp/claude-0/qa/kt_port_check.py`) and ran it on all 12 golden predictions, using the golden team keys. λ, raw, final and modelOnly match to ≤ 1.1e-16. Prediction #0 (Man United v Liverpool, E0, priced) gives λH 1.6233874935613652, final [0.35445, 0.26597, 0.37958, 0.56469, 0.59112], identical to the golden values.

**Checked, no problem found**
- **Property names.**
  - `MlPrediction.final` and the named argument `final = …` are fine: `final` is a modifier (soft) keyword, legal as an identifier.
  - `val short`/`long` in MlNames are not keywords.
  - `@Volatile var` in the primary constructor (FIELD target) is fine, as is `@Synchronized` on property getters.
- **Collections.** `ArrayDeque` in MlEngine is `kotlin.collections.ArrayDeque` (no java.util import), so `removeFirst()` is Kotlin's member. It is not the JDK 21 `List.removeFirst` that crashes on Android < 15, and compileSdk is 34 anyway.
- **Visibility.**
  - Internal nested classes (`Team`, `Comp`, `CalFamily`, `Eff`) are only exposed through private or internal members.
  - `internal companion` on `MlProbs` and `internal fun blend/learnedFor` are used from the same module (tests included).
  - There are no exposed-visibility errors.
- **JVM APIs.**
  - `Math.floorDiv(Long, Long)` exists from API 24.
  - `java.text.Normalizer`, `Character.getType`, `lowercase(Locale.ROOT)` and `String.toDouble()` are all fine on minSdk 26.
  - `Int.toChar()` is not deprecated.
- **JSON.**
  - **Assets.** The assets have no `\u` escapes and no NaN/Infinity; raw UTF-8 is read with `Charsets.UTF_8`.
  - **Parser.** It handles negative numbers and exponents (one in GoldenVectors), and `\uXXXX` including surrogate pairs.
  - **Writer.** It uses `Double.toString`, which round-trips exactly, so `exportState` → `importState` is lossless (ints written as ints, re-read via `toInt`).
  - **Seed coverage.** The seed has every competition code `mlCompetition` maps to, plus `UNK`; pools include `INT`/`UNK`; calib has the CLUB and INT families.
- **Golden test resource.** `GoldenVectors.json` in `src/test/resources` is on the unit-test classpath (AGP default), and the test also has a file fallback.
- **Threading.**
  - `container.ml` is a `lazy` that only `LearningPredictionEngine.analyse` (via the provider lambda) and `SettlementWorker.teachModel` touch.
  - The runner runs inside `withContext(Dispatchers.IO)` / WorkManager; no UI path touches `container.ml` or `container.engine`.
  - Building the engine parses about 155 KB of JSON once, off the main thread.
  - The `lazy` caches `null` if loading fails; the engine then passes results through unchanged.
- **Settlement.** `teachModel` runs before the dedupe-key commit, reuses the `finalResult` budget, and marks keys done only after `updateAll`. It resolves sport keys for odds-only fixtures through the data layer's event-to-sport memory.

**Fixed (commit `fix(ml): …`)**
- `LearningPredictionEngineTest.blendKeepsSetsConsistentAndFillsLearned` compared the base engine's (1X − 1 − X) gap with the blended gap, which is only half of it. That passes only if the base gap is exactly 0. It now asserts blended gap = 0.5 × base gap, which is the correct identity for a 50/50 blend with an exactly consistent learning set.

**Uncertain / notes**
- `MlPrediction`/`MlEngine` data classes with `DoubleArray` members only produce the "array in data class" warning.
- Name resolution (aliases, fuzzy matching) was checked only through the golden tests' expected keys; I did not re-derive it by hand.
