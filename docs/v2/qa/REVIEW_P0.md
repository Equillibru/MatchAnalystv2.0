# Phase 0 review of the four other branches

QA and Security agent, 15 Nov 2026. Reviewed against `origin/main` at `e8018fe`.

| Branch | Head | Verdict |
|---|---|---|
| `v2/p0-mobile-ci` | `0fad6d9` | **Merge.** Two medium items to fix in the next change |
| `v2/p0-model-review` | `5744ab8` | **Merge after one fix** (M-1: restrict the secret-bearing job to `main`) |
| `v2/p0-backend-schema` | `9f98256` | **Merge** as a draft (nothing is deployed). Three medium items must be fixed before phase 2 builds on it |
| `v2/p0-ux-flows` | `137500b` | **Merge** (documents only). Contradictions with the backend contract need owner decisions (section 5) |
| `v2/p0-qa-security` | this branch | Merges cleanly last |

No high-severity finding. Nothing in any branch contains a secret (same pattern scan as the
baseline audit, run over the merged tree: one key-format match, which is the made-up canary
example in `docs/v2/qa/TEST_PLAN.md:136`; no 32-character hex string in any new file).

## 1. What was run and what was only read

Run
- Fetched the four branches and `main`; read every diff with `git diff origin/main...origin/<branch>`.
- `python3 -B tools/datacheck/test_check_coverage.py` (model branch): `Ran 20 tests … OK`.
- `python3 -B model/check_reference.py` on the merged tree: ends `OK`.
- Local PostgreSQL 16 (scratch cluster under `/tmp/qa-scratch/pg`): loaded
  `00_local_supabase_stub.sql` + `0001_init.sql` with `ON_ERROR_STOP` — loads without error; ran
  the backend agent's `01_rls_smoke.sql` — `ALL CHECKS PASSED: 68 checks`; then ran my own hostile
  queries (section 4, script kept at `/tmp/qa-scratch/rev/hostile.sql`, not committed) as a member,
  a non-member, `anon` and `service_role`.
- Trial merge in a throwaway clone (`/tmp/qa-scratch/mergetest`): `main` ← mobile ← model ←
  backend ← ux ← qa, each `git merge --no-ff`. **All five merged with no conflict.** No two
  branches touch the same file.

Only read
- Both workflow files (not executed; I cannot trigger Actions). The mobile handoff reports a green
  run; I did not see it.
- `check_coverage.py` was read and its offline tests run; it was never run against the live API.
- All documents. The consistency check (section 5) used targeted searches on the topics the
  project manager named plus those my threat model raised; it is not a line-by-line comparison of
  4,500 lines.
- Plain PostgreSQL with a stub is not Supabase: nothing here tests the real auth schema, the API
  gateway, which schemas it exposes, or realtime.

## 2. `v2/p0-mobile-ci` — `.github/workflows/android.yml`

Sound: triggers are `push` and `pull_request` only (lines 21-23), no `pull_request_target`;
`permissions: contents: read` (25-26); no repository secret is referenced. The only token is the
automatic `GITHUB_TOKEN` passed to `setup-java` (49), read-only under that permissions block.
Nothing echoes a secret. The Gradle wrapper jar is validated by `setup-gradle` (56-57, per its
comment; unverified).

| Id | Severity | Finding |
|---|---|---|
| A-1 | Medium | Third-party actions are referenced by moving tag, not commit hash: `android-actions/setup-android@v3` (line 52) and `gradle/actions/setup-gradle@v4` (57). The first is a community action. No secret is exposed to them today, but they run in the job that produces the APK friends will install. Pin both to a full commit hash before the workflow gains a signing secret. GitHub's own `actions/*@v4/v5` (40, 43, 85, 94) are lower risk; pinning them too is tidy |
| A-2 | Medium | The APK is signed with a debug key created fresh on each runner (mobile `HANDOFF.md:69`), so every build has a different signature and none can update another or the owner's installed app. The agent reports this clearly and proposes a keystore secret (`HANDOFF.md:73-76`). That change is the moment the workflow first handles a secret: the signing step must then run on `main` only, not on pull requests or other branches (threat model T11). Do not adopt the "export the PC's debug keystore" shortcut for builds given to friends |
| A-3 | Low | The standing check `bash tools/jvm-check/run.sh` (PLAN working rules) is not in the workflow; it runs `gradlew testDebugUnitTest` instead (line 70), which is the real thing. Fine, but then the plan's rule should name the Gradle task, or the script should be added |
| A-4 | Low | `push` and `pull_request` both fire for a branch with an open pull request, so each change builds twice. Cost only |
| A-5 | Low | No APK key scan or repository secret scan step yet (test plan S-3, 1-3). Expected in phase 1, noted so it is not forgotten |

