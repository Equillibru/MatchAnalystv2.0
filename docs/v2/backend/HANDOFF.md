# Backend — handoff (migration 0006, 18 Nov)

Branch `v2/p1-backend-0006` from origin/main `84a1b2b`. New `0006_terms_order.sql` (additive, idempotent; 0001-0005 untouched). No table, policy or function added or changed: **29 tables and 32 policies unchanged**; apply.sh needed no edit.
- Terms enforcement ON: `app_config.terms_enforced` set to true, column default now true. `private.require_terms` (0003) is unchanged. Owner decision: terms screen version '1' accepted, app calls `accept_terms`. Emergency off: `update public.app_config set terms_enforced = false`.
- `competitions.display_order smallint` (nullable): -3 Champions League, -2 Europa League, -1 Conference League, 1 LaLiga, 2 Premier League, 3 Serie A, 4 Bundesliga, 5 Ligue 1, 6 Primeira Liga, 7 Eredivisie, 8 Belgian Pro League, 9 Turkish Super Lig, 10 Greek Super League, 11 Romanian SuperLiga, 20 everything else. Backfill touches only null rows: by `api_football_id` where set, else by exact-name regex (international flag must fit cups vs leagues); remaining null rows get 20 and a NOTICE lists each one (apply.sh output). Competitions added later are null: the app reads null as 20. Authenticated can read, nobody but the server writes.

Ran (local PostgreSQL 16, stub, cluster under /tmp/be0006): 0001-0006 concatenated, suites 01-11 green (86, 73, 34, 58, 62, 57, 51, 93, 22, 51, 37). New `11_terms_order.sql` (37 checks): TERMS_REQUIRED for place_bet / join_tournament / create_tournament / create_invite without acceptance; passes after accept_terms; accept_terms and reads work without it; a terms_version bump asks again; switch off still works; display_order column, grants, backfill on the 22 seed rows plus decoys, idempotent re-run keeps hand-set values.
Existing suites adapted: 05, 06, 09, 10 now run `update public.app_config set terms_enforced = false;` right after `begin;` (inside their rolled-back transaction, they test other things); 08 sets it false explicitly before its "switch off" check. 01-04 and 07 needed no change.
`deploy/apply.sh` simulated: DB with 0001-0005 recorded, then the real dir: skips 0001-0005, applies 0006, POST-CHECK PASSED (29 / 32).
Not run: nothing against Supabase; the backfill on the live competitions rows was not run (names and ids taken from seed.py and 0005). Read the apply.sh NOTICE lines after deploy to see which rows got 20 by default.

---

# Backend — handoff (migration 0005, 18 Nov)

Branch `v2/p1-backend-0005` from origin/main `fe3b2ca`. New `0005_api_football.sql` (additive, idempotent; 0001-0004 untouched). API_CONTRACT sections 4.2-4.4 and 4.10 rewritten to match the SQL, new 4.2a.
**Tables 29 and policies 32 are unchanged** (no table, no policy added); apply.sh needed no edit.

What it does
- `competitions.api_football_league_id` (integer, unique where not null). 0001 already had `competitions.api_football_id` (the same league id; seeded 39, 61, ...), so the new name is a twin: backfilled both ways and kept equal by trigger `private.sync_competition_af_id` (SECURITY DEFINER, no grant; different values in one write are refused). The Model agent may write either.
- `teams.api_football_id` and `fixtures.api_football_id` already exist (0001, unique, null allowed = "unique where not null"); fixtures stays bigint. Nothing added.
- `odds_snapshots`: `source` already exists (not null, check `api_football | the_odds_api | derived`), so no new column and no `odds_api` default (the existing value is `the_odds_api`). `market` row rules unchanged. No unique key beyond `id` exists, so sources cannot collide; added index `(fixture_id, source, bookmaker, fetched_at desc)`. I deliberately did not add a unique key on `prices_hash`: price A, B, A again is legitimate.
- `list_my_tournaments()` RPC (SECURITY DEFINER, authenticated only): flat tournament object with `member_count` plus `my_role`, `joined_at`, `my_final_rank`, newest first, own tournaments only. Reuses `private.tournament_json` (which already had `member_count`).
- R2-7: `private.grid_valid` limit 0.02, `guard_forecast` error text updated (body otherwise identical). Widening only. `model_params` v2 = newest row + `max_tail 0.02`, inserted only when a row exists and v2 does not (on an empty table the Model seed inserts v1 afterwards and v2 would lose the "newest" race).
- R2-9: `competitions.kind` (check league / club_cup / national), backfilled with the `seed.py comp_kind` rule. R2-8 (`ratings_status`) not asked, not done.

