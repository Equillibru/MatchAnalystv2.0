# Bet Analyst v2 — model review (phase 0)

Model and Data agent, 13 Nov 2026. Based on reading the v1.3 code and running what runs in the
workspace. Paths are relative to the repository root; `engine/` means
`app/src/main/java/com/rk/betanalyst/engine/`.

Every statement is tagged where it matters: **[read]** = taken from the code, **[ran]** = produced by
running `python3 -B model/check_reference.py` or the scripts named, **[recommend]** = my proposal,
**[unverified]** = not checked.

## Short answers

| Question | Answer |
| --- | --- |
| a. Expected goals and a scoreline table? | Both engines compute expected goals per team and a scoreline grid internally. Neither returns the grid: the old engine reads market probabilities from it and discards it; the learning model returns only five numbers (home, draw, away, over 2.5, both teams score), and after its calibration step those five no longer belong to one grid. |
| b. Same-match combinations today? | An approximation: leg probabilities multiplied, then corrected with a hand-written table of pairwise correlations (`engine/Correlation.kt`). It is not computed from the score grid. On a test match it was off by up to 0.09 in probability and gave 8% to an impossible combination. Requirement B3 needs the grid stored per fixture and combinations summed over its cells. All four first-release markets can be read exactly from a grid. |
| c. Python or Kotlin on the server? | Python for the model jobs (training, daily forecasts, scoring), with the grid stored in the database; the price-a-builder server function only sums stored cells and is checked against Python golden cases. Retire the on-device Kotlin model once the app reads forecasts from the server. |
| d. Count markets? | Per-team, per-match counts from the provider's match statistics, a shrunk for/against rate model with a negative binomial spread. None of it can be validated today: the repository holds no historical match statistics. |
| e. Storing and scoring? | One immutable forecast row per fixture, source and time, with the grid; odds snapshots with the last one before kickoff marked as closing; weekly log loss and calibration per competition for model, market, blend and the analyst's shadow forecast. |

---

## a. What the current model produces

There are two models in v1.3, stacked.

### The old engine (form model)

- `engine/GoalModel.kt` **[read]**: `teamRates()` turns the last 7 non-friendly matches (goals capped at 4,
  venue-neutralised, blended with season goals per match, shrunk to 1.35) into an attack and defence rate
  per team. `expectedGoals()` returns `(lambdaHome, lambdaAway)`, clamped to 0.15–4.5.
- `engine/ScoreMatrix.kt` **[read]**: `ScoreMatrix.build()` makes an 11 × 11 grid (0–10 goals each) from two
  independent Poisson distributions (`Distributions.poissonPmf`), the Dixon-Coles low-score correction with
  rho −0.10, and a multiplier on the diagonal (`drawInflation`, default 1.0). It offers `homeWin()`, `draw()`,
  `awayWin()`, `totalOver(line)`, `totalUnder(line)`, `btts()`, `teamOver/Under()`. So a true scoreline table
  exists here.
- `engine/MatchAnalyser.kt` **[read]**: `analyse()` builds the grid once (line 93) and reads each market from
  it. Then, per selection (`sel()`), `final = w × market + (1 − w) × model` with `w = LearnedParams.marketWeight`
  (default 0.70), a fixed 10% share for the provider's own prediction (`MatchContext.PROVIDER_WEIGHT`),
  AI news nudges of at most ±5 points (`NewsAdjuster`), and a per-market calibration step (`Calibrator.adjust`).
  **The grid is not kept**: `MatchAnalysis` carries selections and three 1X2 numbers only.
- After those per-market adjustments the selections are no longer the margins of the grid they came from.

### The learning model (ratings model)

- Python reference `tools/ml/src/engine.py`, Kotlin port `engine/ml/MlEngine.kt` + `MlMath.kt` **[read]**.
- Ratings layer: `Engine.lambdas()` computes `lamH`, `lamA` from team attack/defence ratings, competition
  scoring level `mu`, home advantage `h` and league-strength pools. `score_probs()` (Kotlin
  `MlMath.scoreProbs`) builds the same kind of Dixon-Coles grid (rho −0.06 in the shipped seed, 0–10 goals)
  **but only accumulates five sums while looping** and returns `[pH, pD, pA, pOver2.5, pBTTS]`. The grid is
  never materialised or returned. `MlMath.mostLikelyScore` rebuilds it once more just to find the top cell.
