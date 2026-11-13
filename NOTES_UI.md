# NOTES_UI — UI agent

## Files (all under app/src/main/java/com/rk/betanalyst/ui/)
- `MainActivity.kt` – ComponentActivity, edge-to-edge, POST_NOTIFICATIONS request (API 33+), reads Long extra `"suggestionId"` (`MainActivity.EXTRA_SUGGESTION_ID`) in onCreate and onNewIntent and opens the suggestion detail.
- `nav/AppRoot.kt` – Scaffold + TopAppBar (title, active-tournament switcher dropdown, settings icon, back arrow on detail/settings) + NavigationBar (Tournaments, Scan, Picks, Tracker) + NavHost. Routes: `tournaments`, `scan`, `suggestions`, `suggestion/{id}`, `tracker`, `settings`.
- `theme/Theme.kt` – Material 3 light/dark, dynamic color on Android 12+.
- `common/Infra.kt` – `AppVmFactory(container, creator)`, `ActiveTournamentStore` (observable wrapper over `SettingsStore.activeTournamentId`), `attempt {}` helper (Result, never swallows cancellation).
- `common/Format.kt` – `Fmt`: money `$1,234.56`, whole-% probabilities, odds, "1 in N", device-time-zone dates, market labels, lenient number parsing.
- `common/Components.kt` – pills (status/tier/edge), KeyValue, Stat, Bullets, NumberField, SwitchRow, ErrorCard, EmptyState.
- `tournaments/` – list with balance, goal progress, rules summary; create/edit/delete dialog (all TournamentRules fields, competitions multi-select + custom text); set active.
- `scan/` – instruction box, quick chips (toggle phrases in the text), 3 output toggles + Claude review, Run scan (parser.parse -> copy toggles -> runner.run(notify=false) on IO), progress/errors (missing key -> "Open Settings"), result card -> open detail. Schedules list + dialog -> upsertSchedule/deleteSchedule then `scheduler.syncSchedules(scans.schedules().first())`.
- `suggestions/` – list (newest first) for active tournament; detail with the 3 parts, notes, Claude review, "Track this" on single, each alternative, same-game builder and each multi builder (dialog with editable description/odds/stake -> PENDING Bet in tracker).
- `tracker/` – summary (balance, goal progress, W–L, hit rate vs avg predicted, Canvas balance chart with dashed goal line), Lessons card, bet list with status pills, add/edit bet (optional legs with market dropdown), settle dialog (Won/Lost/Void/Cashed out/Pending, payout, optional balance-after), delete.
- `settings/` – masked API key fields with show/hide and "Get key" links, Claude model id, notifications toggle, quotas from `football.quotas()`, disclaimer.

## Assumptions
- Active tournament: if none is set (or it was deleted) the Tournaments VM auto-selects the first tournament. A newly created tournament becomes active.
- Run scan uses the active tournament's rules for `parser.parse`; blank instruction -> "next 2 days".
- The UI does not call `scans.saveRequest`; the runner is expected to save the request and the SuggestionSet and return it with its DB id (used for "Open").
- Track this: single -> odds = `sel.odds ?: sel.fairOdds` (dialog warns when only fair price exists); builders -> `combinedOdds`, `combinedProbability`. Default stake: `stakeSuggestion` for single / same-game; the user-entered stake (default $5) for multis. `suggestionId` set when the set id != 0.
- Settlement in UI: WON return = payout field (default stake×odds), LOST 0, VOID stake, CASHED_OUT entered amount; leg results set to WON for won bets, LOST/VOID only for single-leg bets. `balanceAfter` only when the user types it. Back to Pending clears return/balanceAfter.
- Balance chart is computed in the UI from start balance + settled bets in placement order (balanceAfter overrides), matching the rule in `TrackerRepository.currentBalance`; the headline balance comes from `tracker.currentBalance`.
- Manual legs get `fixtureId = "manual:<placedAt>:<index>"`, `kickoff = placedAt`.
- Schedules are shown as "Daily hh:mm" (ScanSchedule has no weekday field).
- Default Claude model in UI: `claude-sonnet-5-5` (blank field saves this).