Ran (local PostgreSQL 16.15, stub): 0001-0005 concatenated; suites 01-10 all green (86, 73, 34, 58, 62, 57, 51, 93, 22, 51). New `10_api_football.sql` (51 checks) re-runs 0005 itself inside the test (idempotency, kind backfill, v2 insert). `04_model_crs.sql` line 64 changed: the "tail above 0.005 is invalid" check now uses 0.021 (the old limit is the thing that changed).
`deploy/apply.sh` simulated: DB with 0001-0004 recorded, then the real dir: skips 0001-0004, applies 0005, POST-CHECK PASSED (29 / 32), rerun skips all five.
Not run: nothing against Supabase; PostgREST behaviour of `setof jsonb` (returns a JSON array) is from knowledge, not tested.

Decisions and notes for others
- Model: `model/server/store.py:70` and `forecast.py:109` still hard-code 0.005 as the grid limit; switch to `max_tail` from params v2 (0.02) when you want it. The database accepts both. The job reads the newest `model_params`, so after 0005 on a database with v1 the job will pick v2 by itself: its `max_tail` key is read with default 0.005, so behaviour changes only once forecast.py honours it.
- Decision for the owner: keep both `api_football_id` and `api_football_league_id` on competitions (done, zero risk), or drop one in a later migration once the Model agent has moved (needs the deploy RESET or a drop in 0006).
- Contract corrections the Mobile agent must know: `create_tournament` returns the flat object (not `{tournament}`); `join_tournament` returns `{tournament_id, already_member, joined_at, balance}`; `correct_bet` repeat has no `new_status`; no `RATE_LIMITED`/`BET_NOT_SETTLED`/`NO_CHANGE`.
- Left out: API-Football request budget (7,500/day) is not enforced in the database; `api_spend_log` already accepts provider `api_football`. Rate limits, leaving a tournament, feed/share/copy, re-settle: still not built.

---

# Backend — handoff (migrations 0003 and 0004, 17 Nov)

Branch `v2/p1-backend-0003`. `0003_tournaments_terms.sql`: `accept_terms`, `create_tournament`, `create_invite`, `revoke_invite`, `get_invite`,
`preview_invite`, `correct_bet`; `place_bet` and `join_tournament` replaced with the same bodies plus the terms check (join also the block rule).
`0004_qa_r3.sql`: QA round 3 M-1, L-1, L-2, L-3. 0001 and 0002 untouched; 0003 and 0004 apply twice without error. Tests: `08_tournaments_terms.sql`
(93 checks), `09_qa_r3.sql` (22); all nine suites pass on 0001 to 0004 (86, 73, 34, 58, 62, 57, 51, 93, 22). `deploy/apply.sh` skipped 0001 and 0002 and applied 0003 and 0004
on a database that had only the first two; counts stay 29 tables, 32 policies (no table or policy added; columns `app_config.terms_enforced` and `tournaments.client_request_id`).

Decisions: **terms are enforced only when the owner turns the switch on** (accounts that exist today have no terms row, and the app does not call `accept_terms` over RPC
yet; flipping it before the app does would block betting). Whole-number goals lines are refused as well (QA said multiples of 0.5; with no push rule, only x.5 lines are safe).
Creator-only invites (members read the code with `get_invite`, FLOWS OQ-23 default). Rate limits are not in the database (rolled-back calls cannot count).
Left out: re-settle correction, leaving a tournament, `list_feed`/share/copy, real rate limits, QA H-1/H-2/M-2..M-5 (not backend code: workflows and app; H-2 needs the job to call `settle_bets`
and `close_due_tournaments`).

