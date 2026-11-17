# Team identity bug (17 Nov): root cause, reach, fix, how to audit and repair

Model and Data agent. Branch `v2/p1-model-teamfix`. Nothing was run live; the database was not read.

## Root cause

`Teams.find` in `model/server/jobs.py` (my code) looked a team up by name across **all** team rows, whatever their kind, with a fuzzy fallback (`token_similarity >= 0.85`) from `tools/ml/src/normalize.py`.
That similarity treats a token that is a prefix of another as equal: `token_similarity('romania', 'roma') = 1.0` (checked). So:

1. The Serie A ingest created the club `AS Roma` (football-data id 100).
2. The Nations League is an Odds-API-only competition, so `event_fixture` created its teams from the event names with `get_or_create('Romania', odds_name='Romania', national=True)`.
3. `find` fuzzy-matched `Romania` to the club `AS Roma` (same similarity 1.0), returned it, and `get_or_create` wrote `odds_api_name = 'Romania'` on the club row. The fixture then pointed at `AS Roma`.
4. Any later event named `Romania` matched that row by its `odds_api_name`, so the error was permanent.

Reproduced offline: `model/server/test_identity.py` (commit before the fix fails four checks: fixture was `Bosnia & Herzegovina v AS Roma`, the club row had `odds_api_name 'Romania'`).

Forecast: the displayed name was wrong, the rating was **not** the club's. `run_forecast` passed the name `AS Roma` with the Nations League code `INT_NL`; `resolve()` looks only in the national pool there and its own fuzzy match returned `INT|romania` (checked: `resolve(..., 'AS Roma', 'INT_NL') -> INT|romania`). So the numbers were Romania's, right by accident, with the wrong label. For Serie A fixtures of AS Roma the club rating is used and is correct. The market blend was unaffected (odds attach by event id).

## Which fixtures can be affected

- Any fixture of an **Odds-API-only competition** whose home or away name looked like an existing team of another kind or with a prefix-similar name: Nations League, World Cup qualifiers (national teams against clubs created earlier by football-data.org or by league events) and, rarely, club-vs-club in Belgium, Turkey, Greece, Denmark, Sweden, Norway, Europa and Conference League.
- Also any fixture of a team whose row received a foreign `odds_api_name` (the club row keeps serving both). The audit finds all of them from the data; I cannot list them without reading the database.
- Fixtures of competitions with a football-data code are protected, because their teams come from football-data ids and Odds API events only attach by kickoff and name, never create teams. They can only be affected through a wrong `odds_api_name` stamped on a team row.

## Fix (commit after the test)

- `football_data_id` is the key. A name match is a fallback only: same kind (national or club), never onto a row with another `football_data_id`, never onto a row with another `odds_api_name`, never by prefix similarity (`identity.same_name`).
- A row's `is_national` and `football_data_id` are never changed. An `odds_api_name` is written only if the row has none and no other row holds it.
- A look-alike of the other kind is logged and not used (`Teams.unsafe`).
- `event_fixture`: attaching an event to a football-data fixture requires both names to match safely; creating a fixture requires both resulting teams to be of the competition's kind (`events_unsafe_teams` otherwise).
- `run_forecast` writes no forecast when a team's kind differs from the competition's (`forecast_unsafe_teams`).

## Audit and repair

- `run.py audit` (workflow mode `audit`, main only): **read-only** (the test asserts only select calls). Logs one line per fixture of the last 120 days: id, status, kickoff, competition and kind, home and away team with row id, football-data id, odds name, national/club, the fixture's football-data and Odds API ids, and flags. Findings: `KIND_MISMATCH`, `ODDS_NAME_UNRELATED`, `ODDS_NAME_SHARED`, `POSSIBLE_DUPLICATE` (two teams of the same kind with near-identical names), `SAME_TEAM`, `MISSING_TEAM`. A national team and a club with similar names (Roma, Romania) are a NOTE, not a finding. Exit code 1 when there is any finding.
- `run.py repair --confirm=repair [--refetch-odds]` (workflow mode `repair`, main only, needs the word `repair` as input): (1) re-points fixtures whose team has the wrong kind to the right team, named from the free Odds API events list (needs `ODDS_API_KEY`, 0 credits) or the stored `odds_api_name`; (2) clears an `odds_api_name` that does not belong to its team or is shared; (3) detaches an Odds API event from a football-data fixture whose names disagree; (4) deletes the affected fixtures' snapshots and forecasts and regenerates forecasts. A fixture with a bet leg is reported and its forecasts and snapshots are left alone. Forecasts are regenerated model-only (no bookmaker price) unless `--refetch-odds`, which spends one Odds API call (2 credits) per affected sport. The record (re-pointed, cleared, detached, skipped, counts) is saved in `job_runs.detail` with job `repair`. A second run changes nothing (tested).
- Not verified: the real backend allows `DELETE` on `forecasts` and `odds_snapshots` for the service role (the trigger only guards insert and update; bet legs reference both with `on delete set null`); the job refuses to delete when a bet leg exists.
- Order for the owner: run `audit`, read the findings, then `repair` (with the confirm word), then `audit` again; it should show no findings.
