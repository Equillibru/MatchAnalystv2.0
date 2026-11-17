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


## Audit fix (17 Nov, after the first live audit)

Live audit: 738 fixtures, 312 teams, 138 findings, 130 of them false. Cause: the check used `competitions.is_international`, which is true for the UEFA club cups, so every club in a Champions, Europa or Conference League fixture was reported as "club in an international competition".

Competition kind, derived from the seed (`seed.COMP_KIND`, no schema change): `league` (domestic leagues), `club_cup` (Champions, Europa, Conference League), `national` (Nations League, World Cup Qualifiers (Europe), Africa Cup of Nations and its qualifiers). Only `national` expects national-team rows. Club cups expect clubs.

Audit output: every fixture line (id, status, kickoff, competition and kind, both teams with team id, football_data_id, Odds API name and club/NATIONAL), then `FINDING` lines with the same detail. For a kind mismatch the verdict is WRONG_FLAG (the team appears only in competitions of the fixture's kind, so the flag is wrong) or WRONG_POINTER (it appears in both kinds, so the fixture points at the wrong team). MULTI_LEAGUE lists teams in more than one domestic league (a Lille/Lillestrom signature).

Repair rules (plan first, `--plan-only` prints and writes nothing): A. a team with a football_data_id and an unrelated Odds API name loses the name, and its odds-created fixtures in a different league (or in a national competition) move to the team the name belongs to (created if missing); odds-created cup fixtures are listed as UNRESOLVED, not changed, unless Odds API events are available. B. WRONG_FLAG sets `is_national`; WRONG_POINTER re-points using the event names. C. an Odds API name held by two teams stays on the one it matches. D. an attached Odds API event with other team names is detached. Forecasts and snapshots of every re-pointed or detached fixture are deleted and regenerated unless the fixture has bet legs.

Change request for Backend (optional): a `competitions.kind` column (`league`, `club_cup`, `national`) to replace reading `is_international`; see CHANGE_REQUESTS_R2.md R2-9.

## Lille fix (17 Nov, after the live repair)

Rule E of the repair: a fixture without football_data_id in a domestic league, with a team that has football-data fixtures only in other leagues (the MULTI_LEAGUE signature), takes its true team from the Odds API event stored on the fixture (home or away name of that event), found in the free /events list. The team is looked up by name and Odds API name among clubs and created only if missing, so a row made by an earlier repair (Lillestrom, odds_api_name 'Lillestrom') is reused and no orphan is left. Without the event in the list the plan prints UNRESOLVED and the manual action (run `repair --plan-only` with ODDS_API_KEY while the match is upcoming, or set the team id on the fixture by hand). Deleting derived rows always removes forecasts first, then snapshots.