---

# Backend — handoff (fix: permission denied for schema private, 17 Nov)

Branch `v2/p1-backend-fix-private`. New additive migration `0002_fix_private_usage.sql` (0001 untouched; its recorded checksum stays valid).
Cause: `private.latch_fixture_started()` (fixtures trigger, F-2) ran as the caller and called `private.fixture_has_started()`; `service_role`
has no USAGE on schema private, so every UPDATE of `fixtures` by the job failed (inserts passed: that branch calls nothing in private).
My earlier tests updated fixtures as superuser, which hid it. Fix: five trigger functions are now SECURITY DEFINER with `search_path = ''`
(`latch_fixture_started`, `forbid_settlement_change`, `check_stake_refund`, `check_bet_has_legs`, `freeze_tournament_children`); no grant on
schema private to anyone. The audit table is in the migration header. New `07_service_role_ops.sql` (51 checks) runs the job's operations as
service_role; against 0001 alone it fails 8 checks with the exact live error, with 0002 it passes. It also checks clients still cannot reach
private objects (only the nine policy helpers are executable by `authenticated`, none by `anon` or `service_role`). `deploy/apply.sh` needed no
change to apply 0002 (skips 0001, applies 0002, counts stay 29 tables / 32 policies); I added two read-only post-check lines.
Observation: an odds snapshot that a forecast was made from cannot be deleted while that forecast exists (set-null update is refused by the
immutability guard); delete the forecast first. Left as is (reproducibility).

---

# Backend — handoff (deploy workflow, 17 Nov)

Branch `v2/p1-backend-deploy`. Adds `.github/workflows/deploy-db.yml` (manual, main only, secret `SUPABASE_DB_URL`) and
`backend/supabase/deploy/apply.sh`. The script was run locally against the stub database: fresh apply (post-check passed:
29 tables, 0 without RLS, 32 policies, 0 unintended write grants), rerun (skips, nothing reapplied), schema present but
unrecorded (refused, nothing changed), `reset = yes` (rebuilt), changed file after apply (refused), wrong database (refused
in pre-flight), RLS switched off on one table (post-check fails, exit 1). The workflow itself was not run (needs the secret and GitHub).

**What the migration needs from the hosted project, compared with the local stub** (read, not run on Supabase):
- Roles `anon`, `authenticated`, `service_role`: exist on every Supabase project. The script refuses if any is missing.
- `auth.uid()` and `auth.users`: exist (real ones). The stub's `auth.uid()` reads `request.jwt.claim.sub`; the real one reads the JWT
  claim of the API request: same name, same use. Untested on Supabase: the real claim handling.
- Triggers on `auth.users` (`on_auth_user_created`, `on_auth_user_deleted`): Supabase documents this for the `postgres` role, which the
  connection string uses; if the connection user is not allowed, the apply stops with a permission error (the run is one transaction, nothing is half applied).
- `gen_random_uuid()` is built in (PostgreSQL 13+). `nulls not distinct` (forecast rerun key) needs PostgreSQL 15+: Supabase projects are 15 or 17.
- No extension is created or required. No `pg_cron`, `pg_net` or `pgcrypto`. Scheduling stays in GitHub Actions.
- `create schema private`: fine; Supabase exposes only `public` (and `graphql_public`) through the data API by default. Keep it that way
  (the `private` helpers are executable by signed-in users). Check Settings > API > Exposed schemas after deploy.
- The migration revokes all rights on public tables from `anon` and `authenticated` and grants back only the listed ones; Supabase's
  default grants in `public` are removed that way. `service_role` keeps its default rights on tables created by `postgres`.
- Reset (`reset = yes`) drops and recreates `public` and `private` only; it re-grants `service_role` default rights on the new `public`.
  Extensions installed in `public` would be dropped (a fresh project has none there).
