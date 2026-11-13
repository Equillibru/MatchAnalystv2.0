# NOTES_ML — learning ratings model (v1.3)

Package `com.rk.betanalyst.engine.ml` (pure Kotlin, no Android imports, own JSON parser).
Python reference pipeline: `tools/ml/` (see its README; `bash tools/ml/src/run_all.sh` rebuilds everything).

## What it is
1. **Ratings layer**: time-decayed attack/defence ratings per team (Dixon-Coles style Poisson, rho correction),
   league scoring level + home advantage, cross-league strength pools so cup opponents are comparable.
   Output: expected goals λ_home / λ_away → score matrix → 1X2, double chance, Over/Under 2.5, BTTS, most likely score.
2. **Learning layer**: small online-updated calibration per competition family (1X2, O/U, BTTS) that also blends
   de-vigged bookmaker prices when odds are given (`final`) — `modelOnly` is the same without market information.
3. **Online learning on the phone**: every finished match updates both teams' ratings, league level/home advantage
   and the calibration (`MlEngine.update` / `updateAll`, idempotent per match id). State is saved to
   `filesDir/ml_state.json` (`data.MlFileStateStore`). A new seed `version` replaces the saved state.
4. **Cold start**: unknown teams (promoted clubs, renamed teams) get the league-average prior → confidence LOW.

## Seed (assets/ml/)
- `model_weights.json` (65 KB), version `bet-analyst-ml-1.0.0`, trained through **2026-10-06**.
- `team_aliases.json` (91 KB): name variants (e.g. Türkiye/Turkey, Czechia/Czech Republic, Man United/Manchester United).
- PM added competition aliases for the app's names "Belgian Pro League", "Romanian SuperLiga", "Turkish Super Lig",
  "Greek Super League" (the Python export lacks them; golden tests use the embedded original seed, unaffected).

## Data (all free)
| Source | Licence | Rows | Range | Used for |
|---|---|---|---|---|
| xgabora/Club-Football-Match-Data-2000-2025 (football-data.co.uk results + Bet365/max odds + ClubElo) | MIT | 112k | 2000-07 → 2026-09 | 11 app leagues + 7 extra pools |
| martj42/international_results | CC0 | 32.8k | 1990 → 2026-10-06 | national teams (Nations League, qualifiers, friendlies) |
| openfootball/champions-league | CC0 | 2.4k | 2019 → 2026 | UCL/UEL/UECL (no odds) |
Gaps: no odds for cups, internationals or BTTS; Romania stops 2024-12 (no O/U odds); Greece missing 2022-07 → 2024-11.

## Backtest (walk-forward, held-out 2022/23 → 2026/27 start, ratings learning online)
| Segment | Metric | Base rates | Bookmaker (Bet365, de-vigged) | Model | Model + market |
|---|---|---|---|---|---|
| 11 app leagues, 1X2 (13,448) | log loss | 1.072 | **0.9625** | 0.9785 | 0.9608 |
| 11 app leagues, O/U 2.5 | log loss | 0.689 | **0.6705** | 0.6772 | — |
| Nations League 1X2 (669) | log loss / accuracy | 1.052 / 45% | no odds | **0.873 / 63%** | — |
| All internationals 1X2 | log loss / accuracy | 1.051 | no odds | **0.859 / 61%** | — |

**Verdict (honest):** the model does **not** beat the bookmaker on club leagues; the market+model blend is only
marginally better than the market alone (the blend leans almost entirely on the market). "Value" bets at Bet365
prices lose money (model only −10 to −15% ROI; blend ≈ −2%). Where it helps: **matches without good team data**
(internationals, cups, free-tier gaps) — it is well calibrated there (strong favourites 0.85 predicted → 0.85 observed)
and fixes the old engine's shrink-to-50/50 problem. Online calibration barely moves log loss once trained; it
recovers from a cold start in ~1,000 matches. Ratings updates do most of the learning.

## How the app uses it (engine/ml/LearningPredictionEngine.kt)
- Wraps `DefaultPredictionEngine`; for 1X2 / double chance / O-U 2.5 / BTTS selections:
  - priced match: `modelProbability = 0.5 × engine + 0.5 × learning.final`
  - unpriced:     `modelProbability = 0.3 × engine + 0.7 × learning.modelOnly`
  - `Selection.learnedProbability` = learning model value (kept separately so Stats can compare Brier scores).
  - `edge` is kept only if it still holds after blending (≥ 3 points over market).
- `MatchAnalysis.model` / `SuggestionSet.modelViews` → Match detail screen (xG, 1X2 model vs market, O/U, BTTS,
  confidence, reasons, most likely score).
- Settlement (`work/SettlementWorker.teachModel`) feeds every finished analysed match from the last 14 days to
  `MlEngine.updateAll` (keys `m:<fixtureId>`, gives up after 4 days — free result sources look back ~3 days).
- Weights 0.5/0.7 are fixed for v1.3. **Next step:** learn them from settled data (compare Brier of
  `predicted` vs `learnedProbability` in Stats; once ≥ 200 settled picks exist, shift weight toward the better one).

## Sanity check — this week's Nations League (model only, no odds)
| Fixture | 1 / X / 2 | Note |
|---|---|---|
| Slovakia v Faroe Islands | 66.6 / 23.3 / 10.1 | "1" at 1.36 → EV −9.5% |
| Armenia v Cyprus | 1X 71.9% | 1X at 1.36 → EV −2.3% |
| England v Croatia | 80 / 13 / 7 | |
| Turkey v Belgium | 20 / 21 / 59 | |
| Albania v Finland | 40 / 34 / 26 | |

## Verification status
- Kotlin port: NOT compiled here. `MlEngineGoldenTest` replays Python reference predictions/updates to 1e-6;
  `LearningPredictionEngineTest` checks the adapter. Run `./gradlew test` — this is the real check.
- Refresh the seed: rerun `tools/ml/src/run_all.sh` (needs internet to raw.githubusercontent.com), copy
  `export/model_weights.json` + `team_aliases.json` into `app/src/main/assets/ml/`, bump the seed version.