- Learning layer: `Engine.calibrate()` applies three separate formulas:
  1X2 through a three-way logistic on the log of the raw probabilities (plus the log of de-vigged bookmaker
  probabilities when odds are given), over 2.5 through its own logistic, both-teams-score through a third.
  Weights are per competition family (`CLUB`, `INT`) plus small per-competition offsets, updated online by
  `_sgd_calib()`.
- What `MlEngine.predict()` returns (`MlTypes.kt`, `MlPrediction`) **[read]**: `lambdaHome`, `lambdaAway`,
  `mostLikelyScore`, and three sets of the five numbers: `raw` (grid only), `modelOnly` (calibrated, no
  market), `final` (calibrated with market 1X2 and over/under 2.5 when given). Double chance and the "No" /
  "Under" sides are derived by addition and subtraction (`MlProbs`).
- Consequences **[read]**, with numbers **[ran]**:
  - Only the 2.5 goal line is covered. Other lines come from the old engine alone.
  - Both-teams-score never sees a market price (the training data had none).
  - `modelOnly` and `final` are not the margins of any one grid. Example from the shipped seed, Arsenal v
    Chelsea, no odds: grid gives 0.6480 / 0.2180 / 0.1340 / over 0.5221 / BTTS 0.4748; calibrated gives
    0.6689 / 0.2001 / 0.1310 / 0.5516 / 0.5086.
  - With odds, the 1X2 formula leans almost entirely on the bookmaker: shipped `CLUB` weights are −0.05 on the
    model's log probability and 1.20 on the market's (`app/src/main/assets/ml/model_weights.json`, `calib.CLUB.m1x2`).
    NOTES_ML says the same in words.

### How they are blended (`engine/ml/LearningPredictionEngine.kt`, `blend()`) **[read]**

- Applies only to selections `learnedFor()` covers: 1X2, double chance, over/under 2.5, both teams score.
- Match has bookmaker 1X2 prices: `0.5 × old engine + 0.5 × learning final` (`WEIGHT_PRICED`).
- No prices: `0.3 × old engine + 0.7 × learning modelOnly` (`WEIGHT_UNPRICED`).
- Both weights are constants, never fitted. In the priced case the market enters twice: once inside the old
  engine's 70% blend and once inside the learning model's `final`.
- The learning model's own value is kept on `Selection.learnedProbability`; expected goals shown on the
  match screen are the learning model's (`ModelView.expectedHomeGoals`).

### Coverage of the 22 competitions by the shipped seed **[ran: listed from the seed file]**

Competition codes in the seed: `E0 SP1 I1 D1 F1 P1 B1 RO1 T1 N1 G1 SC0 AUT SUI DEN POL NOR SWE UCL UEL UECL UNK
INT_FR INT_Q INT_NL INT_T`. Denmark, Norway and Sweden exist as rating pools. **The English Championship has
no code or pool**, and the Africa Cup of Nations (finals and qualifiers) has no alias, so it would fall to
`UNK` unless mapped to `INT_T` / `INT_Q`. `LearningPredictionEngine.mlCompetition()` maps only the 15 v1.3
competitions. NOTES_ML records gaps in the training data: Romania stops 2024-12, Greece is missing
2022-07 → 2024-11. I did not re-check those against data (the data is not in the repository).

---

## b. Same-match combinations

### Today **[read]**

- `engine/Correlation.kt`: every leg gets a tag (`HOME_SIDE`, `GOALS_HIGH`, `BTTS_YES`, …). A fixed table gives
  a correlation per pair of tags. `pairJoint()` computes `pi·pj + rho·sqrt(pi(1−pi)pj(1−pj))`, clamped to the
  Fréchet bounds; `joint()` multiplies all leg probabilities and then one correction factor per pair, and
  clamps again. `jointForLegs()` feeds it `Selection.modelProbability`, the blended and calibrated number.