- Not in the migration: Google sign-in, the API URL and keys, any admin row in `admins` (added by hand), seed data (`model_params`,
  competitions): the first model/ingest run must insert them.

---

# Backend — handoff (phase 1, round 3)

Branch `v2/p1-backend-r3`. Round 3 adds the money functions. Rounds 2 and 1 follow below.

## Round 3 (17 Nov)

**Decisions applied**: `app_config.model_margin` is the one margin (a `margin` key in `model_params` is refused); freshness uses
`last_seen_at`; clients no longer read row ids of `bet_legs` and `ledger_entries` (F-11, column grants).

**New, in `0001_init.sql`** (all run and tested on local PostgreSQL 16 with the stub): `price_builder`, `place_bet`,
`join_tournament` (signed-in users); `settle_fixture`, `settle_bets`, `close_tournament`, `close_due_tournaments` (service role);
internal `private.price_legs`, `leg_wins`, `grid_cells`, `grid_joint`, `settle_legs`, `settle_bet`, `fail`.

How it behaves, in plain words:
- **Pricing** follows the contract: group legs by match, joint probability from the newest `blend` grid, single leg with a price in the
  derived market row = that price, everything else model price with the 5% margin, product, cap from the tournament or
  `app_config.default_odds_cap`. Count markets are refused (`MARKET_UNAVAILABLE`).
- **`place_bet`**: idempotent on `client_request_id`; takes the member lock; checks tournament open, prices itself, compares
  `expected_odds` (`ODDS_CHANGED` with the new price), stake (2 decimals, > 0, balance, staking rule), then writes bet, legs, one `stake`
  ledger row. Practice bets (tournament null) write no ledger row; a stake is optional.
- **`join_tournament`**: membership plus `starting_balance` row; twice = no second credit; wrong, revoked, expired code, or a
  creator who deleted the account = `INVITE_NOT_FOUND`; closed, ended, used up, full (100).
- **Settlement**: legs won/lost from the 90-minute score; fixture cancelled/abandoned = void; no result 48 h (`void_after_hours`) after
  the kickoff recorded at placement = void, which is also how a long postponement ends. Any lost leg loses the bet at once; all void =
  stake back; otherwise won, re-priced without void legs from the same grid and margin (void bookmaker group = odds 1), capped at the cap
  recorded at placement. One settlement row and one `payout` ledger row per bet; running twice settles nothing new.
- **Closing**: only when ended and no pending bets; rank by ledger balance, ties share a rank; trophies for prize titles, none for
  deleted accounts; no balance credited.

**Tests**: `05_place_bet.sql` 62 checks, `06_join_settle_close.sql` 57 checks; `01` 86, `02` 73, `03` 34, `04` 58 still pass.
Catalog: 29 tables, 0 without RLS or comment, 32 policies, 0 functions without a comment. `02`'s snapshot now reads column by column
because of F-11.

**Ran vs only read**: all of the above ran. Not run: Supabase itself, real JWTs, concurrent sessions (the member lock and the
unique `client_request_id` race were not raced), real clock crossing a kickoff (time is moved by updating fixtures), the edge layer.

**Open items and things to confirm**
1. Pricing `prices` of the derived `market` row must be **odds** (I assumed so; the Model design called the row de-vigged probabilities).
   With basis `median`, say whether the odds are the median of the books' odds.
2. `ODDS_STALE` closes builders as well as singles (stricter than D5). Confirm.
3. A bet cannot be placed on a match after `ends_at` (contract: `FIXTURE_OUTSIDE_TOURNAMENT`), so the F-3 unstarted-bet problem cannot arise
   from `place_bet`; imports are not covered.
4. Still missing: `create_tournament`, `create_invite`, `preview_invite`, `correct_bet`, `share_bet`, `list_feed`, `copy_bet`, rate limit of wrong
   codes (needs to live outside a rolled-back call), practice bet `description` text is a plain concatenation, not localized.
