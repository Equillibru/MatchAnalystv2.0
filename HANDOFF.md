# Bet Analyst App — Technical Handoff (v1.3)

10 Nov 2026 · supersedes the 10 Nov v1.2 handoff · project manager: Claude (coordinating 3 agents)

## Summary

Bet Analyst (Kotlin, Jetpack Compose, `com.rk.betanalyst`) is the user's Android app for a virtual-money football
betting tournament with friends. The user builds it in Android Studio on a Windows PC and runs it on a Samsung
Galaxy S22 Ultra (SM-S908B).

**v1.3 (versionCode 4)** delivers the two goals of this round:
1. **UI/UX upgrade**:
   - match detail and reasoning screen
   - one-tap bet slip
   - Stats dashboard with model-accuracy charts
   - visual polish and onboarding
2. **A learning predictive model**: a ratings model pre-trained on 145k free historical matches that keeps learning
   on the phone from every finished match the app analysed.

**Status:** v1.3 is **not yet built by the user**.
- All pure-JVM code (core, engine, learning model, data parsers, mappers) **compiled with a real Kotlin compiler** in
  the workspace, and **96/96 unit tests pass**.
- UI (Compose), work/, ai/ and the Room repositories were checked by independent read-through reviews only.

## Evidence gathered this round (on device, v1.2)

| Check | Result |
|---|---|
| v1.2 build | Compiled and installed (APK `app-debug.apk`, versionCode 3, built 10 Nov 00:43). Android Studio upgraded AGP 8.5.2 → **8.13.2** (kept). |
| Calendar, Nations League | **Works**: 28 fixtures listed for 12–13 Nov (Armenia–Cyprus, Turkey–Belgium, England–Croatia …). The v1.0 scan bug is fixed. |
| Diagnostics | All 4 keys OK. Claude `claude-sonnet-5-5` answered; web research OK (≈ $0.04/search, $0.86 of $5 spent). API-Football free plan refuses season 2026, so the fallback is used. The Odds API has 478/500 credits. Battery optimisation is ON (tell the user to set Unrestricted). |
| 0 club fixtures 10–17 Nov | **Correct**: international break. Next: PL 21 Nov, UCL 24/25 Nov, UEL/UECL 26 Nov. |
| Real picks | Armenia–Cyprus "1X @ 1.36" (69%) and Slovakia–Faroe "1 @ 1.36" (62%). **Both negative EV** (−6% / −16%). The engine underrated strong national-team favourites (shrink to 50/50 without free team stats). |
| Active tournament "Europe" | $10 balance, 10 club competitions, **Nations League not included** (only checked via the calendar). |

## User decisions (10 Nov)

- Source of truth: user-supplied v1.2 source (root + `app/`), baseline commit `c82508b`.
- Build order: stabilise v1.2 first. It already compiled, so the upgrade proceeded.
- ML approach: **pre-trained + learns on phone**, no running cost.
- UI priorities: all four (match detail, faster bet slip, dashboard, polish).
- No-value singles: **still suggest the best-value pick with a clear "Below break-even" warning**.
- Staking: **keep the tournament rule exactly** (≥ 50% of balance until > $100), even for negative-EV picks.
- Approved running a Kotlin compiler from PyPI in the workspace.

## What changed in v1.3 (21 commits on top of v1.2)

| Area | Change | Owner |
|---|---|---|
| Learning model | `engine/ml/` (MlEngine, types, maths, team resolver, JSON). Seed in `assets/ml/` (65 KB weights + 91 KB aliases, trained through 2026-10-06). `LearningPredictionEngine` wraps the old engine: 1X2 / DC / O-U 2.5 / BTTS blended 50/50 when priced, 70% model when unpriced. `Selection.learnedProbability`, `MatchAnalysis.model`, `SuggestionSet.modelViews`. State in `filesDir/ml_state.json`. SettlementWorker `teachModel()` learns from every analysed match. | ML agent + PM |
| Engine | Value-first single ranking; `BELOW_BREAK_EVEN` flag, risk line and note. Contradiction check reads the goal line from pick text (fixed a v1.2 test failure found by the first real compile). | PM |
| UI | Tabs: Tournaments, Scan, Picks, Bets, Stats.<br>Match detail `match/{sid}/{fid}`.<br>Bet slip (bar and sheet, tournament picker, shared `TrackDraft.toPendingBet()`).<br>Quick Won/Lost with Undo.<br>Stats (profit, ROI, streaks, bankroll, Brier for engine vs market vs learning model, calibration).<br>Picks by kickoff, Upcoming/Past, EV pill, break-even line.<br>Scan: sticky headers fixed, one compact button, tick-all, AI cost hint.<br>Grouped diagnostics.<br>Light/dark window themes; 3-card onboarding. | UI agent |
| Data | Free-key settlement fixed (event→sport memory, one `/scores` call per sport, 3-day guard).<br>401 out-of-credits vs bad key.<br>429 retries.<br>API-Football error kinds.<br>Name aliases (Lyon, Rennes, Brest…).<br>"No matches scheduled" + next date.<br>**No destructive migration on upgrade**.<br>Parser JVM tests. | QA agent |
| Work | Diagnostics: INFO for international break, scope line, Nations League hint.<br>Settlement: competition passed to the stub, dedupe keys saved first, never overwrites user-settled bets, v1.3 fields copied. | QA patches, applied by PM |
| Storage | No Room schema change (DB stays version 1). `learnedProbability` is stored inside `SettledEntity.flagsJson` as an `LP:<value>` entry. `StoredDataCompatTest` proves v1.2 rows and bodies still decode. | PM |
| Manifest | `android:theme="@style/Theme.BetAnalyst"` | PM |

