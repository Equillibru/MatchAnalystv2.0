# How the on-device learning model lives next to the shared server forecast

Model and Data agent, 16 Nov 2026. Owner decision of 22:26: the v1.3 on-device learning model stays as a headline feature.
Short options paper, plain language. Efforts are agent-days, rough, not tested. Nothing here is built.

## What is fixed whichever option is chosen

- **Bets are priced from the server's forecast, never from a phone.** Same probabilities for every user (PRD M5), one grid per fixture so single legs and
  combinations agree (B3). A phone's own number can never set a payout.
- The server still needs its own ratings grid and the market blend (SERVER_JOB_DESIGN). Keeping the learning model does not remove that work.
- "Learning model" here means `engine/ml/` (ratings plus the calibration layer, 1,463 lines of plain Kotlin, 12 golden predictions that match Python).
  The older form engine (`engine/`, MatchAnalyser, news nudges) needs form, statistics and news from the provider keys, which leave the app, and the pilot has none of that data.
  **It cannot run on the phone in v2 under any option.** So the phone's number will not be identical to v1.3's, which blended both engines (`LearningPredictionEngine.blend`). Owner to know.
- What the phone model needs from the app (`MIGRATION_INVENTORY.md`): the seed `assets/ml/model_weights.json` and `team_aliases.json` (65 KB + 91 KB, listed as "retired from the APK"),
  `ml_state.json` and `MlFileStateStore` (listed "retired"), the `engine.ml` package (listed "Server"), plus a **server feed it did not have**: finished results since the seed's date
  (2026-10-06) to catch up, new results as they settle, and the bookmaker 1X2 and over/under 2.5 prices from the stored snapshot. In v1.3 the learner was fed by `SettlementWorker.teachModel`, which the inventory retires.
- Limits: the phone only learns from the competitions the pilot ingests (8 in, 11 with limits); Romania and the Africa Cup stay at seed values. Team names from the server (football-data.org and Odds API spellings) go through the existing resolver; unresolved names get no personal number.

## Option A: side by side, labelled; server prices

**User sees:** each match shows "Shared forecast" (server, used for every bet, with the odds and margin) and "My model" (the phone's learning model, labelled "learns on this phone, not used for pricing"),
with the gap between them. The "My model" screen keeps the v1.3 lessons and "learned from N matches". Builder and combinations use the shared grid only.
**Needs:** keep `engine/ml/` and the seed assets; replace the old settlement-based teaching with a feed of server results; a small read-only "model view" class in place of `LearningPredictionEngine`; drop the old-engine blend (see above); UX for two numbers.
**Fairness:** unaffected; the personal number is derived from public data and never reaches a price. A user can still bet against the shared price when "My model" disagrees; that is the product.
**Cost:** nothing on the server or in credits. Small APK addition (160 KB).
**Risk:** two different percentages confuse people ("which is right?"); personal ratings drift because each phone learns from a different start date and misses matches while off; a reinstall loses learning (a state file is the only copy); the personal five numbers (1X2, over 2.5, BTTS) do not belong to one grid, as in v1.3, so they must never feed a builder.
**Effort:** mobile 4 to 6 days, UX 1 to 2, Model 1 (seed refresh, alias check against server names), QA 1. About 7 to 10.

## Option B: personal view that only adjusts the shared forecast

**User sees:** one match screen with the shared forecast and a second line "My view", the shared numbers re-weighted by what this phone has learned about how reliable the model and the market are for this user's competitions. Same labels as A, but it is visibly a small adjustment of the shared number rather than a rival model.
**Needs:** the phone keeps only the calibration layer of `MlEngine` (`calibrate`, the learning update), taking as input the server's `model` row margins and `market` row, both already planned in `forecasts`. The phone does not keep team ratings, aliases or the seed ratings; only a small weights state, seeded from the server's current weights. A new entry point in Kotlin and in the golden tests (Python `Engine.calibrate` is the reference).
**Fairness:** as A. Smaller drift (no per-phone ratings); the personal part is bounded.
**Cost:** none on the server beyond exposing the calibration seed weights in `model_params`.
**Risk:** the calibration layer was trained with market prices as its main input (shipped weights: about 0 on the model, 1.2 on the market), so "My view" will mostly look like the market and may add little. Learning from public results alone makes every phone converge to nearly the same view, which weakens the "my phone learns" story. The refit needs the pilot's stale odds, a different input from what it was trained on.
**Effort:** mobile 5 to 7 days (new entry point, state, tests), Model 2, UX 1 to 2, QA 1. About 9 to 12.

## Option C: the learning moves to the server and is shared (phones do not learn)

**User sees:** one forecast for everyone with a "learned from N matches, updated <date>" line. No "My model".
**Needs:** the server runs the learning update on every finished result (the Python engine already has `update`), stores the weights as a versioned parameter, and fits the grid to the learned 1X2, over 2.5 and BTTS numbers (the grid fitting in `model/grid_markets.py` handles 1X2 and over 2.5; BTTS to be added). The server's market blend then is the learned layer itself, replacing the fixed 0.70 weight (decision D3).
**On the "phones send anonymised feedback" idea:** the only thing a phone knows that the server does not is what the user picked, which the server already stores as bets. Match results are public and the server fetches them. So phones add no learning signal; the shared learning can be done entirely on the server.
**Fairness:** best: everyone sees and is priced from one learned model.
**Cost:** none in credits. **Risk:** it is not "on-device learning", so it may not meet the owner's intent; online learning from stale pilot odds can mis-calibrate (needs a weekly check against the log-loss report); one bad update affects everyone (versioned weights allow a rollback).
**Effort:** Model 4 to 6 days, Backend 1, QA 1. About 6 to 8. Mobile saves work, because it deletes the engine as already planned.

## Comparison

| | A | B | C |
| --- | --- | --- | --- |
| Phone learns | Yes, fully | Yes, calibration only | No |
| What the user sees | Two forecasts, labelled | Forecast and a bounded "My view" | One forecast |
| Bets priced from | Server | Server | Server |
| Same numbers for all (M5) | Shared forecast yes; "My model" differs by design | same | Yes |
| Builder and combinations | Shared grid | Shared grid | Shared grid |
| Server work added | None | Small | Large |
| Effort (days) | 7 to 10 | 9 to 12 | 6 to 8 |
| Main risk | Confusing, drifting numbers | Adds little, converges to market | Not on-device |

## Recommendation

**Start with A, built so it can move to B.** It is the only option that delivers what the owner asked for (the phone's model keeps learning and is visible), costs nothing on the server, cannot touch a payout, and reuses tested code. Show "My model" with the explicit label and the gap to the shared forecast, keep it out of the builder, and put the label and the "not used for pricing" line through UX review.
In parallel, keep the server on the plan in SERVER_JOB_DESIGN (fixed blend, no learning layer), and do **not** build C now: it cannot beat the market with stale pilot odds, and the pilot's scoring report will show after 2 to 3 months whether any learning layer adds value over the fixed blend. Revisit B or C then, with that report.

Owner questions: (1) accept that the phone number will differ from v1.3's because the old form engine cannot run on the phone; (2) accept that "My model" is not available for Romania and the Africa Cup, and is weaker in the 11 limited competitions; (3) wording of the label.
