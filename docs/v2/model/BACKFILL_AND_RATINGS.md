# Backfill, the tail-mass skip, and ratings coverage

Model and Data agent, 17 Nov 2026. Branch `v2/p1-model-backfill`. Nothing here was run against a provider or the database.

## 1. Backfill and results polling

- `python3 -I model/server/run.py backfill --from=2026-10-06 [--to=DATE]`, or the workflow `Model job`, mode `backfill` (main only; secrets: Supabase and `FOOTBALL_DATA_KEY`, no Odds API key, no odds credits).
- One football-data.org call per competition for the whole range, 9 calls (PL, FL1, BL1, SA, PD, PPL, DED, CL, ELC), 7 s apart (about 1 minute). If the provider answers HTTP 400 for a long range (I could not confirm football-data.org's maximum date range), the job retries that competition in 10-day windows: at most 5 calls each, about 6 minutes in all.
- A finished match is stored as `finished` only when its score can be classified as the 90-minute score: `regularTime` when present (extra time, penalties), or `fullTime` when the match duration is `REGULAR`. A finished match with extra time or penalties and no `regularTime`, an `AWARDED` match, or one without a duration is **not written at all** (no fixture row, or an existing row left as it was) and counted as `scores_unclassified` in the `job_runs` detail and the log. Stored rows carry `result_source = 'football_data'`, `score_basis = 'regular_time'`.
- New fixtures and teams are created for matches the database never saw; teams are matched on the football-data id first, so no duplicates. A fixture that did not exist before cannot carry a bet, so no `settle_fixture` call is made for it; for an existing fixture that newly finishes, `settle_fixture` is called as before.
- Ongoing: the hourly workflow run (minute 40, step `results`) calls football-data.org only for competitions with an unfinished match past kickoff, and makes no call when none exists. It also attaches closing odds (below). About 24 short runs a day on top of the 8 full ones.
- **Odds-API-only competitions cannot be backfilled** (Belgium, Turkey, Greece, Denmark, Sweden, Norway, Europa and Conference League, Nations League, World Cup qualifiers): The Odds API scores reach back 3 days only, and API-Football's free plan refuses the current season. Their finished matches accumulate from now on, so "My model" learns nothing from them for the first weeks.
- Closing odds (task 2): for every fixture that kicked off in the window (last 3 days in normal runs, the whole range in backfill) the newest `market` snapshot is marked `is_closing` and copied onto the model and blend forecast rows in force. Backfilled matches have **no** market row, because odds were never stored for them; the phone must show "no bookmaker price" for those. Only fixtures the live run already stored (268 on 17 Nov) can have one.

## 2. Fixture 39 skipped for tail mass 0.0059

I cannot read the database. The number identifies it: of all team pairs in the seed, tail mass 0.0059 matches **Bayern Munich v FC Koln** (expected goals 4.42 and 0.87) exactly. The only pairs above the limit are Bayern against Schalke, Koln, Hoffenheim, Paderborn, Heidenheim and PSV against Den Haag, Heracles, Cambuur (0.0054 to 0.0112), eight pairs in about 3,100.

Cause: the grid stops at 10 goals per side, and a home expected-goals value of 4.4 or more leaves more than 0.5% of a Poisson distribution above 10. The backend refuses such a grid (`private.grid_valid`, tail at most 0.005) and the job skipped the fixture, so it has no forecast and cannot be bet on.

Measured on those pairs (grid of 11 against an untruncated grid of 41): the truncation changes the 1X2 probabilities by at most 0.07 points and the over 2.5 and BTTS probabilities by 0.1 points; the largest effect is 0.4 points on over 4.5 goals. At tail 0.0112 the largest effect of any market is 0.38 points.

Options:

| Option | Effect on the favourite's win probability | Who changes |
| --- | --- | --- |
| Raise the database limit from 0.005 to 0.02 | 0.07 points (truncation only) | Backend: one number in `grid_valid` and its comment; then a `model_params` version with `max_tail` 0.02 |
| Cap expected goals so the tail fits (implemented as the interim) | 1.8 points lower for Bayern v Schalke in the model-only row; the blend row is pulled to the market, so about 0.5 points when odds exist | Job only, done |
| Skip the fixture (before) | no forecast, no bets | |

**Recommendation: change the limit, not the fit.** Raise the limit to 0.02 (it covers expected goals up to about 5.2) and keep the job's cap as a safety net. The job now reads `max_tail` from `model_params` (default 0.005 to match the database today), caps the larger expected-goals value when the tail exceeds it, logs `lambda_capped`, and no longer skips these fixtures. Tests prove the cap and the removal of the cap with a higher `max_tail`. This is change request R2-7.

## 3. Ratings coverage of the 11 limited competitions

From the shipped seed (`model_weights.json`, trained through 2026-10-06), counting teams "active" as the engine does (played within 400 days of the pool's last match):

| Competition | Seed code | Active teams, last match in seed | Status for the app |
| --- | --- | --- | --- |
| Championship | none | no pool, no code | **No ratings** |
| Danish Superliga | `DEN` | 2 of 18, last match 2026-01-28 | **No usable ratings**: current teams fall back to priors |
| Eliteserien (Norway) | `NOR` | 2 of 24, last match 2026-03-17 | **No usable ratings**: as Denmark |
| Allsvenskan (Sweden) | `SWE` | 16 of 27, last match 2025-05-08 | **Stale**: 18 months old, shrunk toward average |
| Belgian Pro League | `B1` | 19 of 26, last 2026-09-03 | Ratings present |
| Turkish Super Lig | `T1` | 21 of 34, last 2026-08-31 | Ratings present |
| Greek Super League | `G1` | 16 of 23, last 2026-08-31 | Ratings present, weaker (history gap 2022-07 to 2024-11) |
| Europa League | `UEL` | cup: teams are looked up in their domestic pools | Partial: teams from rated leagues yes, teams from other leagues get a new-team prior |
| Conference League | `UECL` | as Europa League | Partial, more teams affected |
| Nations League | `INT_NL` | national pool: 221 active teams, last 2026-10-06 | Ratings present |
| World Cup qualifiers (Europe) | `INT_Q` | as above | Ratings present (no fixtures expected now) |

Suggested "Limited data" flag for UX and Mobile: **Championship, Danish Superliga, Eliteserien, Allsvenskan** (no or stale ratings; the Championship's shared forecast is market-only), and a softer "some teams unrated" for the two UEFA club cups. The database has no column for this; change request R2-8 proposes `competitions.ratings_status text check in ('ok','weak','stale','none','partial')`, which the job would fill from this table. Until then the app can hard-code the four names above (or `competitions.name` values `Championship`, `Danish Superliga`, `Eliteserien`, `Allsvenskan`).
