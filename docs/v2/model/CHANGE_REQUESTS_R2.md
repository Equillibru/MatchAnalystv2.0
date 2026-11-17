# Model job, round 2: the 'market' odds row, and change requests for Backend

Model and Data agent, 17 Nov 2026. Read against `backend/supabase/migrations/0001_init.sql` on main (Backend round 3) and `docs/v2/backend/HANDOFF.md`.
Backend files were not edited.

## 1. How the "market" is stored: no schema change is needed

Backend's implementation already has the two places this needs; they only had to be given exact meanings.

| What | Where | Content | Read by |
| --- | --- | --- | --- |
| **Payout odds** of the chosen bookmaker | `odds_snapshots` row with `bookmaker = 'market'`, `source = 'derived'`, `basis` in (`pinnacle`, `median`); column `prices` in the same JSON shape as a provider row | Decimal odds: `match_result {1,X,2}`, `total_goals {"2.5": {over, under}}`. No `double_chance` and no `btts` (no bookmaker price in the pilot) | `place_bet` (`prices #>> path`, line 1491 onward), `odds_are_fresh` (uses `last_seen_at`) |
| **De-vigged probabilities** (blend input and scoring) | `forecasts` row `kind = 'market'`, no grid; `market_probabilities` has `match_result` and/or `total_goals` | Probabilities summing to 1 per market | the forecast job, the scoring report |
| Link between them | `forecasts.odds_snapshot_id` = the `market` snapshot row it was computed from | | audit |

Definition used by the job (this is the "which bookmaker is the market" default, D2):

1. **Pinnacle present** (key `pinnacle` in the Odds API `eu` response) with a complete 1X2: `basis = 'pinnacle'`. Payout odds = Pinnacle's own prices for 1X2 and for every totals line Pinnacle offers (both sides). Probabilities = proportional de-vig of those same prices.
2. **Otherwise** `basis = 'median'`. Payout odds per outcome = the **lower median** of that outcome's price across the bookmakers that offer the market (for an even count, the lower of the two middle prices). That is always a price some bookmaker really offered, and never above what the middle bookmakers pay. A totals line needs at least 3 bookmakers offering both sides, a 1X2 needs at least 3 complete bookmakers, else that market is left out of `prices`. Probabilities = per outcome the median of each bookmaker's de-vigged probability, renormalised to sum 1.
3. A fixture with neither a usable 1X2 nor a usable totals line gets no `market` row; `odds_are_fresh` is then false and single bets are closed (D5).
4. Every odds fetch that sees the fixture moves `last_seen_at` on the `market` row even when prices are unchanged, because freshness reads it. A changed price (different `prices_hash`) inserts a new row.

Payout odds in a `median` row do not have to imply the same probabilities as the stored de-vigged probabilities (different aggregation); the payout row is what users are paid, the probabilities are what the model blends with.

## 2. Change requests (none blocks the job; all are small)

| # | Request | Why | Blocking? |
| --- | --- | --- | --- |
| R2-1 | Replace the `odds_snapshots` table comment sentence "the de-vigged Pinnacle prices when the response has Pinnacle, else the median of the other bookmakers" with the definition in section 1: the `market` row carries **payout odds** (Pinnacle's own, or per-outcome lower median); the de-vigged probabilities live in the `kind = 'market'` forecast row. | The comment suggests the row holds de-vigged prices; `place_bet` pays the row's prices as bookmaker odds, so a de-vigged price there would overpay by the bookmaker's margin. | No (documentation), but it is the sentence a future reader will act on |
| R2-2 | Unique index `competitions (name)` and unique index `teams (odds_api_name) where odds_api_name is not null`; consider `teams (name, country)`. | The job looks rows up before inserting (one run at a time, GitHub `concurrency`), but nothing stops a second writer or a manual insert creating duplicates; Odds-API-only teams have no other unique key. | No |
| R2-3 | Seed `competitions` (22 rows with provider keys and `pilot_status`) and `model_params` version `v1` with a migration or an idempotent seed file. The job does this itself on first run (`model/server/seed.py`, idempotent: looks up by name and version); if Backend prefers a migration, delete the job's seed step. | HANDOVER says both are unseeded. | No |
| R2-4 | Confirm that the service role calling PostgREST `POST /rest/v1/rpc/settle_fixture` works (grant at migration line 1932 says yes). The job calls it for each fixture it has just set to `finished` with goals. Please state in the contract whether the job or a separate `job_settle` is the caller, so settlement is not run twice. It is idempotent per the function comment, so running twice is harmless. | Void-after-48 h and settlement | No |
| R2-5 | `forecasts` insert trigger requires `market_probabilities` for `model`/`blend` rows to contain **every** key of `private.grid_markets` including total lines `0.5`..`4.5` and values equal to `round(sum/1e9, 9)`. The job writes exactly these (tested offline against a Python re-implementation of the SQL). Please keep that function stable, or tell Model when it changes. | Rows are refused otherwise | No |
| R2-6 | The `forecasts_rerun_key` unique index is `(fixture_id, kind, odds_snapshot_id, model_version, params_version)` with nulls equal. A job rerun with the same inputs gets a conflict, which the job treats as "already stored" (HTTP 409/23505, or `Prefer: resolution=ignore-duplicates`). Confirm PostgREST on this project accepts `on_conflict` with that index (it needs the column list; the expression `nulls not distinct` is fine). The job uses ignore-duplicates through the column list. | Idempotency | Verify on first live run |

## 3. Not changed, noted

- `competitions.has_count_stats` stays false for every pilot row.
- `fixtures.score_basis`: the job writes `regular_time` for FD scores that carry `regularTime` or a plain `fullTime` on a non-knockout match; `unverified` for scores that come from the Odds API (extra time unknown, D8).

## 4. Added 17 Nov (backfill round)

| # | Request | Why | Blocking? |
| --- | --- | --- | --- |
| R2-7 | In `private.grid_valid` raise the tail-mass limit from 0.005 to 0.02 (update the error text and the `forecasts` comment). Then insert `model_params` version `v2` with the same keys plus `max_tail: 0.02`. | A heavy favourite (Bayern v Koln, expected goals 4.4) has tail 0.0059 and was skipped; the truncation error is below 0.4 points (BACKFILL_AND_RATINGS.md section 2). The job caps expected goals meanwhile, which costs up to 1.8 points. | No, the cap is in place |
| R2-8 | `competitions.ratings_status text check in ('ok','weak','stale','none','partial')`, filled by the job from the seed. | The app should flag "Limited data" from data, not a hard-coded list. | No |
| R2-9 | `competitions.kind text check in ('league','club_cup','national')`, filled from the seed. | `is_international` is true for UEFA club cups, so it cannot tell national-team competitions apart; the job derives the kind from the seed meanwhile. | No |