## Contract gaps / requests
1. `SettingsStore` is not observable – worked around with `ui.common.ActiveTournamentStore` (process singleton). Other packages changing `activeTournamentId` will not be seen by the UI until restart.
2. `TrackerRepository.currentBalance` is a suspend call, not a Flow – tournament list balances refresh on screen entry / when tournaments change; tracker recomputes on every bets emission. A `balance(tournamentId): Flow<Double>` would be cleaner.
3. `ScanRunner.run` has no progress callback – UI shows an indeterminate bar with a static message.
4. Manual settlement in the UI does NOT call `scans.addSettled` / learner; it relies on the AI/work settlement worker to pick up settled bets. Please make sure the worker (a) does not overwrite user-settled bets, (b) feeds user-settled bets to the learner exactly once, (c) skips legs with `fixtureId` starting `manual:`.
5. `Selection` has no competition field, so the detail screen cannot show the competition name.
6. `ScanSchedule` has no days-of-week; UI labels schedules "Daily".
7. Notification tap: PendingIntent should target `com.rk.betanalyst.ui.MainActivity` with Long extra `"suggestionId"` (activity is not singleTop; both onCreate and onNewIntent are handled).
8. `deleteTournament` cascade (bets, suggestions, schedules) is up to DATA; the UI warns that history may be removed.
9. `DataResult.Err.missingKey` is shown raw (e.g. "footballData"); a human label would be nicer.

---
## Round 2 (calendar scanning, redesign, icon, diagnostics)

### Changed / new files
- `ui/scan/ScanViewModel.kt`, `ui/scan/ScanScreen.kt` – rewritten. The Scan tab has two tabs: **Calendar** and **Schedules**.
  - Calendar flow: pick dates with a DateRangePicker dialog (tap one day = single day; past days blocked; max `CompositeFootballGateway.MAX_RANGE_DAYS` = 14) or the quick chips (Today / Tomorrow / Weekend / Next 3 / Next 7). Default window: today to today+2.
  - Competitions: chips preselected from the active tournament's rules. Competitions where `Competitions.noFreeOddsSource(name)` is true get a "needs API-Football Pro" label.
  - Load matches: `football.fixtures(...)`, grouped by day, then by competition (device time). Gateway warnings and errors are shown; there is an empty state when nothing is found.
  - Tick matches (or Select all), then Scan N / Scan all. This builds a `ScanRequest` with `fixtureIds`, the chosen window, the competitions of the ticked matches, the 3 part toggles and the Claude toggle, then calls `runner.run(notify=false)`. On success the detail opens automatically.
  - **The picked dates always set from/to; the parser is not called.** The optional text goes into `instruction` as "Calendar scan … dates fixed by the user: <window>. User note: <text>".
  - "Run in background" switch: calls `scheduler.runNow(request)` and shows a message that a "Scan ready" notification will follow.
  - Live progress text from `(runner as? DefaultScanRunner)?.progress`, plus the hint "Scans can take several minutes on free keys".
  - Errors use `DetailedErrorCard`: full multi-line message, selectable, "Copy error" button, and for a missing key "Open Settings" with the provider name.