## 3. `v2/p0-model-review`

### `.github/workflows/data-check.yml`

Sound: `workflow_dispatch` only (lines 6-16), so no push or pull request can start it;
`permissions: contents: read` (18-19); the key goes to the script as an environment variable
(40-41) and is not on a command line; the two free-text inputs are passed through `env`, not
interpolated into the shell (42-43, 52), so they cannot inject commands; `request_limit` is checked
to be digits (49-51); only first-party actions.

| Id | Severity | Finding |
|---|---|---|
| M-1 | Medium — **fix before merge** | A manually dispatched workflow can be started **from any branch** once the file exists on `main` (the "Use workflow from" choice, or `gh workflow run --ref`). It then runs that branch's copy of the workflow and of `check_coverage.py` with `API_FOOTBALL_KEY` in the environment. So a non-`main` branch can run code that holds the key; whoever can push a branch and dispatch could print or send it. Nothing in the file prevents this. Fix: add `if: github.ref == 'refs/heads/main'` to the `coverage` job (line 26), and preferably put the secret in a GitHub environment restricted to `main`. (GitHub behaviour stated from general knowledge, not re-read today.) A pull request cannot trigger it |
| M-2 | Low | The whole report is appended to the job summary and uploaded (54-71). It is built from parsed fields, with provider error text passed through `scrub` (below). Acceptable; QA should read the first real report before it is committed (test plan 0-9) |
| M-3 | Low | Actions referenced by tag (30, 32, 65); all GitHub's own |

### `tools/datacheck/check_coverage.py`

Read in full around the client (lines 120-232), `run` (618-657) and `main` (755-795).

Sound
- The key is read only from the environment (767) and sent only as the `x-apisports-key` header
  (166). It is never in a URL, a print, the report or an exception: network failures are reduced
  to the exception class name (136-137), provider error text is passed through `scrub`, which
  replaces the key value (154-156, 192-193), and `/status` account details are discarded (624-632).
- Request cap: every send is counted before it goes out, retries included (159-165, 180-182); the
  cap is clamped to at most 600 whatever is passed (771); the run also stops when the provider's
  remaining-requests header reaches zero (161-162). A missing key exits before any request (767-770).
- Request URLs are never logged or written.

| Id | Severity | Finding |
|---|---|---|
| M-4 | Low | `scrub` is applied to provider error messages only. An unexpected exception would print a Python traceback; tracebacks show source lines, not variable values, so the key would not appear. No change needed; noted as checked |
| M-5 | Low | The report's `sample` team-image URL and provider error strings are third-party text shown in the job summary. Harmless here; do not copy raw provider text into committed reports without reading it |

## 4. `v2/p0-backend-schema` — `backend/supabase/migrations/0001_init.sql`

What holds, confirmed by running hostile queries on local PostgreSQL
- As member B, with A's tournament bet on a fixture two days ahead: `bets`, `bet_legs`,
  `settlements` return nothing of A's hidden bet; a feed share of that hidden bet is not visible
  in `shares` (0 rows). Policies at lines 946-956 and 974-977, decided in one function (592-617).
- As B: `UPDATE`, `DELETE` on `ledger_entries`, `UPDATE` on `bets`, `INSERT` into
  `tournament_members`, `UPDATE` on `fixtures` → all "permission denied"; `UPDATE` of A's profile
  changes 0 rows. Setting the account-deletion flag first makes no difference to a client.
