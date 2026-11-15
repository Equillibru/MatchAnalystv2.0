# Backend — phase 0 handoff

Branch `v2/p0-backend-schema`. Draft for review; nothing is deployed and no Supabase project exists.

## What was done

| File | Content |
| --- | --- |
| `backend/supabase/migrations/0001_init.sql` | First schema: 28 tables, 2 views, 31 row-level security policies, helper functions, triggers, grants. Every table and policy carries a comment with its requirement id. |
| `backend/supabase/tests/00_local_supabase_stub.sql` | Local testing only: stand-ins for the Supabase roles, `auth.users` and `auth.uid()`. |
| `backend/supabase/tests/01_rls_smoke.sql` | 68 checks of the access rules and guards, run locally. |
| `docs/v2/backend/API_CONTRACT.md` | Reads, direct writes, 15 server functions with request, response and error shapes, and the scheduled jobs. |
| `docs/v2/backend/SCHEMA.md` | Schema explained, reasoning for the access rules, balance derivation, idempotent settlement, v1.3 import mapping. |
| `docs/v2/backend/FREE_TIER.md` | Supabase free-tier limits with source URLs and what they mean for the plan. |

Owner decisions of 13 Nov are reflected: `teams.image_url` returned with every team (M6); the
sharing switch stops feed posts and links only; practice bets have no ledger entries and are out
of the lifetime record; prizes are titles awarded as trophies with no balance credit; copy
returns a `nothing_to_copy` result when every leg has kicked off.

## What was verified, and how

- **The migration loads.** Loaded into a throwaway local PostgreSQL 16.15 with
  `psql -v ON_ERROR_STOP=1`, after the stub file. Result: no errors.
- **Coverage counts** read from the catalog after loading: 28 tables, 0 without row-level
  security, 0 without a comment; 31 policies, 0 without a comment.
- **Access rules behave as intended on plain Postgres.** `01_rls_smoke.sql` passed 68 of 68
  checks. It switches to the `authenticated` role with a user id in `request.jwt.claim.sub` and
  checks, among others: a member cannot see another member's tournament bet or its legs before
  kickoff and can after; an unshared practice bet is private; a feed-shared bet is visible to
  people sharing a tournament and not to an outsider; a block removes it; turning sharing off
  removes it but leaves the tournament bet visible; a non-member sees no tournament, member,
  prize, correction, bet, leg or share rows and an empty leaderboard; a user cannot insert,
  update or delete ledger rows, insert or edit a bet, create a tournament, set their own age
  confirmation, or edit someone else's profile; the server itself cannot update, delete or
  truncate the ledger; tournament rules and forecasts are frozen; a duplicate idempotency key is
  refused; the balance view and leaderboard give the expected sums; a not-signed-in caller is
  refused; account deletion removes the user's rows and leaves others'.
  The test caught one real defect (account deletion failed on the corrections log), now fixed.

Reproduce: `psql -v ON_ERROR_STOP=1 -f backend/supabase/tests/00_local_supabase_stub.sql -f backend/supabase/migrations/0001_init.sql -f backend/supabase/tests/01_rls_smoke.sql`
against an empty database; the last line is `ALL CHECKS PASSED: 68 checks`.

## What is not verified

- **Nothing was run on Supabase.** The stub imitates only the three roles, `auth.users (id)` and
  `auth.uid()`. Real token handling, the data API, Supabase's default grants, the real
  `auth.users` trigger permissions and the `service_role` behaviour are untested.
- The smoke test did **not** exercise: time passing (a bet becoming visible at the moment of
  kickoff — it used one fixture in the future and one in the past); a postponed fixture; link
  shares; invites; trophies; reports; assistant tables; the `current_forecasts` view;
  concurrency (two bets at once); performance.
- **No server function exists yet.** Place bet, pricing, settlement, close, copy and the rest are
  contract text only. The balance check, staking rule, kickoff lock on placement and idempotent
  settlement are designed, not implemented or tested.
- Free-tier items marked unverified in `FREE_TIER.md`: Cron on a free project, behaviour above
  500,000 function calls, restore window of a paused project (1 year or 90 days), whether
  scheduled jobs count as activity, CPU time of builder pricing, the size estimates.
- No lint or parser other than Postgres itself was run (pglast and sqlglot were not installed,
  since a real Postgres was available).

## Open questions

For the owner (via the project manager):

1. **Email-link sign-in (A1) cannot work on Supabase's built-in email** (team members only,
   2 an hour). Add an email provider by SMTP, or go with Google sign-in only?
2. **Which kickoff reveals a multi-match tournament bet?** Draft: the first. From then all its
   legs are visible, including matches not yet started.
3. **Do blocks hide tournament bets?** Draft: no — blocks act on the feed and links; inside a
   shared tournament bets stay visible from kickoff.
4. **Account deletion removes the user's bets and ledger rows from tournaments**, so they vanish
   from leaderboards, and a tournament whose creator leaves has nobody who can make corrections.
   Acceptable, or keep anonymised rows / pass the creator role on?
5. **May the creator correct their own bet?** Draft: yes, logged and visible like any other.
6. **Can a bet be cancelled before kickoff?** Draft: no; a placed bet is final.
7. **Odds cap "500 to 1"** is stored as decimal odds 500. Confirm (fractional 500/1 would be 501).
8. Can people join after a tournament has started? Draft: yes, until `ends_at`, with the full
   starting balance.
9. Do imported v1.3 tournaments count in the lifetime record? Are v1 rules and goal balance
   worth keeping?
10. How should reports reach the admin beyond rows in the dashboard?

For other agents:

- **Model:** the scoreline table and market-probability JSON shapes, the margin formula
  `odds = max(1.01, (1/p) × (1 − margin))`, how count markets combine with goal markets in one
  match, and whether pricing runs as an edge function in TypeScript or in SQL.
- **Model and Data:** confirm the feed supplies team images (M6), a 90-minute score separate from
  extra time, and saves/offsides statistics; request allowance for the proposed fetch schedules.
- **Mobile:** invite and share link schemes; whether money as JSON numbers with 2 decimals suits
  the app; the limits invented for the draft (5 open tournaments per creator, 100 members,
  rate limits).
- **QA and Security:** the `SECURITY DEFINER` helpers in the `private` schema and the
  account-deletion flag (`betanalyst.account_deletion`) deserve review; a server-side bug that
  sets the flag would allow ledger deletes.

## Notes

- No secret or key is in the repository. The local database used for checks was temporary.
- Files outside `backend/` and `docs/v2/backend/` were not changed. The branch was
  fast-forwarded to `main` at `e8018fe` to pick up the PRD update.
