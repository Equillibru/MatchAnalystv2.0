# NOTES_ENGINE — engine package (com.rk.betanalyst.engine)

## Provided (as per CONTRACT.md)
- `DefaultPredictionEngine()` — `PredictionEngine` (optional ctor arg `DerbyDetector` for a custom derby list)
- `DefaultLearner()` — `Learner`
- `DefaultInstructionParser()` — `InstructionParser` (optional ctor arg `ZoneId`, default `ZoneId.systemDefault()`)

Pure Kotlin (stdlib + java.time/java.text + core). No Android imports. Tests: `app/src/test/java/com/rk/betanalyst/engine/`.
Maths reference: `python3 tools/engine_reference.py` prints every expected value used in the tests
(margin removal, score matrix, NB corners, expected goals, calibration, stake, builder tiers on the test fixtures).

## Files
| File | What |
|---|---|
| `OddsMath.kt` | margin removal (3-way, double chance to sum 2, 2-way), fair odds |
| `Distributions.kt` | Poisson, negative binomial, convolution, P(over/under) |
| `ScoreMatrix.kt` | Poisson score grid + Dixon-Coles (rho -0.1) + draw inflation |
| `GoalModel.kt` | expected goals from form (cap 4 goals, venue-neutralised), stats blend, shrinkage, home advantage |
| `MatchAnalyser.kt` | `analyse()` — all markets, blend, calibration, flags, reasons, risks, edge |
| `SuggestionBuilder.kt` | `suggest()` — single, same-game builder, LOW/MEDIUM/HIGH multis, notes (one EV/rationale note per builder) |
| `BuilderOptimiser.kt` | beam search for multis (max probability s.t. odds >= target), exhaustive same-game search |
| `Correlation.kt` | same-game leg tags, correlation table, pairwise joint probability with Frechet bounds |
| `NewsAdjuster.kt` | AI news nudges ("MARKET|pick"), triplet/two-way consistency, learned AI trust |
| `MatchContext.kt` | AI news merge into team news, provider prediction blend (10%), standings motivation flags |
| `DerbyDetector.kt` | known rivalries list + same-city word heuristic, internationals excluded |
| `Calibrator.kt`, `Staking.kt`, `EngineFlags.kt`, `Fmt.kt` | helpers |
| `DefaultLearner.kt`, `DefaultInstructionParser.kt`, `DefaultPredictionEngine.kt` | contract classes |

## Contract gaps / requests for other agents
1. **Settlement must add result flags (AI/work agent).** `SettledSelection` has no final score, so the learner
   cannot tell whether a straight-win pick lost to a draw. Please add exactly one of
   `EngineFlags.RESULT_HOME` / `RESULT_DRAW` / `RESULT_AWAY` ("RESULT_HOME"/"RESULT_DRAW"/"RESULT_AWAY") to
   `SettledSelection.flags` when the score is known, plus the fixture's `MatchAnalysis.flags`
   (DRAW_RISK, LOW_INFO, ...) so lessons can report per-flag hit rates. Without RESULT_* flags drawInflation stays put.
   *Seen in `work/SettlementWorker.kt` (current version):* suggestion legs are settled with `flags = emptyList()`;
   the finished `fx` has `homeGoals/awayGoals`, so adding e.g.
   `listOf(if (h > a) "RESULT_HOME" else if (h == a) "RESULT_DRAW" else "RESULT_AWAY")` there is enough.
   Manual-bet legs use `marketProbability = 1/odds` (margin included), which overstates the market's
   probability and biases the Brier comparison; better pass `null` (or the stored margin-free value).
2. **`Learner.update(params, settled)` expects only NEWLY settled items.** Calibration bins are cumulative;
   passing the same items twice double-counts them. Marketweight changes need >= 30 priced items in one call,
   draw inflation >= 10 straight-win picks with RESULT_* flags in one call.