- As a non-member: 0 bets, legs, tournaments, ledger rows, leaderboard rows, shares; 1 profile (own).
- As `anon`: permission denied on tables and on `get_leaderboard`.
- Both views use `security_invoker = true` (747, 755), so the caller's row rules apply; the one
  `security definer` read function, `get_leaderboard`, checks membership itself (777, 801).
- No stored balance; ledger, settlements and corrections have append-only triggers (654-661).

| Id | Severity | Finding |
|---|---|---|
| B-1 | Medium | **The leaderboard reveals hidden stakes.** `get_leaderboard` sums every ledger row including `stake` rows of bets not yet revealed (778-781). Run result: A started on 1000 with two open stakes (250 hidden, 100 revealed); B's leaderboard shows A at 650.00. So before kickoff B learns that A has bet and, by watching the change, exactly how much. This is threat model T5's leaderboard side channel. It contradicts the function's own comment ("never … unrevealed bets behind it", 806-807) and the ledger policy's stated reason (964-966). Whether to show it is an owner decision (section 5, D-3); if not, exclude stake rows of unrevealed bets for other viewers |
| B-2 | Medium | **A bet with several matches is revealed whole at its first kickoff.** `bet_revealed` is true as soon as any leg has kicked off (581-586). Run result: A's two-leg bet (one match started, one five days ahead) shows B both legs, including the selection on the match five days away. B can then place the same selection, in the same tournament, days before it starts. This follows the documented rule (earliest leg, consistent across backend and UX) but the consequence is not spelled out anywhere I found; `SCHEMA.md:75` names per-leg reveal as an alternative. Owner decision D-2 |
| B-3 | Medium | **The append-only guarantee is weaker than documented.** With the session setting `betanalyst.account_deletion = 'on'`, the trigger allows `UPDATE` as well as `DELETE` on ledger, settlements and corrections (643-646). Run result: as `service_role` with the flag set, `UPDATE ledger_entries SET amount = 123456` succeeded. The table comment says UPDATE is refused "for every role" (453). Clients cannot reach this (no write privilege), so it is a server-side integrity gap: any server function or job that sets the flag, or a mistake in the dashboard, can rewrite history silently. Fix: allow only `DELETE` under the flag; consider anonymising instead of deleting (threat model T15) so the flag is not needed at all |
| B-4 | Low | Helper functions in schema `private` are executable by every signed-in user with arbitrary arguments (820-824). Run result: B called `private.is_blocked_between(A, X)` and got `true`, i.e. learned that A and X have a block between them — the blocks policy promises "never who blocked them" (917). Reachable only if the API exposes the `private` schema, which is not the Supabase default as far as I know (unverified). Make sure it is never exposed, or make the helper take only the other user's id and use `auth.uid()` for the caller |
| B-5 | Low | Sequential ids leak activity counts. `ledger_entries.id`, `bet_legs.id` and `settlements.id` are global identity columns (432, 358, 397). Run result: B's own ledger rows had ids 2 and 5; the gap tells B that three other ledger rows (others' stakes) were written in between. Weak signal; cheap to remove by not exposing these ids to clients |
| B-6 | Low | Reveal uses the fixture's current `kickoff_at` (584). If a match is postponed but the feed has not yet updated the time, bets on it become visible at the original time while the match is still open. Depends on placement also refusing by fixture status (threat model T2); the migration has no placement function yet to check |
| B-7 | Low | `bet_status` includes `cashed_out` (line 30) and the leaderboard counts it as settled (784-787). The contract says imported v1.3 history only (`API_CONTRACT.md:113`); imports should never be tournament bets, so the leaderboard need not mention it. The PRD has no cash-out |
| B-8 | Low | No function exists yet for placement, settlement, join, share or delete; the contract describes them. Everything in the threat model about server time, server price, locking and idempotency is therefore still untested. The 68-check smoke test covers read and write refusals only |

## 5. Contradictions between documents (not resolved here)

Needing an owner decision