5. `settle_bet` leaves bets with count-market legs pending (no rule for them yet); imported v1.3 bets (`origin = v1_import`) are skipped.
6. A tournament closes only after its last bet settles; a tournament with a bet on a match that never gets a result waits for the 48-hour void.
7. Row ids of other tables (`settlements.id`, `corrections.id`) are still readable; they leak only global counters of public-ish events.
   `ledger_entries.settlement_id` is readable for own rows.

---

# Backend — handoff (phase 1, round 2)

Branch `v2/p1-backend-r2`. Round 2 follows the round 1 text below (kept for the rules and open questions).

## Round 2 (16 Nov): QA findings and Model change requests

Migration edited in place (nothing deployed). Now 29 tables, 2 views, 32 policies, 0 tables without RLS or comment,
0 functions without a comment. New tests: `03_review_r1.sql` (34 checks) and `04_model_crs.sql` (58 checks);
`01` (86) and `02` (73) still pass; one check in `02` changed on purpose (see F-1).

**Fixed (each has a test in `03`)**: F-1 tournament bets readable by members of that tournament only (the `02` check
that said a feed audience member sees one leg now expects nothing). F-2 latch `fixtures.started_at` by trigger
(old state started, or live/finished/abandoned; never cleared). F-3 `cancel_bet` refuses closed or past `ends_at`
(`TOURNAMENT_CLOSED`). F-4 `erase_user` revokes invites of the user and of tournaments they created. F-5 cancel uses
`clock_timestamp()` after the lock (`private.bet_started_now`). F-6 corrections need `can_see_bet`. F-7 spend log
user id, sign-up time, invite `created_by`, reports about their shares. F-9 placeholder name. F-10 repeat refund null.
F-13 refund trigger. F-14 deferred constraint trigger (checked at commit; the tests use `set constraints all immediate`).

**Not done**: F-8 (stable id of a deleted user; owner question, accepted for now), F-11 (row ids: the API
contract should not return `id` columns; no function returns them today, but `bet_legs` and `ledger_entries` are
selectable tables with `id`), F-12 (voided leg before kickoff is revealed: accepted). The `private` helpers
`bet_visibility(id)` remain executable by clients (oracle for an id holder): keep the schema unexposed.

**Change requests**

| CR | Done as | Note |
| --- | --- | --- |
| 1 | `private.grid_valid` called by the `forecasts` insert trigger | a trigger, not a CHECK: a CHECK would need service_role to execute `private` functions |
| 2 | `private.grid_markets`, `jsonb_close`; rows must carry all keys and match within 1e-9 | **Conflict:** `market` rows have no grid and no BTTS or double chance in the pilot, so they need only `match_result` or `total_goals`. `shadow` rows are validated like `model` |
| 3 | seven columns, `forecasts_rerun_key` unique index `nulls not distinct` (needs PostgreSQL 15+, which Supabase has) | also added: lambda > 0, rho in (-1,1), weight 0..1, `model_only` needs weight 0, `market_only` needs weight 1 (my addition) |
| 4 | `model_params`, append-only, readable by clients, required keys checked | not seeded: the job inserts version 1. `margin` duplicates `app_config.model_margin`: which wins? |
| 5 | columns and unique indexes as listed | `competitions.api_football_id` was already nullable |
| 6 | provider `football_data`, `credits`, `credits_remaining` | |
| 7 | `source = 'derived'`, `bookmaker = 'market'`, new column `basis` (pinnacle or median), `public.odds_are_fresh` | **Conflict:** CR says freshness from `fetched_at`; I used `last_seen_at`, because an unchanged fetch only moves `last_seen_at` and the price is still current. Say if you want `fetched_at` |
| 8, 9 | documents only | |

**On-device model (owner decision, 16 Nov)**: nothing the v1.3 on-device model needs was removed (the learned
assistant profile table and v1.3 import tables are as before). `forecast_kind` has an optional `on_device` value:
no grid needed, validated only if present, visible to clients under its own kind. Nothing writes it; if the app ever
uploads one it needs a server function. The Model design's D1 and D7 (retire the on-device model, discard its data)
conflict with the owner's decision and should be re-read by the Model agent; the backend does not depend on either.