3. **No risk field on `ScanRequest`.** "safe" / "high risk" stay in `instruction`; the engine reads them
   (`SuggestionBuilder.riskPreference`) and adds a note. It does not change the stake (user's staking rule wins).
4. **No venue information on `Fixture`.** Only `stage == "FINAL"` (case-insensitive) is treated as neutral
   (no home advantage). Everything else, including international home games, keeps `params.homeAdvantage`.
5. **Double chance prices.** Singles need a real bookmaker price above the floor. If `MarketOdds.doubleChance`
   is null (The Odds API h2h/totals do not include it), DC selections carry a margin-free probability derived
   from the 1X2 but `odds = null`, so the single falls back to 1 or 2. If the DATA agent can get DC prices from
   API-Football odds, please fill `doubleChance = Triple3(1X, 12, X2)` — this matters for the user's preferred bet.
6. **No team-goals / SOT / fouls / saves / player prices in `MarketOdds`**, so those markets are model-only and
   their reasons say so; their odds are fair odds (`Selection.odds = null`). Card totals use `cardsTotals` and are
   blended with `cornersMarketWeight` (no separate cards weight in `LearnedParams`).
7. **`TeamStats` units assumed per match**: `cornersFor/Against`, `yellowCards`, `fouls` (committed), `foulsWon`,
   `shotsOnTargetFor/Against`, `saves` (by this team's keeper). `PlayerStats` totals are season/window totals with
   `minutes`; players need >= 270 minutes, `expectedStarter != false`, and are skipped when their name appears in
   `TeamNews.missingPlayers`. No player positions are available.
8. **`MarketOdds.totals` keys** are matched with a 1e-6 tolerance (2.5, 3.5 ...). Odds <= 1.0 are treated as missing.
9. `PredictionEngine.analyse(..., rules, ...)`: `rules` is not needed for analysis (rules are applied in `suggest`).
10. Learner's Brier comparison uses `SettledSelection.predicted` (our final blended probability) vs
    `marketProbability`; the raw model probability is not stored in the contract.

## Round 2 (news insight, provider prediction, standings, builder optimiser)
### Methods
- **News nudges** (`NewsAdjuster`): delta = raw × insight.confidence × AI trust, clamped ±0.05 per key.
  1/X/2: nudges on 1/X/2 act on that outcome, double-chance nudges on the complementary outcome
  (`DOUBLE_CHANCE|X2 +d` == `1 -d`); each outcome change rescales the other two proportionally, then the change
  vector is scaled so no outcome moves > 0.05; DC is shifted by the change of its two outcomes, so 1X == 1 + X stays
  exact. Two-way markets: net = d(pick) − d(complement), pick +net, complement −net. Adjusted selections get a reason
  line `News: <reason> (AI_ADJ ±x pts on <pick>)` and the match gets flag `AI_ADJ`. News lines count as concrete
  evidence for `edge` (they carry source URLs). Insight missing players / coachChangedAt are merged into team news, so
  MISSING_KEY_PLAYERS and the 14-day COACH_CHANGE exclusion apply.
- **AI trust**: `NewsAdjuster.trustScale(params)` = actual/predicted over calibration key `AI_ADJ:ALL`, clamped 0..1,
  once >= 30 samples (1.0 before). Every nudge is multiplied by it.
- **Provider prediction**: p = 0.9 × (market/model blend) + 0.1 × provider 1X2 (normalised; incomplete → ignored).
  **The 10% weight is a constant (`MatchContext.PROVIDER_WEIGHT`) — learning it needs a new LearnedParams field.**
- **Standings / motivation** (no numeric change): DEAD_RUBBER when the standings note or AI motivation says
  "dead rubber / nothing at stake / nothing to play for / already decided / meaningless"; otherwise MOTIVATION_HOME/AWAY
  when the team is top 3 or bottom 3 of a table of >= 6, or the text names the team with a need word. Shown as
  reason (`MOTIVATION_HOME: ...`) on that side's picks and as risk (`DEAD_RUBBER: ...`) on all picks.
- **Multi optimiser**: per tier maximise Σ ln(p·w) s.t. Π odds >= target (BuilderPreferences low/medium/high, default
  2/5/20), 2..maxLegs legs, priced legs only, one per match (or several from different groups when
  onePerMatchInMulti=false — then treated as independent), corners/player props only if allowCornersAndProps.
  Candidates: top 6 priced legs per match by efficiency ln(odds)/−ln(p). Beam search width 200 (exact vs brute force in
  975/975 random python cases up to 8 matches × 6 options). Weights (ranking only): edge ×1.03, LOW_INFO match ×0.97,
  straight win in DRAW_RISK match ×0.97, DEAD_RUBBER match ×0.98. Reported probability = plain product.
- **Same-game builder**: top 3 fixtures by information; legs p 0.45–0.95 (fair-price legs allowed), one leg per
  group (result, totals, BTTS, team goals home/away, SOT, saves, fouls, cards), top 3 per group, best 8 groups,
  exhaustive 3–5 legs, hard contradictions rejected; joint = `Correlation.jointForLegs` (pairwise factor model with
  Frechet clamps, table in Correlation.kt KDoc); target fair odds 1/joint in 2.0–4.0, else closest.
- **Builder notes**: one per builder: `<title> — EV ±x% at fair probability; rationale: ...; weakest leg ...`
  (EV = our probability × combined odds − 1).
- **Learner**: selections with flag AI_ADJ go to calibration keys `AI_ADJ:<MARKET>` and `AI_ADJ:ALL` (not the plain
  market key). Lessons: `AI adjustments: W of N AI-adjusted picks hit vs X% predicted.`, and after >= 30 samples a
  trust lesson. All lessons start with one of the UI prefixes (AI adjustments:, Calibration:, Markets:, Draws:,
  Flags:, Model weights:). Risk/reason sentences carry flag codes (DRAW_RISK:, LOW_INFO:, AI_ADJ:, MOTIVATION_HOME:, ...).

### Contract needs (round 2)
1. **Settlement must copy `EngineFlags.selectionFlags(selection)` into `SettledSelection.flags`** (work agent).
   It returns `["AI_ADJ"]` when the selection carries a `News: ` reason. Without it AI calibration/trust never learns.
2. **`Builder` has no EV / rationale fields** → written to `SuggestionSet.notes` (UI agent's requested format).
   Proposed: `Builder.expectedValue: Double?`, `Builder.rationale: String = ""`.
3. **`LearnedParams` has no provider weight / AI trust** → provider weight fixed at 0.10; AI trust derived from the
   calibration map. Proposed: `providerWeight: Double = 0.10`.
4. **`Selection` has no flags** → flag codes are prefixed in risk/reason text; per-selection AI_ADJ via `selectionFlags`.
5. **`BuilderPreferences` has no same-game target range / min legs** → fixed fair odds 2.0–4.0, 3–5 legs.
6. **"Staking:" / "Builders:" lessons** need builder/stake outcomes, which `SettledSelection` does not carry; none are
   produced yet.
7. Adjustment keys must use the engine's exact pick strings (`"TEAM_GOALS|Cedar Over 0.5 goals"`); matched
   case-insensitively.

## Method summary (also in KDoc)
- **Market**: 1/odds normalised; DC normalised to sum 2; two-way normalised.
- **Goals**: last `formWindow` non-friendly matches (goals capped at 4 as a light opponent adjustment, venue
  neutralised by ±ha/2), blended with season goals per match (weight 0.5·min(n,10)), shrunk to 1.35 with a
  3-match prior. λH = attH·defA/1.35 + ha/2, λA = attA·defH/1.35 − ha/2; ×0.94 for a team with ≥3 absentees.
- **Score matrix** 0..10 goals, Dixon-Coles τ with ρ = −0.1, normalised, diagonal × drawInflation, renormalised.
- **Blend**: `final = w·market + (1−w)·model` when priced, else model only (reason says "Model only").
  Then calibration: bin with ≥20 samples moves p toward p·actual/predicted, weight n/(n+20), capped ±10 points.
- **Corners**: per team NB(k=8), mean = shrink((own for + opp against)/2 → 5, n/(n+6)); total = convolution.
  **Cards**: NB(k=8) on yellow cards/match shrunk to 2. **Fouls won**, **team SOT**, **GK saves**
  (opp SOT − opp λ, averaged with season saves when present), **player SOT / score-or-assist** (rate × 80 min): Poisson.
- **Flags**: COACH_CHANGE (≤14 days, excluded), DERBY (excluded), LOW_INFO (<4 form matches either side or no
  1X2 odds), WEAK_FAVOURITE (best win p < 45%), DRAW_RISK (draw p > 28%), MISSING_KEY_PLAYERS (≥3), NEUTRAL_VENUE.
- **Edge**: final − market ≥ 3 points AND at least one concrete data sentence (form streaks, clean sheets,
  absences, SOT gap ≥ 2, model goal gap ≥ 0.8, head-to-head record).
- **Single**: 1/2/1X/X2 with a real price > minSingleOdds (≤ max if set), ranked by p in 2-point buckets →
  double chance first → ln(odds)/−ln(p). Alternatives: next two, other fixtures first.
- **Same-game builder / multis**: replaced in round 2 — see "Round 2" above.
- **Stake**: 0 at balance 0 (+ note to set a start balance); balance × minStakeFraction while ≤ threshold;
  above: stakeFractionAbove, or minStakeFraction with a note asking the user to set it.

## Build status
Not compiled here (no Kotlin compiler in the workspace). Code sticks to stdlib/java.time/java.text and the
core types; parser regexes were checked with jshell (same java.util.regex engine). Expected test values were
produced by `tools/engine_reference.py`.