| Id | Topic | Says one thing | Says another |
|---|---|---|---|
| D-1 | Cancel a bet before lock | Allowed: `ux/FLOWS.md:34, 598-601`, `ux/ACCEPTANCE.md:433-437` (T4.4, T4.5), status "Cancelled" (`FLOWS.md:612`) | Not allowed: `backend/API_CONTRACT.md:343-344` ("cannot be edited or cancelled"); no cancelled status or ledger type in `0001_init.sql:30, 34-35`. PRD T4 says only "locks at kickoff" |
| D-2 | When a multi-match tournament bet is revealed | First leg, whole bet: `0001_init.sql:581-590`, `API_CONTRACT.md:367`, `ux/FLOWS.md:650`, `ux/ACCEPTANCE.md:14`. These agree | `backend/SCHEMA.md:75` lists per-leg or last-leg reveal as open; consequence B-2 above (later legs exposed and copyable for days) is not accepted anywhere in writing. PRD S2: "at kickoff" |
| D-3 | What others see of a hidden tournament bet before kickoff | UX shows its existence: "n open bets, hidden until kickoff" on the member's bet list (`ux/FLOWS.md:655`, `ACCEPTANCE.md:541`) and a placeholder feed card with sharer, tournament and kickoff time (`FLOWS.md:656, 675`, `ACCEPTANCE.md:531-533`) | Backend returns nothing: the feed "never contains a tournament bet before kickoff" (`API_CONTRACT.md:383`), `get_shared_bet` answers 404 (`:366-368`), the row rules give no count. Meanwhile the leaderboard does leak the stake (B-1). `qa/THREAT_MODEL.md` T5 recommends no counts and no placement times. Three positions; one must be chosen |
| D-4 | Account deletion and tournament history | Delete the user's bets, legs, settlements and ledger entries: `API_CONTRACT.md:474`, cascades in `0001_init.sql` | Anonymise tournament rows so other members' history stays intact: `qa/THREAT_MODEL.md` T15. PRD A3 says "delete their account and data" |

Smaller, for the agents to settle between them

| Id | Topic | Detail |
|---|---|---|
| D-5 | Order of tied members | By return, then name: `ux/FLOWS.md:753`. By name only: `0001_init.sql:803` |
| D-6 | Scoreline table shape | `API_CONTRACT.md:152-154` proposes `{max_goals: 10, p[h][a]}` with the last index meaning "that many or more" and says it awaits the Model agent. `model/MODEL_REVIEW.md:148-150` says 11 × 11 with the tail "folded in by the existing normalisation", which is renormalising, not an "or more" cell. Same size, different meaning of the last row and column; totals markets at high lines would differ |
| D-7 | Shown probabilities versus the grid | `model/MODEL_REVIEW.md:42, 64, 151-152` shows that today's per-market numbers are not the margins of one grid, so a single leg and a builder containing it would be priced from different numbers. `API_CONTRACT.md:288-290` assumes one table gives both. The model review proposes the fix; the contract should say it depends on it |
| D-8 | Margin formula | Consistent: `(1/p) × (1 − margin)` in `API_CONTRACT.md:288`, "fair odds × 0.95" in `MODEL_REVIEW.md:165`, "model price less the margin" in `ux/FLOWS.md:28`. Only the contract has the 1.01 floor. No contradiction; recorded because it was asked |
| D-9 | Copy | Consistent on the main points (legs at current odds, kicked-off legs dropped, 404 if not visible, switch respected): `API_CONTRACT.md:388-410`, `ux/ACCEPTANCE.md:557-585`. The UX placeholder card's "You can copy this from kickoff" line (`FLOWS.md:693`) depends on D-3 |
| D-10 | Prizes | Consistent: title per rank, trophy on profile, no balance (`API_CONTRACT.md:214, 529-530`, `ux/ACCEPTANCE.md:477-484`, PRD). UX gives every tied member the prize (`FLOWS.md:775`); the contract's close job does the same (`:527-529`) |
| D-11 | Standing test command | PLAN names `bash tools/jvm-check/run.sh`; the workflow runs Gradle tests (A-3) |

## 6. Before phase 1 starts

1. M-1 fixed (one line) before or immediately after merging the model branch; until then the owner
   should dispatch the data check from `main` only.
2. Owner decisions D-1 to D-4.
3. B-1 to B-3 corrected in the next migration, with the hostile queries of section 4 added to the
   backend smoke test so they stay fixed.
4. A-1 and A-2 addressed in the change that introduces signing.