- `engine/BuilderOptimiser.kt`: `bestSameGame()` searches 3–5 legs, one per market group, rejects hard
  contradictions (`contradicts()`), and scores by `Correlation.jointForLegs`. `bestMulti()` multiplies leg
  probabilities across matches (correct when the legs are in different matches).
- So it is **an approximation, not a joint computation**: the score grid is not consulted, the correlations
  are constants that do not depend on the match, and pairs not in the table are treated as independent
  (for example home win with over 2.5, or home win with both teams score).
- The builder is a suggestion tool only. v1.3 has no user-built bet, no 5% margin (B5) and no odds cap (B6).

### How far off it is **[ran]**

`model/check_reference.py` builds one grid (expected goals 1.60 and 1.10, rho −0.06) and compares the exact
joint probability with the plain product and with the v1.3 formula (re-typed from `Correlation.kt`, pairs
among the four first-release markets):

| Legs | Exact from grid | Plain product | v1.3 formula |
| --- | --- | --- | --- |
| 1 + Over 2.5 | 0.2960 | 0.2443 | 0.2443 |
| 1 + BTTS Yes | 0.2239 | 0.2603 | 0.2603 |
| Over 2.5 + BTTS Yes | 0.4142 | 0.2732 | 0.3604 |
| 1 + Over 2.5 + BTTS Yes | 0.2239 | 0.1318 | 0.1739 |
| 1X + Under 3.5 + BTTS Yes | 0.2200 | 0.2873 | 0.2621 |
| X + Under 2.5 | 0.1997 | 0.1299 | 0.1629 |
| X + BTTS Yes + Over 2.5 | 0.0634 | 0.0719 | 0.0948 |
| 2 + BTTS No + Under 2.5 | 0.1075 | 0.0578 | 0.0737 |
| 12 + Over 1.5 + BTTS Yes | 0.3507 | 0.3015 | 0.3686 |
| X + BTTS No + Over 1.5 | 0.0000 | 0.0919 | 0.0807 |

The last row is impossible (a draw with a team not scoring is 0–0) and `contradicts()` does not catch it: it
has no rule for the draw. Paying out model odds on errors of this size is not acceptable for B3/B5.

### What can be read exactly from a score grid

Every market that is a function of the final score `(home goals, away goals)`:

| Market | Cells |
| --- | --- |
| Match result 1 / X / 2 | `i > j`, `i = j`, `i < j` |
| Double chance 1X / X2 / 12 | `i ≥ j`, `i ≤ j`, `i ≠ j` |
| Over/under total goals, any half line | `i + j > line`, `i + j < line` |
| Both teams to score yes / no | `i ≥ 1 and j ≥ 1`, otherwise |
| (also possible later) team goals, exact score, handicap, odd/even | functions of `(i, j)` |

All four first-release markets are exact. A same-match combination is the sum of the cells that satisfy
every leg. A sum of zero is a contradiction (B4) with no rule list to maintain. Not readable from the grid:
anything that is not a function of the 90-minute score (saves, offsides, corners, cards, half-time markets,
players).

### What must change for B3 **[recommend]**

1. **Produce and keep the grid.** Add a function next to `score_probs()` that returns the grid itself, and
   store it per fixture and model version (section e). 11 × 11 = 121 numbers; the tail mass beyond 10 goals
   per side is folded in by the existing normalisation.
2. **One grid must agree with the probabilities shown per market.** Today the shown numbers come from
   separate calibration and blending steps, so "combined" and "single leg" prices would disagree. Proposed:
   decide the target single-market probabilities first (blend of model and market for 1X2, over/under 2.5 and
   both teams score), then adjust the raw grid so its margins equal those targets exactly, by iterative
   proportional fitting (scale the cells of each outcome class in turn until all three partitions match;
   a few dozen iterations). Everything shown is then read from that one adjusted grid: single legs,
   double chance, other goal lines and every combination. A leg alone and the same leg inside a builder can
   never disagree. This needs a small reference implementation and golden cases; it is not written yet.
   - Simpler fallback if that proves fragile: publish the raw ratings grid as the model, and treat the
     market blend as a re-fit of the two expected-goals numbers (and rho) to the target 1X2 and over 2.5.
     Fewer parameters, margins match only approximately.