**Ran / only read**: ran all four suites on local PostgreSQL 16 with the Supabase stub (counts above). Only read:
the QA review, the Model design. Not run: Supabase itself, real JWTs, two sessions racing (F-5 was tested by sleeping
inside one transaction, 50 ms), a real clock crossing a kickoff, the TypeScript pricing copy (does not exist).

**Open items**: place_bet/settle/close/join server functions still missing; `join_tournament` must also refuse codes
of a tournament whose creator is deleted (F-4 second half); the Model agent should confirm rho for `market_only`,
margin ownership, and that the job writes `blend` for every fixture with a grid.

---

# Backend — handoff (phase 1, first task)

Branch `v2/p1-backend-fixes`, from `main` at `4c487b4`. Draft for review; nothing is deployed and
no Supabase project exists. This replaces the phase 0 handoff.

**Changed on 16 Nov**

- Schema, tests and documents brought in line with the owner's decisions of 15 Nov
  (Google sign-in only; cancel before kickoff; leg-by-leg reveal; count only before kickoff;
  deleted users anonymised) and review findings B-1, B-2, B-3 fixed. Also B-4, B-7 and D-5.
- `0001_init.sql` was edited in place (nothing is deployed), not followed by a second migration.
- New test file `02_decisions_15nov.sql`; `01_rls_smoke.sql` updated.
- The owner questions the decisions answered were removed from the list below; three new ones added.

## What was done

| File | Change |
| --- | --- |
| `backend/supabase/migrations/0001_init.sql` | Still 28 tables, 2 views, 31 policies. New functions: `private.leg_started`, `bet_started`, `bet_visibility`, `can_see_leg`, `is_blocked_with`; `public.get_visible_bets`, `cancel_bet`, `erase_user`. Rewritten: `get_leaderboard`, the append-only triggers, the policies on `bets`, `bet_legs`, `settlements`, `shares`. New: bet status `cancelled`, `bets.cancelled_at`, ledger type `stake_refund`, `profiles.deleted_at`, a trigger on `auth.users` deletion, a guard against deleting tournament bets. |
| `backend/supabase/tests/01_rls_smoke.sql` | Leaderboard and account-deletion checks rewritten for the new rules: 86 checks. |
| `backend/supabase/tests/02_decisions_15nov.sql` | New: 73 checks for the points below. Does not stop at the first failure, so it can be run against the old draft to count what it catches. |
| `docs/v2/backend/API_CONTRACT.md`, `SCHEMA.md`, `FREE_TIER.md` | Updated; each has a "Changed on 16 Nov" list at the top. |

The rules, one line each (detail in `API_CONTRACT.md` section 1 and `SCHEMA.md` section 2):

1. **Hidden bets and the leaderboard (B-1).** Until a bet's first leg kicks off, others can read
   nothing of it; the leaderboard gives a count (`open_bets`) and a balance that leaves out the
   stakes of open bets, the same for every viewer. A member's spendable balance is `my_balances`.
2. **Reveal (B-2).** Each leg is readable from its own fixture's kickoff by the database clock.
   From the first kickoff others also get the stake, the status and the number of hidden legs;
   combined odds, description, payout, placement time and settlements only when every leg has
   kicked off. A postponed or cancelled fixture has not kicked off.
3. **Deletion (B-3, A3).** The ledger and corrections refuse every UPDATE and DELETE with no
   exception. Deleting an account removes the personal rows and leaves tournament bets,
   settlements and ledger rows untouched, pointing at a profile blanked to "Deleted user".
4. **Cancel (T4).** `cancel_bet`: owner only, until the first leg kicks off; a `stake_refund`
   ledger row returns the stake. The same test decides "can cancel", "hidden" and "off the leaderboard".
5. **Sign-in (A1).** Google only. The documents no longer assume email links.