## Learning model: honest results (see NOTES_ML.md)

| Segment | Metric | Base rates | Bookmaker | Model | Model + market |
|---|---|---|---|---|---|
| 11 app leagues, 1X2 (13,448 matches, 2022/23 → 2026/27) | log loss | 1.072 | **0.9625** | 0.9785 | 0.9608 |
| Nations League 1X2 (669) | log loss / accuracy | 1.052 / 45% | no odds | **0.873 / 63%** | — |

- **It does not beat the bookmaker on club leagues.** Value bets at Bet365 prices lose money.
- It is well calibrated where team data is thin (internationals, cups). That is the main reason it ships.

## Verification

| Check | Result | Verified how |
|---|---|---|
| core + engine + engine/ml + data/remote + data mappers + all tests | **Compiles; 96/96 tests pass** (incl. 12 golden predictions matching Python to 1e-6) | Real kotlinc 2.3.10 at `-language-version 2.0 -api-version 2.0` with the serialization plugin. JUnit/Room/OkHttp replaced by API-faithful stand-ins. Rerun: `bash tools/jvm-check/run.sh` |
| ui/** + res/** | No definite compile errors | Independent read-through review (QA agent, NOTES_QA §8). One soft-keyword name fixed. |
| engine/ml port vs Python reference | All 12 golden predictions identical to < 1.1e-16 | Line-by-line Python re-implementation (NOTES_QA §9) **and** real Kotlin test run |
| Cross-package imports (98 Kotlin files), XML, JSON assets | All resolve or parse | Script |
| Android build (Gradle, Compose, Room KSP, WorkManager) | **Not run** | User's first build |
| Live API calls from the app | Only on the user's phone | — |

**Compile-risk hotspots to watch on the first Android build:**
- `FontFamily(Typeface)` in Theme.kt
- `ModalBottomSheet` / `rememberModalBottomSheetState(skipPartiallyExpanded = true)`
- `stickyHeader` opt-in
- `Icons.Filled.Receipt`
- `R.style.Theme_BetAnalyst`
- `leadingIcon = if (…) { { Icon(…) } } else null` lambdas
- `AnimatedVisibility` inside a `LazyColumn` item (TrackerScreen)
- `TabRow` deprecation (warning only)

## Open gaps and resources

| Gap | Effect | Fix (free first) |
|---|---|---|
| Android code can't be compiled in the workspace (Maven/Google blocked) | UI/Room/WorkManager errors surface only on the user's PC | **Free:** GitHub repo + GitHub Actions Android build on every change (needs user's GitHub). |
| Seed trained through 2026-10-06 (clubs to 2026-09) | ~5 weeks of results missing until the phone learns them | Rerun `tools/ml/src/run_all.sh` to refresh. Or the user downloads current football-data.co.uk CSVs (blocked here) and attaches them. |
| No odds for internationals, cups or BTTS in the training data | Can't measure model vs market there | football-data.co.uk has club odds only. Paid historical odds feeds are the alternative. |
| API-Football free plan has no current season | No stats, injuries, lineups, DC/BTTS odds; corners/cards legs never settle | **Free, untested:** AF by date (today−2…today+1) on match day. **Paid:** API-Football Pro (≈ $19/month, unverified). |
| The Odds API 500 credits/month | Limits odds + settlement | **Paid:** 20K plan (≈ $30/month, unverified). |
| Romania SuperLiga has no free odds source | Model-only predictions there | None found. |
| Bet slip held in memory | Lost if Android kills the app | Small Room table (needs migration) or SharedPreferences JSON. |
| Blend weights 0.5 / 0.7 fixed | Not yet learned from the user's own results | After ≥ 200 settled picks, compare Brier scores in Stats and shift the weight. |
| Phone Android version unknown | — | Settings → About phone. |

## Next steps

1. **User:** extract `BetAnalyst-v1.3.zip` into a **new folder**, open it in Android Studio, Build → Make Project, then
   `gradlew test` in the Terminal. Send any errors verbatim.
2. **User:** install over v1.2 **without uninstalling** (same debug signature on the same PC keeps all data).
   Run a Nations League scan (12–17 Nov), open a match detail, add a pick to the slip, and check Stats.
3. **PM:** fix first-build errors (if any) using `tools/jvm-check/run.sh` to re-verify the pure-JVM code.
4. Later: learn the blend weights, persist the slip, a GitHub Actions build, refresh the seed monthly.