3. **Pricing function** (server): input = fixture id + legs; group legs by fixture; for each fixture sum the
   cells satisfying all its legs; multiply across fixtures (different matches are treated as independent);
   apply B5 (bookmaker odds for multi-match legs that have them, otherwise fair odds × 0.95) and B6 (cap).
   Reject when any fixture's sum is zero (B4).
4. **Golden cases** for the "1e-6 against the reference" success measure: the Python reference emits grids
   and priced builders as JSON; the server function's tests replay them. The table above is a first set.
5. **Retire** `Correlation.kt` for goal markets. It could stay only for the suggestion tool until that is
   rebuilt, but must not price anything a user can bet.
6. Count-market legs in the same match as goal legs are a separate problem (section d).

---

## c. Which implementation runs on the server

### What each covers today **[read]**

| | Python (`tools/ml/src`, `tools/engine_reference.py`) | Kotlin (`engine/`, `engine/ml/`, `data/remote/`) |
| --- | --- | --- |
| Ratings + learning model: predict and update | Yes, `engine.py` (the reference) | Yes, `MlEngine.kt` (line-by-line port) |
| Training from history, tuning, backtest, seed export | Yes (`tune.py`, `backtest.py`, `export.py`) | No |
| Team-name resolution | Yes (`resolve.py`, `normalize.py`) | Yes (`MlTeamResolver.kt`) |
| Old form engine (expected goals from form, flags, news nudges) | Only the maths as a printed reference (`engine_reference.py`); no full `analyse()` | Yes, complete |
| Blend of the two engines | No | Yes (`LearningPredictionEngine.kt`) |
| Count markets (corners, cards, saves …) | Only distribution helpers | Yes, simple versions in `MatchAnalyser.kt` (unvalidated) |
| Provider client (API-Football) | No (new: `tools/datacheck/check_coverage.py` has a minimal one) | Yes (`ApiFootballClient.kt`, tied to OkHttp, Room cache and coroutines) |
| Scoreline grid as an output | No (five sums) | Old engine: yes internally; learning model: no |
| Runs in GitHub Actions with no build step | Yes (standard library; numpy/scipy for tuning) | Needs a Kotlin build; the Android Gradle build cannot be used for it and the workspace check uses a compiler taken from a PyPI wheel (`tools/jvm-check/run.sh`) |

### The 12 golden predictions

`app/src/test/resources/GoldenVectors.json` was generated by the Python engine (`export.py`, `golden()`);
the Kotlin test `MlEngineGoldenTest` replays it. **[ran]** The Python engine reproduces all 12 predictions
and all 8 updates from that file with a largest difference of 0 (`model/check_reference.py`). HANDOFF.md
records the Kotlin side matching to below 1.1e-16; I did not run the Kotlin tests (QA owns
`tools/jvm-check/run.sh`). So the two are equivalent today for the learning model, and Python is the origin.

### Where the code has to run

Two different places, per the PRD architecture:

- **Model jobs** (weekly retrain, daily forecasts, scoring reports): "run from this repository on a schedule",
  i.e. GitHub Actions. Any language works there.
- **Price a builder / place a bet**: a server function on the managed backend. If that is Supabase, its
  functions run TypeScript on Deno **[unverified: backend agent to confirm]**; neither Python nor Kotlin runs
  inside one. So whatever is chosen, request-time pricing must be small enough to live in the backend's own
  language (or in SQL).

### Recommendation **[recommend]**: Python for the model, stored grids for pricing

- Model jobs in Python, built on `tools/ml/src/engine.py`. They write, per fixture, the expected goals and the
  grid to the database.
- The pricing function only sums cells of a stored grid and multiplies across fixtures: about 50 lines in
  the backend's language, tested against Python-generated golden cases to 1e-6. It contains no model.
- The app shows what the server stored. The on-device `MlEngine` and per-phone learning are retired (PRD
  decision "per-phone learning is retired"), which removes the second implementation instead of keeping two
  in step.
- Do not port the old form engine. Its blend weights were never fitted and no backtest of it exists in the
  repository. Its useful inputs (injuries, lineups, news) belong to the match analyst's shadow forecast.
  **This changes shown probabilities relative to v1.3 and needs the owner's or project manager's agreement.**

Why not Kotlin on a JVM:

- Training exists only in Python; a Kotlin server would still depend on Python for the weekly retrain, so two
  implementations would remain.
- The Kotlin engine cannot be built by the Android build for server use; it would need its own Gradle module
  or the PyPI-compiler workaround, in a workspace where Maven is blocked.
- Its one advantage, the existing provider client and the complete old engine, is tied to Android-side
  classes (Room cache, OkHttp, coroutines) and to a model I recommend dropping.

Effort and risk, honestly:

| | Python | Kotlin on a JVM |
| --- | --- | --- |
| New work | Grid output, margin fitting, forecast job, results/odds ingestion for retrain, scoring report, a server-side provider client | Same, plus a build for a JVM module, plus porting training or keeping Python for it |
| Risk of two diverging implementations | Low once the phone model is removed; until then the 12 golden predictions keep Kotlin honest | Stays for good (Python training vs Kotlin serving) |
| Main risk | Weekly retrain needs fresh results for all 22 competitions from the provider instead of the free datasets (team-name mapping between the two sources); the Championship and Africa Cup of Nations need history the current datasets may not have **[unverified]** | Build fragility |
| Remaining duplicate | The cell-summing pricing function in the backend's language (trivial, golden-tested) | Same |

---

## d. Count markets (goalkeeper saves, offsides; later corners and cards)

### Data needed

- Per finished fixture and per team: the count itself. From API-Football that is `fixtures/statistics?fixture=`
  with types "Goalkeeper Saves", "Offsides", "Corner Kicks", "Yellow Cards", "Red Cards" (and "Shots on Goal",
  useful for saves). The v1.3 client already reads all of these except "Offsides" (`ApiFootballClient.kt`,
  around line 380). Whether each competition returns them is exactly what `tools/datacheck/check_coverage.py`
  reports; nothing is assumed here.
- History: at least the current season per competition to start (about 10 matches per team before offering a
  market), ideally two seasons to fit the spread. One request per fixture. A full season of one 18–20 team
  league is 306–380 fixtures, so one season for all 22 competitions is in the order of 6,000 requests: about
  one day of the Pro quota, or spread over a week **[estimate, arithmetic only]**.
- Settlement uses the same statistic, so the settled value and the modelled value come from one source.
- Bookmaker lines for these markets, if the provider lists any, would give something to compare against;
  the check lists matching pre-match bet types from `odds/bets`.

### A simple model **[recommend]**

For a count `c` (say offsides by the home team):

1. League mean per team per match, home and away separately.
2. Each team has a "for" factor (how many it produces relative to the league) and an "against" factor (how
   many its opponents produce against it), each shrunk toward 1 with a prior worth about 6 matches, with
   time decay.
3. Expected count = league mean × own "for" × opponent "against".
4. Distribution: negative binomial with one dispersion value per competition and market, fitted from history
   (Poisson when the data shows no extra spread). `engine/Distributions.kt` already has `negBinPmf`, `pOver`,
   `pUnder`; v1.3 uses a fixed size of 8, which was never fitted.
5. Over/under lines are read from that distribution. Priced at fair odds less the 5% margin (PRD).
6. Offer the market only where the check shows the statistic present in (nearly) every recent match, and
   only for teams with enough matches.

Goalkeeper saves specifically: saves ≈ opponent's shots on target − goals conceded. v1.3 does this with
means (`MatchAnalyser.addSaves()`: expected shots on target minus expected goals, averaged with season saves,
Poisson). Better to model saves directly as its own count with the factors above, and use shots on target
only as an extra predictor if history shows it helps.

Same-match combinations with goal legs: saves and corners depend on the score, and a count leg is not a
function of the grid. Until a joint model is validated, **do not allow a count leg and a goal leg from the
same match in one builder** (or two count legs from one match); count legs combine freely across matches.
This is a product restriction to agree with UX, not something B3 can be met for otherwise.

### What cannot be validated without historical statistics

The repository contains no per-match statistics at all (the training data has scores and some odds only), so
today none of this can be tested:

- whether the expected counts are unbiased, per competition;
- the dispersion (whether Poisson is too narrow, which decides every over/under price);
- calibration of over/under probabilities, and whether a 5% margin covers the model's error;
- how correlated a count is with the score (needed before allowing same-match mixes);
- how often the provider's statistic is missing or later corrected (settlement risk);
- any comparison with bookmaker prices for saves or offsides.

