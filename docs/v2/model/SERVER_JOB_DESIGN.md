# Server model job, pilot design

Model and Data agent, 16 Nov 2026. Companion to `PILOT_DATA_PLAN.md` (sources, credits, schedule arithmetic).
Sized for tens of users. Nothing here is implemented except the grid prototype `model/grid_markets.py`
(tested offline, `python3 -B model/test_grid_markets.py`, 36 checks pass).

## 1. Shape

Two Python jobs in one package under `tools/server/` (new), each a GitHub Actions workflow on `main` with `if: github.ref == 'refs/heads/main'`
(HANDOVER section 7). They write to Supabase through its REST API with the service key.

| Job | Schedule (UTC, cron is best effort) | Purpose |
| --- | --- | --- |
| `ingest` | Fixtures: daily 05:10. Odds: every 3 h at :10 but it **spends credits only when the plan in PILOT_DATA_PLAN 2.2 says a call is due**. Results: at :40 from 13:00 to 22:00 UTC (10 a day; the 8 full runs also write results). Scores for odds-only sports: Sat 23:30, Mon 08:00, Fri 06:00 | Fetch fixtures, odds, results; write `fixtures`, `teams`, `odds_snapshots`, `api_spend_log`, `job_runs` |
| `forecast` | Right after any `ingest` run that stored a new fixture or odds snapshot, plus daily 05:40; weekly Monday 04:00 scoring report | Write `forecasts` rows; weekly score report |

GitHub Actions gives no ordering guarantee, so `forecast` is a separate workflow triggered by `workflow_run` of `ingest` (on success) and by its own cron. Both are safe to run twice.

### 1.1 Ingest steps

1. Insert a `job_runs` row (`started_at`), get the run id. Read `competitions` where `is_active`.
2. Fixtures: for each active competition with an FD code, one FD call (`competitions/{code}/matches?dateFrom=today-3&dateTo=today+14`), paced 7 s apart. For the others, Odds API `/events` (free). Upsert teams and fixtures. Match key: `football_data_id` for FD fixtures, `odds_api_id` otherwise. An Odds-API event is attached to an FD fixture when kickoff is within 2 h and normalised team names match (reuse `tools/ml/src/normalize.py`, `resolve.py`; the v1.3 gateway used the same rule, `NOTES_DATA` "De-duplication"). Unmatched names are logged and the fixture is skipped, not guessed.
3. Odds: apply the credit governor (PILOT_DATA_PLAN 2.3) to choose sports; for each, one `h2h,totals` call; per event and bookmaker build the `prices` JSON of API_CONTRACT; insert a row when the hash changed, otherwise update `last_seen_at`. Log `api_spend_log` (provider `the_odds_api`, credits from `x-requests-last`, remaining from `x-requests-remaining`).
4. Results: for fixtures past kickoff and not finished, read FD (competitions covered) or Odds API scores (others, on their schedule). Write goals as 90-minute scores (FD `regularTime` when present). Postponed or cancelled status from FD is copied as is. Odds API does not report them: no score after 48 h means `job_settle` voids (PRD T5).
5. Closing odds: for fixtures with kickoff within the last 15 min and `is_closing` unset, mark the latest snapshot per bookmaker `is_closing`.
6. Finish `job_runs` (`ok`, `detail` with counts, calls, credits, errors).

### 1.2 Forecast steps

1. Load the model state (`model_params` row, current version; ratings state file `tools/server/state/model_weights.json`, committed to the repo and refreshed by the weekly retrain).
2. Select fixtures with kickoff in the next 14 days and no forecast row for the current `(model_version, odds_snapshot_id)` pair.
3. Map competition and teams to the seed's keys (`resolve.py`), compute lambdas with `Engine.lambdas` (ratings only), build the grid, optionally fit it to the market targets (section 4), quantise, derive markets, run `check()`. A fixture that fails any check, or whose `tail_mass` > 0.005, gets no forecast and is logged.
4. Insert rows: `model` (raw ratings grid), `market` (de-vigged probabilities, no grid), `blend` (what users see). The database refuses rows after kickoff (SCHEMA "Forecasts are write-once"); the job also checks.
5. Weekly: score settled fixtures (section 5), write the report as a markdown artifact and a `job_runs.detail` summary.

### 1.3 Idempotency

- Fixtures and teams: upserts on provider ids. Odds: hash-keyed insert. Forecasts: a unique index on `(fixture_id, kind, odds_snapshot_id, model_version)` (change request CR-3); a rerun inserts nothing new.
- Results: update only when status or goals changed. Ledger and settlement are the backend's functions, not this job.
- Overlap: each workflow uses `concurrency: group: <job>, cancel-in-progress: false`.