- `ui/theme/Theme.kt` – brand theme, dark-first. Dynamic color is off. `LocalBetColors` holds the probability band colours (≥70 green / 55–70 amber / <55 neutral), win/loss, the amber accent and chart colours. Rounded shapes; bold tabular numbers.
- `ui/common/Components.kt` – new `AppCard`, `ProbChip`, `PartHeader`, `DetailedErrorCard`; `EmptyState` now takes an icon; `Stat` is bigger, accepts a modifier and can be coloured; `SectionHeader` is uppercase in green.
- `ui/common/Format.kt` – adds `provider(key)` (footballData → football-data.org, apiFootball → API-Football, oddsApi → The Odds API, anthropic → Claude (Anthropic)), `dayOf`, `time`.
- `ui/common/Infra.kt` – `readable()` now gives exception type, message and root cause.
- `ui/suggestions/*` – numbered part headers (1 Single outcome · 2 Same-game builder · 3 Multi-match builders), probability chips, larger odds and chance. When the set has no picks, notes[0] is shown in an amber card at the top.
- `ui/tracker/*`, `ui/tournaments/*` – brand colours, empty states with icons.
- `ui/settings/*` – "Run diagnostics" calls `work.ScanDiagnostics.run(container)` on IO. Lines are coloured by OK:/WARN:/FAIL:/INFO:, selectable, with "Copy report".
- `res/drawable/ic_launcher_background.xml` (pitch green with mowing stripes and a faint centre circle), `ic_launcher_foreground.xml` (football with an amber rising trend arrow), `ic_launcher_monochrome.xml`, and `res/mipmap-anydpi-v26/ic_launcher.xml` + `ic_launcher_round.xml`. All shapes sit within 31.5dp of the centre (safe zone 33dp). The manifest now uses `@mipmap/ic_launcher` and `@mipmap/ic_launcher_round`.

### Gaps / requests
- **The runner must honour `fixtureIds` and the given from/to without re-parsing time words in `instruction`** (the instruction now says the dates are fixed).
- UI now references `data.remote.Competitions`, `data.remote.CompositeFootballGateway.MAX_RANGE_DAYS`, `work.DefaultScanRunner.progress` and `work.ScanDiagnostics` directly, as the coordinator asked.
- Window background is still the platform `Theme.Material.NoActionBar` (dark), so light-mode users see a brief dark frame at launch.

---
## Round 3 (AI research, builder preferences, explanations)

### Files
- New: `ui/scan/ScanPrefsStore.kt` – saves the last-used BuilderPreferences and the useAiResearch choice per tournament (SharedPreferences "ui_scan_options").
- New: `ui/settings/AiSettingsBridge.kt` – the only UI file that touches `ai.AiSettings`. It reads and writes researchEnabled, maxFixturesResearchedPerScan, maxSearchesPerFixture and monthlyBudgetUsd, and reads `monthSpendUsd()`. The per-match cost is `AiSettings.estimateUsd(model, 15k in, 1.5k out, maxSearches)`, a rough estimate.
- New: `ui/suggestions/Explain.kt`
  - News lines (amber, newspaper icon).
  - Expandable "Why this pick": reasons, risks, and flag codes in plain words (COACH_CHANGE, DERBY, LOW_INFO, DRAW_RISK, WEAK_FAVOURITE, MISSING_KEY_PLAYERS, AI_ADJ, DEAD_RUBBER, MOTIVATION_*).
  - Builder value/rationale lines.
  - Notes with research notes grouped first.
  - Tappable source links that open the browser.
- Changed: `ui/scan/ScanViewModel.kt`, `ScanScreen.kt`
  - Options card gets an "AI news research" switch. It defaults to on when a Claude key exists and research is enabled; otherwise the last saved choice is used. It shows the research limits, ≈ cost per match and this month's spend.
  - Builder preferences: Low / Medium / High target odds (validated as rising, 1.2–1000), max legs 2–10, the corners/props switch, the one-per-match switch. Sent as `request.builderPreferences` and `request.useAiResearch`, and saved per tournament on each scan.