## What was verified, and how

All on a throwaway local PostgreSQL 16.15 (cluster under `/tmp/backend-scratch`), loaded with the
stub of Supabase's roles and `auth` schema, on 16 Nov:

```
psql -v ON_ERROR_STOP=1 -f backend/supabase/tests/00_local_supabase_stub.sql \
     -f backend/supabase/migrations/0001_init.sql \
     -f backend/supabase/tests/01_rls_smoke.sql -f backend/supabase/tests/02_decisions_15nov.sql
```

| Run | Observed |
| --- | --- |
| Stub + new migration | Loads with no error. Catalog: 28 tables, 0 without row-level security, 0 without a comment; 2 views; 31 policies; 0 functions without a comment |
| `01_rls_smoke.sql` on the new migration | `ALL CHECKS PASSED: 86 checks` |
| `02_decisions_15nov.sql` on the new migration | `RESULT: passed 73, failed 0` |
| `02_decisions_15nov.sql` on the phase 0 migration (`4c487b4`) | `RESULT: passed 23, failed 50` |
| `01_rls_smoke.sql` (new) on the phase 0 migration | Stops at its first changed check: leaderboard shows 800, wanted 900 |
| Phase 0 `01_rls_smoke.sql` on the phase 0 migration, before any change | `ALL CHECKS PASSED: 68 checks` (baseline reproduced) |

What `02` checks, as member B looking at member A unless said otherwise:

- **Hidden stake:** everything B can read (every table and view B has SELECT on, plus
  `get_leaderboard` and `get_visible_bets`) is reduced to one checksum, in two worlds that differ
  only in A's hidden stake, 250 or 400. The checksums are equal, for B and for C (feed audience).
  A control shows A's own checksum does differ. On the old schema this check fails.
- **The kickoff moment:** a two-leg bet with kickoffs an hour and two days ahead. With the first
  kickoff one microsecond in the future B reads no leg and the stake is off the board; with it
  equal to `now()` B reads leg 1 only, not leg 2, not the bet row, not the settlement; the summary
  says stake 250, 1 leg hidden, odds null; the board drops by 250. At the second kickoff B reads
  both legs and the bet row with combined odds.
- **Postponed:** status `postponed` with a past kickoff time stays hidden and off the board;
  voided by settlement it is revealed; rescheduled and kicked off it is revealed and deducted.
- **Cancel:** refused after the first kickoff, for someone else's bet, and once a leg has a
  result; allowed before, with one `stake_refund` row and the `stake` row untouched; a second call
  refunds nothing; a cancelled bet never becomes visible to others.
- **Deletion:** with the old flag set, UPDATE and DELETE on the ledger and settlements are
  refused; after deleting A (a creator with history) the ledger, A's tournament bets and their
  settlement have the same checksum as before; profile shows "Deleted user"; practice bet, share,
  settings, assistant data, reports and blocks are gone; B's leaderboard keeps the row.

## What is not verified

- **Nothing was run on Supabase.** Plain PostgreSQL with a stub is not Supabase. Untested: real
  tokens and `auth.uid()`, the data API and which schemas it exposes (the `private` helpers must
  stay unexposed), Supabase's default grants, whether triggers on the real `auth.users` are
  permitted and fire when an account is deleted through the admin interface, whether a deleted
  account's id can be issued again, how the data API turns `cancel_bet`'s errors into HTTP statuses,
  realtime.
- **Time was imitated, not waited for.** The tests move `kickoff_at` relative to `now()` inside
  one transaction. No test let a real clock cross a kickoff, and none ran two sessions at once.
- **Concurrency:** `cancel_bet` takes the per-member lock that `place_bet` is meant to take, but
  `place_bet` does not exist, so the pair was never raced. A cancel racing a kickoff was not tested.
- **The "nothing B can read" proof covers the database only**: tables, views and the two read
  functions. It says nothing about server functions that are still contract text (`list_feed`,
  `get_shared_bet`, `copy_bet`, `get_profile`), which must apply the same rules when written.
  It also compares two stakes of one hidden bet; it does not show that the *existence* of a bet is
  hidden, which it is not (the count is shown by decision).