Also unknown until the check runs: whether throw-in or free-kick statistics exist. An old provider news post
(api-football.com/news/53/match-facts) lists "Free Kicks" and "Throwins" among statistic types for an earlier
API version; v1.3 never saw them and I could not confirm them for v3 **[unverified]**.

---

## e. Storing and scoring forecasts

### What to store **[recommend]** (shapes to agree with the backend agent)

- `forecast`: one row per `(fixture, source, created_at)`, never updated or deleted.
  - `source`: `model` (ratings grid, no market), `market` (de-vigged bookmaker), `blend` (what users see and
    what bets are priced from), `shadow` (the match analyst's adjusted forecast).
  - `model_version`, `inputs_hash` (ratings state and odds snapshot used), `expected_home_goals`,
    `expected_away_goals`, `grid` (121 numbers, row = home goals) for sources that have one,
    and the single-market probabilities (1, X, 2, over/under per line, both teams score). `market` rows have
    no grid, only the markets the bookmaker priced.
  - A flag for the forecast "in force at kickoff": the latest row per source with `created_at` before kickoff
    by server time. Rows created after kickoff are rejected by the database, not just by the job.
- `odds_snapshot`: fixture, fetched_at, bookmaker, market, line, prices. The **closing** price is the last
  snapshot before kickoff. The provider's guide says pre-match odds refresh every 3 hours, so "closing" here can be
  up to 3 hours old; record `fetched_at` and report the age. Which bookmaker counts as "the market" must be
  fixed (one named bookmaker, or the average) and stored with the score.
- `result`: 90-minute score (the v1.3 client uses `score.fulltime`), status, fetched_at.
- Bets reference the `blend` forecast row they were priced from, so any price can be reproduced later.

### How to score

- Per fixture and source, on the forecast in force at kickoff:
  - log loss on 1X2 (three-way), on over/under 2.5 and on both teams score (two-way); Brier score alongside,
    since v1.3 Stats already shows it;
  - only fixtures where **all compared sources** have a forecast count in a comparison (same set of matches),
    otherwise the model looks better or worse just because of which matches lack odds.
- Calibration: group predicted probabilities into bands of 10 points; for each band report count, mean
  predicted, observed frequency. PRD target: within 3 points per band. Bands with few matches must show the
  count; with fewer than about 100 the 3-point test is noise.
- Weekly report per competition and overall, rolling 500 matches (PRD measure: blend log loss at or below the
  bookmaker's), written as markdown by a scheduled job like the data check.
- Blend weight: refit on settled results weekly (PRD), by minimising log loss of
  `w × market + (1 − w) × model` (or the log-linear form `engine.py` already uses) on past matches only, and
  store the weight with the model version. v1.3's fixed 0.5 / 0.7 go away.
- Existing reference numbers **[read, not re-run: needs the downloaded datasets]**: NOTES_ML reports, on
  13,448 club matches, log loss 0.9625 for the bookmaker, 0.9785 for the model, 0.9608 for the blend.
  `tools/ml/backtest_results.json` is in the repository; the data to reproduce it is not.

### The shadow forecast for the Claude match analyst

- The analyst never writes probabilities freely. It returns a bounded, structured adjustment to the base
  forecast, for example a change to each team's expected goals within ±15%, with reasons and sources. The job
  applies it to the base grid and stores the result as a `shadow` row, with the base row's id, before kickoff.
- Bounded and structured so that (1) the result is always a valid grid, so every market and builder could be
  priced from it later, and (2) a bad analysis cannot do unbounded damage.
- It is scored exactly like the others, on the same matches, against the base (`blend`) row it adjusted.
- Promotion rule to agree in advance: for example at least 300 scored fixtures with an analysis, lower log
  loss than the base on those same fixtures, and the difference holding in at least two separate months.
  Until then users see the base numbers and the analyst's text only (PRD: "changes shown probabilities only
  after it beats the base model").
- Fixtures without an analysis have no shadow row; they are excluded from the shadow comparison, not counted
  as "no change".
