# Request to Backend and Model: a round (matchday) per fixture (20 Nov 2026, from Mobile)

Owner: "each competition section must show ALL matches of the current round, not just those on the selected day."

## What the database holds today (checked 20 Nov on origin/main)

- `fixtures` has **no `round` or `matchday` column** (`backend/supabase/migrations/0001_init.sql`, table `fixtures`; nothing in 0002 to 0006 adds one).
- It has `fixtures.stage text`. The API-Football job (`model/server/apifootball.py`, normaliser line 250) stores `league.round` in it ("Regular Season - 12",
  "League Stage - 3", "Round of 16") when it creates a fixture (`apifjobs.create`) and, in `update_fixture`, only **while `stage` is still null**.
- The football-data job (`model/server/providers.py` line 42, `jobs.py` line 204 and 229) stores football-data's `stage` ("REGULAR_SEASON", "LEAGUE_STAGE",
  "LAST_16", ...) and **never `matchday`**. A fixture created by football-data keeps that text, and API-Football does not overwrite it (null-only rule).
- So `stage` is a round only for some fixtures, and nothing says which. The app does not guess that per fixture (see "Mobile today").

## Request

1. **Column**: `fixtures.round text` (nullable), additive migration (next number after 0006), comment: "round of the competition's season as the data source names it".
2. **Meaning**: the same value for every fixture of the same competition, season and round. Text, not a number, so cup rounds fit.
   Recommended normal form: `Regular Season - 12` (API-Football's own text, unchanged), so one competition never mixes two spellings.
3. **Fill** (server job, service role only; the app never writes it):
   - API-Football: `fixture.league.round`, stored on create and **also updated** on every sync while the fixture is not finished
     (a rescheduled match keeps its round; the round text does not change, but old rows get it). Backfill: one run over all non-finished and the last 7 days of finished fixtures.
   - football-data.org: `match.matchday` (integer) written as `Regular Season - <matchday>` when the competition is a league (`stage = REGULAR_SEASON`
     and `matchday` not null); for cups/league phases use `<stage as text> - <matchday>` (e.g. `League Stage - 3`), with no matchday just the stage text.
   - If a fixture has both sources, API-Football's text wins (it is the one the other columns follow, `ctx.primary`).
4. **Exposure**: nothing to grant if `fixtures` is already readable by `authenticated` (it is, M1), but the column must be in the table's column grant if column grants are used,
   and `FIXTURE` selects of the app are `select=id,kickoff_at,status,stage,round,competition:competitions(...),home:teams!home_team_id(...),away:...`.
   Update `docs/v2/backend/SCHEMA.md` and `API_CONTRACT.md` section 2 (readable columns).
5. **Tests**:
   - SQL (`backend/supabase/tests`): the column exists, is nullable, is readable by an authenticated user, not writable by `authenticated` (RLS/grants as the other fixture columns), re-running the migration is a no-op.
   - Model (`model/server/test_apifootball.py`, `test_server.py`): an API-Football fixture with `league.round = "Regular Season - 12"` gets `round` set on create and on update of an existing fixture that has none;
     a football-data fixture with `matchday = 12, stage = REGULAR_SEASON` gets `Regular Season - 12`; a finished fixture's round is never changed; two fixtures of one matchday get the identical text;
     a fixture with neither gets null (never an invented value).
   - Coverage check (`tools/datacheck`): report the share of upcoming fixtures per competition with a null `round`.

## Mobile today (how the app uses it)

The app already reads the column when it exists: the fixtures select asks for `round`; if PostgREST answers 400 (column missing) it repeats the read without it, remembers that for the process,
and uses the fallback below (same pattern as `competitions.display_order`, class `OptionalColumns`). Per competition, the app takes a round key from `round`, or from `stage` when it contains a number,
**only when every loaded fixture of that competition has a key**; otherwise it uses the kickoff-window fallback for that competition. Details: `docs/v2/mobile/GROUPING.md`.
Once the column is filled for all upcoming fixtures, no app release is needed.

Also noted: the app lists upcoming fixtures only (`kickoff_at >= now`, limit now 150), so a round shows its matches **not yet kicked off**; matches of that round already played are not in the list.