- Changed: `ui/suggestions/SuggestionDetailScreen.kt` – the single pick and each alternative show news lines and "Why this pick". Builders show the rationale from notes and leg reasons. The notes card uses NotesBlock.
- Changed: `ui/settings/SettingsViewModel.kt`, `SettingsScreen.kt` – new "AI research" card: enabled switch, matches per scan (1–10), searches per match (1–5), monthly budget, this month's spend with a budget bar, ≈ per-match cost, Save, and "Reset spend" (shown only when AiSettings has a reset method).
- Changed: `ui/tracker/TrackerScreen.kt` – lessons are grouped by known "Prefix:" (AI/News/Research → "AI adjustments", Calibration, Markets, Draws, Flags, Weights/Model → "Model weights", Staking, Builders). Lines like "<market>: won X of Y" go under Markets; everything else goes under General. Headers appear only when there is more than one group. The learner's text is unchanged.

### Needs others
- **AI:** `AiSettings` has no way to reset the month's spend (`addSpend` ignores negative values). Please add `fun resetMonthSpend()`, or any no-arg method with "reset" in its name; the UI finds it by name.
- **ENGINE:** `Selection` has no flags field, so flags are read from codes that appear in the reason/risk text. Please keep codes in the text (e.g. "LOW_INFO: …") or add flags to Selection.
- **ENGINE / AI:** builders have no EV or rationale field. The UI shows notes that mention the builder's title or tier (or "same-game") together with EV / expected value / rationale, plus leg reasons containing EV. News lines must start with "News:", and sources should be plain http(s) URLs inside reasons or notes.
- **Learner:** to get headed groups in the Lessons card, start lines with a prefix such as "AI adjustments: …", "Calibration: …", "Draws: …".

---
## Round 4 (v1.3)

### New files (all under app/src/main/java/com/rk/betanalyst/ui/)
- `slip/BetSlip.kt` – `BetSlipStore` (process-wide, in memory), `SlipItem`, slip keys, `SlipViewModel` (activity scoped in AppRoot), `AddToSlipButton`, `SlipBar`, `SlipSheet` (ModalBottomSheet).
- `match/MatchDetailScreen.kt` – route `match/{sid}/{fid}` (fid is `Uri.encode`d; `Routes.match(sid, fid)`), `buildMatchData` (pure), `MatchDetailViewModel`, "How to read this" sheet.
- `stats/StatsMath.kt` (pure), `stats/Charts.kt` (Canvas `LineChart` with tap-to-inspect, `CalibrationChart`, `BrierBars`, `Legend`), `stats/StatsViewModel.kt`, `stats/StatsScreen.kt` – route `stats`.
- `onboarding/Onboarding.kt` – `OnboardingStore` (SharedPreferences "ui_onboarding", key "done_v1", observable) + 3-card `OnboardingOverlay`. Settings › About has "Show the intro again".
- `settings/DiagnosticsReport.kt` – diagnostics grouped by keyword into collapsible sections (API keys, Tournament, Fixtures and competitions, Quotas, Claude and AI research, Phone and schedules, Other) with a summary line; FAIL sections open by default; "Copy report" copies the raw lines. `work/ScanDiagnostics.kt` untouched.
- `res/values/themes.xml`, `res/values-night/themes.xml`, `res/values/colors.xml` – `Theme.BetAnalyst` (light / night window background = Compose background).