### 1.4 When something fails

| Failure | Behaviour |
| --- | --- |
| FD down, 429, 403 | That competition is skipped, others continue; fixtures already stored stay; for the FD-covered competitions fall back to Odds API `/events` for fixtures. Results are retried next hour. After 3 failed runs in a row `job_runs.ok = false` shows in the run summary; the workflow exits non-zero so GitHub emails the owner. |
| Odds API down or 5xx | No credits are spent on a failed call (assumed, [unverified]); keep the last snapshots; fixtures older than the freshness limit become non-bettable (section 4.3). |
| Credits exhausted (`401 OUT_OF_USAGE_CREDITS`, treated like v1.3, `OddsApiClient.kt:559-570`; or governor floor) | Only free calls run. Forecasts keep using stored odds; betting closes per the freshness rule; the app shows "bookmaker prices paused". |
| Supabase unreachable | Job fails loudly, nothing is partially applied: each competition's writes are one batch request. |
| Team name not resolved | Fixture skipped and listed in `job_runs.detail.unresolved`. |
| Provider returns a different match list than yesterday | Fixtures are never deleted by ingest; a fixture missing from a fresh list for 24 h is only flagged. |

### 1.5 Keeping the free Supabase project awake

`FREE_TIER.md` says projects pause after about a week of low activity. Every `ingest` run inserts a `job_runs` row (up to 8 a day) and every `forecast` run inserts forecast rows,
so the database is written many times a day with no user. Add a daily `select 1` through the REST API in the same run as a second signal. Also note a GitHub rule as I know it, [unverified]:
scheduled workflows in a repository with no activity for 60 days can be disabled; the owner opening the repo or pushing resets it. Whether the repository is private matters for minutes: scheduled runs of this size
(about 8 + 3 + 24 runs a day, 1 to 2 minutes each) are roughly 1,500 minutes a month, within the 2,000 free minutes of a private repository only if the hourly results run is skipped when no kickoff is within 4 h
(the plan does that: results run exits in seconds with no calls). [unverified: repository visibility and the current free minutes.]

## 2. Secrets (names only)

| Secret | Used by |
| --- | --- |
| `SUPABASE_URL` | both jobs |
| `SUPABASE_SERVICE_ROLE_KEY` | both jobs (service role; never in the app, never logged) |
| `ODDS_API_KEY` | ingest |
| `FOOTBALL_DATA_KEY` | ingest |
| `API_FOOTBALL_KEY` | pilot probe only (already named in HANDOVER) |
| `ANTHROPIC_API_KEY` | not used in this design (the match analyst is outside the pilot job) |

Logging rule: the HTTP helper takes the key as a header value only, never in a URL (the Odds API takes `apiKey` as a query parameter, so the helper redacts it from every log line and exception; the v1.3 client had the same issue).

## 3. The forecast

### 3.1 The stored scoreline grid (proposal, prototype-tested)

```json
{ "max_goals": 10, "unit": 1e-9, "n": [[<11 integers>], ... 11 rows ...], "tail_mass": 1.05e-6 }
```

- **Dimensions**: 11 x 11. `n[h][a]`: row `h` = home goals 0 to 10, column `a` = away goals 0 to 10.
- **No overflow cell.** Cell `n[10][a]` means exactly 10 home goals. The probability beyond 10 goals for either side is discarded and the 121 cells renormalised, exactly as `engine.py score_probs` already does. The discarded Poisson mass before renormalising is stored as `tail_mass`. Measured with the prototype: 1.1e-6 for expected goals 1.6 and 1.1, 1.6e-4 for 2.8 and 0.5, 2.7e-3 for 3.9 and 3.1. The job refuses a grid with `tail_mass` above 0.005.
  (API_CONTRACT says the last index means "that many or more". With a cell that mixes "10 or more" for both sides, the draw/win split of the cell (10+, 10+) is undefined; with no overflow cell every market is exact.)
- **Sum and precision**: each cell is an integer in units of 1e-9 and the 121 integers sum to **exactly 1,000,000,000**, made so by largest-remainder rounding (`quantise`). Integers, not decimals, so there is no floating-point sum to argue about: a consumer sums integers.
  Size about 1.2 KB of JSON per grid.
- **Per-market probabilities** (`market_probabilities`, same keys as API_CONTRACT `prices`, plus lines 0.5 to 4.5):
  `match_result {1,X,2}`, `double_chance {1X,12,X2}`, `total_goals {"0.5".."4.5": {over, under}}`, `btts {yes,no}`, each value = (sum of grid cells) / 1e9, written with 9 decimals.
  Consequences, all tested: 1+X+2 = 1; 1X = 1 + X exactly; over + under = 1 at every line; over falls as the line rises; btts yes + no = 1; a leg's probability alone and inside any same-match combination come from the same cells.