- **Still no server function** for place, price, settle, close, share, copy, correct or report.
  Review B-8 stands. `delete_account` exists only as the database half (`erase_user`).
- Not exercised: link shares, invites, trophies at close, v1.3 import, performance.
- Review B-5 (row ids show how much activity there was) and B-6 (a postponement the feed has not
  reported yet reveals at the old time) are not fixed; both low.
- Free-tier items marked unverified in `FREE_TIER.md` are unchanged.

## Open questions

For the owner (via the project manager). New since the decisions of 15 Nov:

1. **Leaderboard balance while a bet is hidden.** Implemented: everyone, the bettor included,
   sees the balance without open stakes, and the bettor's spendable balance is shown separately.
   The alternative is to hide open stakes from other members only, which gives each member a
   slightly different board. Confirm the first.
2. **What appears at the first kickoff of a multi-match bet.** Implemented: the kicked-off legs,
   the stake and "n more legs hidden"; combined odds and potential payout only at the last
   kickoff. Confirm, in particular that showing the stake then is wanted.
3. **A tournament whose creator deletes their account.** Implemented: it carries on with no
   creator, so no member can make corrections (T7). Leave it so, or pass the role to the
   longest-standing member? Related: such a tournament can get no new invite codes either.
4. **The kept identifier.** A deleted user's tournament rows keep the same random user id, with
   no name, email or sign-in record behind it. Acceptable for A3, or should QA look at it first?
5. **A bet with a leg on a postponed match** can still be cancelled by its owner while no other
   leg has started, even after the original kickoff time. Confirm.

Still open from phase 0:

6. Do blocks hide tournament bets? Draft: no; blocks act on the feed and links.
7. May the creator correct their own bet? Draft: yes, logged and visible like any other.
8. Odds cap "500 to 1" is stored as decimal odds 500. Confirm (fractional 500/1 would be 501).
9. Can people join after a tournament has started? Draft: yes, until `ends_at`, with the full
   starting balance.
10. Do imported v1.3 tournaments count in the lifetime record? Are v1 rules and goal balance
    worth keeping?
11. How should reports reach the admin beyond rows in the dashboard?

For other agents:

- **Model:** the scoreline table and market-probability JSON shapes, the margin formula
  `odds = max(1.01, (1/p) × (1 − margin))`, how count markets combine with goal markets in one
  match, and whether pricing runs as an edge function in TypeScript or in SQL.
- **Model and Data:** confirm the feed supplies team images (M6), a 90-minute score separate from
  extra time, and saves/offsides statistics; request allowance for the proposed fetch schedules.
- **Mobile:** invite and share link schemes; whether money as JSON numbers with 2 decimals suits
  the app; the limits invented for the draft (5 open tournaments per creator, 100 members,
  rate limits).
- **Product and UX:** `ux/` still describes a placeholder feed card before kickoff, whole-bet
  reveal and email sign-in. The backend gives no feed item before the first kickoff, a partial
  card (`BetSummary`) between first and last kickoff, and two balances (leaderboard and spendable).
- **Mobile:** `get_leaderboard` has new fields; "list tournament bets" is `get_visible_bets` plus
  `bet_legs`; `cancel_bet` is a database function with message-style errors for now.
- **Model (D-6, D-7):** not touched in this change. The scoreline table shape and pricing a
  single leg and a builder from one grid are still to be agreed.
- **QA and Security:** please re-run the hostile queries of `REVIEW_P0.md` section 4. Worth a look:
  `erase_user` and the `auth.users` delete trigger, the `SECURITY DEFINER` functions (now also
  `cancel_bet`, which writes), and whether anything in `get_visible_bets` leaks more than intended.

## Notes

- No secret or key is in the repository. The local database used for checks was temporary.
- Files outside `backend/` and `docs/v2/backend/` were not changed.