### Behaviour
- **Navigation:** tabs Tournaments, Scan, Picks, Bets (was Tracker), Stats. Back arrow on suggestion, match and settings. Picks tab stays selected on suggestion/match.
- **Bet slip:** "Add to slip" (one tap, toggles to "In slip") on the single, each alternative, the same-game builder, each multi, every pick on the match screen and the single on each Picks card. A bar above the nav bar shows count + total stake; "Review" opens the sheet: tournament picker (active preselected, switchable), balance and the staking-rule minimum (`ruleMinStake`: balance × minStakeFraction while balance ≤ stakeThreshold, else stakeFractionAbove if set), one-bet-at-a-time warning, per-entry odds/stake fields, total stake and returns, "Track N bets". Each entry becomes its own PENDING bet via the shared `TrackDraft.toPendingBet(...)` (same semantics as "Track this", now also used by the dialog). Defaults unchanged: single/same-game stake = `stakeSuggestion`, multis = the multi stake field; odds = `sel.odds ?: sel.fairOdds` / `combinedOdds`. Validation as in the dialog (odds ≥ 1, stake ≥ 0). Bets placed together get placedAt = now + index. "Track now…" keeps the old dialog. The slip is lost if the process dies.
- **Quick settle (Bets tab):** pending bets show Won / Lost / More…. Won = `BetMath.settle(b, WON, null, null)` (payout stake × odds), Lost = return 0; same leg rules as the dialog. An Undo banner (8 s) restores the bet exactly.
- **Match screen:** scoreboard header (competition, teams, kickoff in device time, expected goals and ratings from ModelView, confidence badge); 1X2 bars model vs market (animated once) with the biggest gap called out; Over 2.5 and BTTS rows; "What the model sees" (ModelView.reasons); News and sources (News: lines of this fixture's picks + research notes mentioning either team); every pick of the fixture in the set (single, alternatives, builder legs; deduped by market+pick+line) with odds, model/market/learning %, value, gap vs market, roles, "Why", Add to slip.
- **Picks list (PM feedback):** kickoff is the headline time, "Scanned …" small at the bottom; Upcoming / Past filter (past = last kickoff > 2 h ago); chip reads "69% model"; value pill and "Below break-even (needs 73.5%)".
- **Expected value everywhere odds exist:** EV = p × odds − 1, only with a real bookmaker price (`expectedValue`), builders only when every leg is priced (`builderValue`). Weak picks (EV < 0 or flag BELOW_BREAK_EVEN in `Selection.flags` / risk text) get neutral pick colour and a red line.
- **Stats tab:** profit, ROI (profit / non-void stakes), hit rate (won/lost only), average odds, W–L, current and longest streaks, bankroll line (BetMath.series) with start and goal lines, by bet type (single / same game / multi by tier word in the description). Model accuracy from `scans.settledSince(0L)` (all tournaments): rolling won vs predicted (window 10 from 20 picks, 20 from 60), Brier ours vs market (`marketProbability != null` subset) and ours vs learning model (`learnedProbability != null` subset), calibration bins 0–40/40–50/…/90–100 (chart + table), by market. Empty states throughout; tap a chart to read values.
- **Scan (PM device feedback):** day headers are opaque `stickyHeader`s, the list is clipped and the tab row has zIndex 1; bottom area is one hint line + "Run in background" chip + one primary button ("Scan all (28)" until something is ticked, then "Scan 3"); hint shows the AI research estimate (cost per match × min(matches, matches-per-scan cap)); "Tick all N" per competition card. Match-row context (odds / favourite) is not done: Fixture carries no odds.
- **Theme:** headings and numbers use the platform condensed sans ("sans-serif-condensed"), tabular figures on every style; section headers are sentence case. Chart series colours (model / actual / market / learning) validated for CVD in both modes; charts also use dashes and legends.

### Requests to PM
1. **Manifest:** change the application (or activity) theme to `android:theme="@style/Theme.BetAnalyst"` to remove the dark launch flash in light mode. MainActivity already calls `setTheme(R.style.Theme_BetAnalyst)` before `super.onCreate`, which fixes the window but not the system starting frame.
2. **Engine:** please fill `SuggestionSet.modelViews[fixtureId]` and `competitions[fixtureId]` for every fixture that appears in the set (not only the single), and keep `Selection.marketProbability` margin-free. Without ModelView the match screen falls back to 1X2 picks found in the set (rare) and hides xG.
3. **Settlement:** `SettledSelection.marketProbability` for manual bets is 1/odds (margin included, see NOTES_ENGINE) which flatters our Brier vs market; please pass null there. `learnedProbability` should be copied from the stored Selection.
4. **Bet** has no tier/kind field; the Stats "by bet type" split reads LOW/MEDIUM/HIGH from the description. A `kind` field would be cleaner.
5. Match rows in Scan could show the market favourite if `Fixture` carried cached 1X2 odds (optional).