- **The rule**: no probability is stored or shown that is not a sum of cells of the grid on the same row. The `model` row has the raw ratings grid, the `blend` row the grid after market fitting. `market` rows have no grid (kind `market` is allowed to have none by the schema check) and are never shown as "the model".
- Display rounding is a UI matter: when three numbers must add to 100% (1 / X / 2) the app uses largest-remainder rounding of the stored values.
- Pricing a builder: sum the integer cells that satisfy all legs of a fixture, divide by 1e9, multiply across fixtures; zero means contradiction (B4). The prototype's `joint()` is that function; a TypeScript copy in the backend is tested against golden JSON the Python side emits.

### 3.2 Forecast row

| Field | Value |
| --- | --- |
| `kind` | `model`, `market`, `blend` (`shadow` unchanged, unused in the pilot) |
| `scoreline_table` | the JSON above (not for `market`) |
| `market_probabilities` | as above |
| new columns | `lambda_home`, `lambda_away`, `rho`, `blend_weight`, `basis` (`blend`, `model_only`, `market_only`), `odds_snapshot_id` (the snapshot used as input, nullable), `params_version` |
| `model_version` | the ratings state version (`bet-analyst-ml-1.0.0` today) |

### 3.3 Differences from SCHEMA.md and API_CONTRACT.md: change requests for the Backend agent

| # | Change | Why |
| --- | --- | --- |
| CR-1 | `scoreline_table` shape: replace `{max_goals, p:[[…]]}` with `{max_goals: 10, unit: 1e-9, n: integers, tail_mass}`; replace "last index meaning that many or more, cells summing to 1" with "exact goals 0 to 10, no overflow cell, integers sum to 1,000,000,000". Add a database check (trigger or function) that the jsonb is 11 x 11 non-negative integers summing to 10^9, so a bad grid cannot be stored. | Exactness of every market; no floating-point sum. |
| CR-2 | `market_probabilities`: require the keys `match_result`, `double_chance`, `btts` and `total_goals` lines `0.5`..`4.5`; document that for `model` and `blend` rows they are derived from the grid (check function recomputes and compares within 1e-9). | Consistency rule. |
| CR-3 | `forecasts`: add columns `lambda_home numeric`, `lambda_away numeric`, `rho numeric`, `blend_weight numeric`, `basis text check in ('blend','model_only','market_only')`, `odds_snapshot_id bigint references odds_snapshots`, `params_version text`; unique index `(fixture_id, kind, odds_snapshot_id, model_version, params_version)` with nulls treated as equal. | Reproducibility and idempotent reruns. `closing_odds_snapshot_id` stays for scoring. |
| CR-4 | New table `model_params (version text primary key, created_at, params jsonb, note text)`; `forecasts.params_version` references it. Readable by everyone, writable by the service role. `params` holds `blend_weight`, `rho`, `max_goals`, `margin`, `freshness_hours`. | The blend weight is a versioned stored parameter. |
| CR-5 | `competitions`: add `odds_api_sport_key text`, `football_data_code text`, `pilot_status text check in ('in','limited','out')`; keep `api_football_id` nullable (it is for most pilot rows). `teams`: add `football_data_id integer unique`, `odds_api_name text`. `fixtures`: add `football_data_id bigint unique`, unique index on `odds_api_id` where not null, `result_source text`, `score_basis text check in ('regular_time','unverified')`. | The pilot's fixture keys are FD ids and Odds API ids, not API-Football ids. |
| CR-6 | `api_spend_log`: provider check add `'football_data'`; add `credits integer` and `credits_remaining integer`. | Credit governor reads its own log; header values are recorded. |
| CR-7 | `odds_snapshots`: allow `bookmaker` values per bookmaker key as returned by the Odds API and a derived row `bookmaker = 'market'` (the one the blend and scoring use, section 4.2); add `age` is not stored but `current_forecasts`/the app read `fetched_at`. Add `is_closing` as in the schema. Add to the app contract: "stored odds older than `freshness_hours` make the fixture non-bettable". | "The market" must be one defined series; freshness rule. |
| CR-8 | API_CONTRACT job table: replace "`job_fetch_odds` every 3 hours, every 30 minutes inside 24 hours" with the plan in PILOT_DATA_PLAN 2.2 (3 calls per sport per match week, governed); replace "`job_fetch_results` every 10 minutes" with hourly runs that exit unless a kickoff is within 4 h; settlement cadence follows. 30-minute odds would need about 20 times the free credits. | Free-tier arithmetic. |
| CR-9 | `current_forecasts` view: unchanged, but document that the `blend` row is always present when a grid exists (`basis` says whether odds were used), so `bets` reference it. | Fixtures without odds. |

