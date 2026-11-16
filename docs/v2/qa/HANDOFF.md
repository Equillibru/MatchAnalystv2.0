# QA and Security — handoff

Branch `v2/p1-qa-align`, from `main` at `611621b`. Written 16 Nov 2026 (phase 1, round 2). This replaces the phase 0
handoff; the phase 0 content (baseline audit, secret scan, `scan-apk.sh`, the jvm-check run) is unchanged and still
holds as described in `BASELINE_AUDIT.md` and `REVIEW_P0.md`.

**Changed on 16 Nov**

- New `REVIEW_P1_R1.md`: adversarial review of the round 1 backend changes, plus review of the signing workflow.
- `THREAT_MODEL.md` and `TEST_PLAN.md` brought in line with the decisions of 15 and 16 Nov (each has its own
  "Changed on 16 Nov" list at the top).
- Phase 0 findings B-1, B-2, B-3, B-4 confirmed fixed; five new medium findings (F-1 to F-5) and nine low ones.
- Open questions of the threat model: three answered by decisions, six new.

## What was done

| File | Content |
|---|---|
| `REVIEW_P1_R1.md` | Verdict; what was run; what held; 14 findings F-1 to F-14 with ratings and line references; what stays untested; fix order; signing workflow review with 9 recommendations |
| `THREAT_MODEL.md` | Google-only sign-in; cancel threats and the "started must be permanent" rule (T2); stale stored odds in the pilot (T4); T5 rewritten for per-leg reveal, count-only placeholder and one leaderboard; creator-less tournaments (T6, T8); status of the signing secret (T11); pilot quota (T14); anonymised deletion with what it leaves behind (T15); practice-bet cancel (T18); questions 9 to 14 |
| `TEST_PLAN.md` | Standing checks S-5, S-6; phase 1 rewritten (Google, anonymised deletion, signing, new 1-16 backend suite on the deployed project, 1-17 stale odds shown); phase 2 rewritten (2-15 cancel, 2-16 per-leg reveal, 2-17 stale odds, 2-18 postponed, 2-19 creator-less); three-account script rewritten to 36 steps; phase 3 reveal checks adjusted; seven checks tagged "after pilot" |

No backend, app, build or workflow file was changed.

## What was verified, and how

All on a throwaway local PostgreSQL 16 (cluster in `/tmp/qa2-scratch/pg`, not committed), stub of Supabase's roles
and `auth` schema, migration at `611621b`.

- **Existing suites, run:** `01_rls_smoke.sql` printed `ALL CHECKS PASSED: 86 checks`; `02_decisions_15nov.sql`
  printed `RESULT: passed 73, failed 0`.
- **Own hostile queries, run** as a tournament member, a non-member who shares another tournament with the sharer,
  `anon` and `service_role` (list and observed output in `REVIEW_P1_R1.md` sections 1 to 3): reveal at the exact
  kickoff instant, hidden-stake differential hash (equal for 100 and 400, different for the owner), cancel in
  eight situations plus a two-session race, append-only for every role including TRUNCATE and cascade, about twenty
  client writes, the full deletion path through `auth.users` with a scan of every uuid and text column for the
  deleted user, creator-less behaviour, a transaction held open across a kickoff.
- **Signing workflow, read** (`android.yml` at `1797c3c`, `build.gradle.kts`, `.gitignore`), plus a pattern scan of
  all tracked files for secrets: none found.
- **Documents, edited and cross-checked** against the PRD decisions table, HANDOVER section 4, the backend handoff
  and the migration. Step and check numbers in the test plan were checked by hand after the rewrite.

## What is not verified

- Nothing ran on Supabase. Untested: real JWTs and `auth.uid()`, which schemas the API exposes (the `private` helpers
  are executable by every signed-in user), Supabase default grants, whether the `auth.users` delete trigger fires and
  is permitted, the `postgres` role's power over triggers, realtime.
- Server functions that do not exist yet (`place_bet`, settle, close, share, copy, correct, report, join) were not
  reviewed; threat model statements about them are requirements.
- The review ran each attack once by hand. No load, no more than two concurrent sessions. The hostile queries are
  scripts in `/tmp/qa2-scratch/q` and were **not committed** (write area is `docs/v2/qa/` only). Test 1-16 asks
  the Backend agent to turn them into a test file; I can supply the SQL if the project manager wants it kept in
  the repository.
- The workflow was read, not run; the claim that masking does not match re-encoded secrets and that environment
  branch rules work on a free private repository are general knowledge, marked as such.
- The test plan's new checks, like the old ones, have never been executed. The new script has not been walked
  through by a person.
- Provider behaviour in the pilot (how stale the free odds will be, whether the free plans carry images) is unknown
  until Model and Data run against the live feeds.

## For others to fix or decide

1. **Backend:** F-1 to F-5 before `place_bet` and `join_tournament` are written; then F-6, F-13, F-10, F-7, F-11, F-9
   (`REVIEW_P1_R1.md` section 6). Each needs a failing test first.
2. **Project manager, `android.yml` and `build.gradle.kts`** (not edited by me): fail on `main` when the signing secret
   is missing; compare the printed certificate with `06f8981a...`; delete the keystore in a last step; pin
   `setup-android` and `setup-gradle` by hash; fail in Gradle when the keystore path is set but missing; add
   `*.keystore`, `*.jks`, `.env*` to `.gitignore` (still absent). Section 7 of the review has all nine.
3. **Mobile:** stop returning or relying on `id` columns of legs and ledger rows (F-11); expect `refunded` to be 0
   on a repeated cancel (F-10).
4. `tools/jvm-check/run.sh` still exits 0 on failure (phase 0 item 1); unchanged and not in my area.

## Open questions

For the owner (through the project manager):

1. Should a feed share ever carry a tournament bet to someone outside that tournament? Recommended: no (F-1).
2. Is it acceptable that a member who saw a user's id earlier can match it to the deleted account, or must members
   get a per-tournament pseudonym (F-8)?
3. What happens to bets still waiting on a later match when a tournament closes: voided and refunded, or left (F-3)?
4. Which maximum age of a stored bookmaker price refuses a bet in the pilot, given 500 odds credits a month?
5. A dedicated app signing key before friends install, or keep the Android Studio debug key for now?
6. Lock margin before kickoff (for example one minute)?

For the threat model's older questions (creator voiding own bets, exposure limits for model-priced bets, assistant
design, image hosting, export storage, tie-breaks, blocks, two-factor authentication) see section 7 of
`THREAT_MODEL.md`; none was answered in this round.