## 4. Blend

### 4.1 Rule: the market enters once

- The `model` grid comes from ratings only (`Engine.lambdas` and the Dixon-Coles grid): **no learning layer, no old form engine, no provider prediction, no odds as input.** `Engine.calibrate()` is not used, because its `m1x2` weights take the market's log probabilities, and v1.3 then blended again on top (MODEL_REVIEW a).
- Targets: de-vig the market (proportional, `engine.devig`) for 1X2 (three-way) and for over/under 2.5 (two-way) when each exists. `target = w * market + (1 - w) * model`, where `model` is the same margin read from the raw grid. Then fit the raw grid to these targets with `fit_to_targets` (iterative proportional fitting, prototype-tested to 1e-8). Everything else (double chance, BTTS, other lines, correct score, combinations) is read from the fitted grid. BTTS has no market input in the pilot, so it is whatever the fitted grid implies.
- Weight `w` is `model_params.blend_weight`, default **0.70** (v1.3's default `marketWeight`; the shipped learning weights lean almost entirely on the market, MODEL_REVIEW a; NOTES_ML log loss 0.9625 market, 0.9785 model, 0.9608 blend on 13,448 club matches). It is not refit in the pilot: stored odds are up to 33 h old and no closing prices exist, so a fit would learn from noise. Refit is a phase-3 item once 300 fixtures are scored (section 5). A change creates a new `params_version`; old rows keep theirs.
- Only 1X2 priced: fit to 1X2 only. Only totals priced: fit to totals only.

### 4.2 Which bookmaker is "the market"

Recommended default: for each fixture and each market, the de-vigged probabilities of **Pinnacle when the `eu` response contains it, else the median across the other eu bookmakers' de-vigged probabilities**; the `basis` is stored (`bookmaker = 'market'` row carries the source). v1.3 prefers Pinnacle first (`OddsApiClient.kt:528`). Whether Pinnacle is in `eu` is [unverified] (probe item 3). Payout odds for a bookmaker-priced leg (B5) are the prices of that same row, not the best price across books, so users cannot arbitrage books.

### 4.3 Fixtures with no odds, and stale odds

- No snapshot, or newest older than `freshness_hours` (default 36): the `blend` row is the `model` grid with `basis = 'model_only'`, `blend_weight = 0`. It is shown with the label "model only, no recent bookmaker price"; **single bets on that fixture are closed**, because pilot payouts are meant to be bookmaker odds for 1X2 and totals. DC and BTTS (grid price less margin) are offered only where a fresh 1X2 or totals snapshot exists.
- No ratings (Championship today): `basis = 'market_only'`: fit a grid by choosing lambdas and holding rho at the seed value so that its 1X2 and over 2.5 match the targets (a two-parameter search, about 0.5 day). Shown with "market-implied, no model". The 1X2 and totals then equal the market; DC and BTTS are implied by a Poisson shape, flagged as less reliable. If that search is not built in time, Championship stays shown without probabilities.
- Only the `model_only` case counts as "no odds"; the PRD's M2 gap column is blank for it.

### 4.4 Decisions the owner must settle (recommended defaults)

| # | Decision | Default |
| --- | --- | --- |
| D1 | Retire the old form engine and the on-device model; show only the server model (changes numbers vs v1.3) | Yes, retire |
| D2 | Which bookmaker is "the market" | Pinnacle if listed, else median of the others; stored with every forecast |
| D3 | Market weight in the blend | 0.70, fixed in the pilot |
| D4 | Odds freshness limit for betting | 36 hours; older odds close betting on that fixture |
| D5 | Fixtures with no bookmaker price | Shown model-only, single bets closed |
| D6 | Double chance and both teams to score in the pilot have no bookmaker price | Offer them at model price less 5% (B5) and label "model price" |
| D7 | v1.3 per-phone learning data | Discard; start from the shipped seed |
| D8 | Knockout matches whose results come from the Odds API (Europa and Conference League knockouts, Nations League finals) might settle on a score that includes extra time | Offer only league-phase and group matches in those competitions until probe item 4 shows 90-minute scores |
| D9 | Spend about 79 credits a month of reserve on manual runs and retries | Yes |

## 5. Scoring later, with pilot data only

- Stored before kickoff: the `blend`, `model` and `market` rows in force at kickoff (latest by `created_at` before `kickoff_at`), and the closing snapshot (last stored before kickoff; its age is up to about 33 h, so it is "last seen odds", not a true closing line; the report states the age distribution).
- Outcome: the 90-minute score from `fixtures`.
- Per fixture and source: log loss on 1X2 (three-way), on over/under 2.5 and BTTS (two-way) from `market_probabilities`; Brier alongside. Compare sources only on fixtures where all of them have a row (same matches). BTTS has no market row in the pilot, so BTTS compares model vs blend only.
- Calibration: ten-point bands, count, mean predicted, observed frequency, shown with the count; under 100 per band is marked noise.
- Reports: weekly by competition and overall, rolling 500 matches; written by the Monday job to the run summary and an artifact. With about 150 to 250 fixtures a month in the pilot, expect 2 to 3 months before any competition has 100 fixtures. State that in the report.
- Not possible with pilot data: scoring against true closing odds, lineups or injuries effects, count markets.

## 6. Reuse, new work, tasks

**Reused as it stands**: `tools/ml/src/engine.py` (`Engine`, `lambdas`, `devig`, `score_probs` maths), `normalize.py`, `resolve.py`, `aliases_curated.py`, the shipped seed `app/src/main/assets/ml/model_weights.json` (copied to `tools/server/state/`), `model/grid_markets.py` and its test, `tools/datacheck/check_coverage.py`'s HTTP helper style.
**Not reused**: `Engine.calibrate`, `_sgd_calib`, `update` (learning layer), the Kotlin engines, `selfcheck.py`/`quicktest.py` (broken paths).
**To write**: provider clients (FD, Odds API; stdlib `urllib`), the credit governor, the schedule planner, ingest and forecast jobs, the Supabase REST writer, the probe workflow, scoring report, retrain wrapper, Championship ratings (data permitting), market-only fit, golden JSON for the backend's TypeScript pricing copy.

| # | Task | Size |
| --- | --- | --- |
| 1 | `pilot-probe` workflow and script (PILOT_DATA_PLAN section 4), owner runs once | S (0.5 day) |
| 2 | Providers: FD client with 7 s pacing; Odds API client with credit headers, redaction, `/events`, `/odds`, `/scores` | M (1.5 days) |
| 3 | Name resolution of provider teams to seed keys; unresolved report | M (1 day) |
| 4 | Ingest job: fixtures, odds snapshots, results, closing marks, `job_runs`, `api_spend_log` | M (2 days) |
| 5 | Credit governor and schedule planner, with offline tests on a fake calendar | M (1 day) |
| 6 | Forecast job: lambdas, grid, fitting, quantise, checks, row writer; golden tests against `engine.py` | M (1.5 days) |
| 7 | Market-only fit and Championship handling | S-M (1 day) |
| 8 | Workflows (cron, concurrency, secrets, main only), failure behaviour, keep-alive | S (1 day) |
| 9 | Golden pricing cases for the backend (JSON) | S (0.5 day) |
| 10 | Weekly scoring report | M (1.5 days) |
| 11 | Ratings back-fill for the Championship (history from API-Football free 2022-24 or the dataset, if available) | M, unverified (1-2 days) |

About 12 to 14 days of agent work. Tasks 1 to 6 and 8 are the minimum for the phase 1 gate.

## QA round 3 changes (17 Nov)

- Settlement: `results` and `ingest` (so `all`) end with `settle_bets` then `close_due_tournaments` (service role, no arguments, idempotent). Each is tried even if the other fails; the outcome is a job_runs row `settle`; a failure makes the run fail visibly. Bets settle at most one results run after the match result is written.
- Crest URLs: stored only if https, host exactly `crests.football-data.org` or `upload.wikimedia.org`, no userinfo or port, at most 300 characters; rejections are logged (reason only). The Wikimedia host is from memory of football-data.org payloads, not verified: if the log shows other hosts, extend `jobs.CREST_HOSTS` and the app list together.
- Schedule (L-6): measured with `gh run list` on 17 Nov: 3 scheduled runs took 80 to 206 s from creation to finish (includes queueing and the test step), 14 manual runs 105 s on average. The repository is public (`gh api repos/...`: private=false), so standard-runner minutes are not billed and the 2,000-minute limit does not apply; the QA assumption of a private repository does not hold today. Still reduced: results poll from 24 to 10 runs a day (13:40 to 22:40 UTC), tests skipped on scheduled runs. 18 scheduled runs a day instead of 32. The credit plan is untouched (odds calls only happen in the 8 full runs). "Skip when nothing is due" is not possible before the runner starts; the results run already makes no provider call then.
- Repair: a fixture with bets is never re-pointed or detached; the plan prints MANUAL with the intended change.
