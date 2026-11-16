# Phase 1, round 1: review of the backend changes and of the signing workflow

QA and Security agent, 16 Nov 2026. Reviewed `main` at `611621b` (backend changes `4c487b4..HEAD`: commits
`cedb448`, `1922288`, `8ab30d9`, `1b74d97`, `18099bd`, `f3a1680`). Written to the project manager.

**No secret was found.** A pattern scan over every tracked file (key formats, private-key headers, long base64
lines, 32-character hex strings) found nothing; the hex hits are Room's schema hash and bookmaker event ids in
`OddsApiParsingTest.kt`, as in phase 0. No keystore file is tracked.

## Verdict

**Backend: sound for phase 1 to build on, with five medium items to fix before `place_bet`, `join_tournament` and
the close job are written.** Phase 0 findings B-1, B-2, B-3 and B-4 are fixed and I could not break them. Nothing
high. The medium items are all things the schema does not yet say, not holes a client can reach today: no client
can write anything it should not (section 4). **Signing workflow: works, but fix two things before friends get
builds** (section 7).

## 1. What was run

Local PostgreSQL 16 (`/usr/lib/postgresql/16/bin`, run as `postgres`, socket under `/tmp/qa2-scratch`, scripts in
`/tmp/qa2-scratch/q`, not committed). Loaded `00_local_supabase_stub.sql` and `0001_init.sql` with
`ON_ERROR_STOP`: no error. Then:

| Run | Observed |
|---|---|
| `01_rls_smoke.sql` | `ALL CHECKS PASSED: 86 checks` |
| `02_decisions_15nov.sql` | `RESULT: passed 73, failed 0` |

My own queries used a second world built by hand as superuser: tournament **Main** (creator Alice, members Bob,
Carol), tournament **Other** (creator Bob, members Alice, Xavier), fixtures started / +2 days / +5 days /
postponed with a past kickoff / +3 hours, six bets by Alice and one by Bob, a feed share of two of Alice's bets.
Each attack ran as `authenticated` with `request.jwt.claim.sub` set to Bob (member), Xavier (not a member of Main),
as `anon`, and as `service_role`, inside a transaction that was rolled back. Test-time kickoffs were moved by
updating `fixtures` in the same transaction; no real clock crossed a kickoff except in F-7.

## 2. Held (could not break)

- **Hidden stake (B-1).** One query hashes every table and view Bob can SELECT (via `query_to_xml`) plus
  `get_leaderboard` and `get_visible_bets`. Alice's open bet with legs on future matches, stake 100 versus 400:
  identical hashes for Bob (`cb436e90...`, `c47f2ec2...`, `4723c4bf...` in both worlds); the control, run as
  Alice, differs. Leaderboard: Alice 750 = 1000 - 250 (only the started bet); `open_bets` 4.
- **Per-leg reveal (B-2).** Bob reads only the started leg of Alice's three-leg bet (`bet_legs` 1 row, `bets` 0
  rows, `settlements` 0, `shares` 1 row for the partly revealed bet only). `get_visible_bets` gives stake 250,
  `legs_total` 3, `legs_hidden` 2, odds, payout and `placed_at` null. With the first kickoff exactly `now()` the
  bet appears and 100 leaves Alice's board; with both kickoffs started Bob reads the bet row, odds 12.5 and the
  full summary. Combined odds are not derivable: they appear in no readable column until the last kickoff.
  A bet that settles lost while a leg is still hidden shows status `lost` and no payout; the hidden leg stays hidden.
- **Postponed.** Single-leg bet on a postponed fixture with a past kickoff: 0 legs visible, not in
  `get_visible_bets`, stake still off the board (750 with 4 open bets).
- **cancel_bet.** Someone else's bet and an unknown id both raise `NOT_FOUND`. Started bet and settled bet raise
  `BET_LOCKED`. Two calls in a row: one `stake_refund` row, second call reports `already_cancelled = t`. Two
  sessions racing (one holds the member lock for 4 s): `f` and `t`, one refund row. A pre-inserted refund with the
  same key is rejected by `ledger_entries_idempotency_key_key`. A cancelled bet is `none` to others and the
  leaderboard stays at 750. `anon` and `service_role` cannot use it (permission denied / `NOT_SIGNED_IN`).
- **Append-only (B-3).** As `service_role`: UPDATE, DELETE and TRUNCATE of `ledger_entries`, UPDATE and DELETE of
  `settlements` and `corrections` all raise. `TRUNCATE corrections` and `TRUNCATE settlements CASCADE` fail
  because the ledger references them and its truncate trigger fires (so this holds by the foreign key, not by a
  trigger on those two tables; keep the key). `DELETE FROM tournaments` fails ("a tournament bet is never
  deleted"): a tournament can never be deleted. `SET session_replication_role = replica` is refused to `service_role`
  (permission denied). Owner or superuser could still disable triggers; untested on Supabase.
- **Writes by clients.** `information_schema` shows `authenticated` can write only: `assistant_profiles` DELETE,
  `blocks` DELETE and INSERT(blocker_id, blocked_id), and UPDATE of six `assistant_settings` columns, two
  `profile_settings` columns, `profiles.display_name` and `avatar_id`. `anon` has no write grant. Fourteen
  write attempts as Bob (bets, ledger, members, creator, fixtures, corrections, reports, shares, deleted_at, id,
  terms timestamps, `erase_user`) all gave "permission denied", except the allowed ones. Bob cannot read others'
  `profile_settings`, `assistant_*`, `invites`, `admins`.
- **No creator.** After deleting Alice (creator of Main), Bob and Carol are not creators of Main
  (`private.is_creator` false; Bob is of Other). No client can UPDATE `tournaments` or INSERT `tournament_members`.
  Re-issuing Alice's id fails (`profiles_pkey`), so the dead creator id cannot be taken over. `tournaments.creator_id`
  keeps the old id (it is not set null because the profile row stays).
- **Deletion keeps what it must.** Deleting the `auth.users` row fires the trigger. Checksums of the ledger,
  tournament bets, legs and memberships are identical before and after. Practice bet, shares, blocks (both
  directions), reports by and about her, assistant settings and learned profile, trophies, switches are gone.
  Profile is `Deleted user`, avatar 1. A user never in a tournament is removed completely.
- **B-4 fixed.** `private.is_blocked_with(other)` takes one id and returned false for a pair Bob is not in.

## 3. Findings

| Id | Rating | Finding |
|---|---|---|
| F-1 | Medium | **A feed share carries a tournament bet to people who are not in that tournament.** Run: Xavier is in Other with Alice, not in Main. Alice shared her Main bet to the feed. Xavier reads `bet_legs` (the started leg), `shares`, and `get_visible_bets` (stake 250, 3 legs, 2 hidden) for a bet of a tournament he cannot see (`tournaments` 0 rows). Cause: the audience test in `private.bet_visibility` accepts "feed share and shares any tournament with the sharer" for tournament bets too (`0001_init.sql:621-648`). It is the same leg-by-leg rule, so no hidden leg leaks, but an invite-only tournament's bets reach outsiders. Fix: for a bet with `tournament_id` not null, require `private.is_member(b.tournament_id)` and ignore the feed share; feed shares then matter only for practice bets. Add a test. Owner question if S1 meant otherwise |
| F-2 | Medium | **"Started" is not permanent.** `leg_started` (`:594-610`) is recomputed from the fixture's current `kickoff_at` and `status`. Run: with Alice's bet revealed and her stake off the board, setting that fixture's kickoff 30 minutes later returned Alice to 1000, `open_bets` 5, legs unreadable by Bob, and the bet is cancellable again. Same for a fixture the feed flips to `postponed` or `cancelled` after its kickoff time (postponed-with-past-kickoff stays hidden and cancellable, run above). On free data with slow refresh a delayed or wrong feed update is likely. Information shown to others cannot be taken back, and T4 says the bet locks at kickoff by server time. Fix: latch it. A trigger on `fixtures` that refuses to move `kickoff_at` later, or to set `postponed`/`cancelled`, once the old time has passed (a human correction goes through service code that records it), or a `bet_legs.started_at` set once by the same trigger and used by `leg_started` |
| F-3 | Medium | **`cancel_bet` ignores the tournament's state.** Run: tournament closed with `final_balance` 750 for Alice; `cancel_bet` on her unstarted bet succeeded and refunded 50. Her ledger no longer matches the frozen final balance and rank. Reachable whenever a bet is placed before `ends_at` on a match after it. `cancel_bet` (`:889-935`) checks owner, status and kickoff only. Fix: refuse when `tournaments.status = 'closed'` or `now() >= ends_at`, and decide in the close job what happens to unstarted bets (settle them void and refund, then freeze) |
| F-4 | Medium | **Invite codes of a deleted creator stay valid.** After `erase_user` the creator's row in `invites` is untouched (`revoked_at` null, no expiry, no use limit). The decision is "no new invites"; once `join_tournament` exists it will accept the old code unless it checks. `erase_user` (`:746-768`) does not touch `invites`. Fix: in `erase_user` set `revoked_at = now()` on invites created by the user (invites are not append-only), and have `join_tournament` also refuse when the creator is deleted. Add a test |
| F-5 | Medium | **Cancel can succeed after kickoff.** `now()` is the transaction start, and `leg_started` is `stable`. Run: transaction opened, 4 s pause, kickoff 2 s after the start; `cancel_bet` returned `cancelled`, refund 30, at 4 s. With a request that waits on the member lock (taken by `place_bet`, by design) the window is the wait time. Fix: use `clock_timestamp()` in `leg_started` for the cancel check (make a volatile variant for `cancel_bet`; keep the stable one for policies), and re-check after taking the lock |
| F-6 | Low | **A correction on a bet others cannot see is readable by every member.** Run: a `corrections` row (written as service) for Alice's hidden bet: Bob reads `bet_id`, `balance_change` 100 and the reason, while the bet is invisible. `corrections_read_members` (`:1208`) tests membership only. Needs a server bug to happen (T7 corrects settled bets, which have started), but it would reveal a hidden stake. Fix: add `private.can_see_bet(bet_id)` to the policy, or a trigger refusing corrections on bets with `bet_started` false |
| F-7 | Low | **Personal data left after deletion**, none required by the decisions: `api_spend_log.user_id` (assistant usage, one row kept; the profile row stays so `on delete set null` never fires, `:223`), `profiles.created_at` (sign-up time) and exact `deleted_at`, `invites.created_by`, and `reports.content_snapshot` of someone else's report about her share when `reported_user_id` is null (snapshot with her display name remained). Fix: in `erase_user` null `api_spend_log.user_id`, set `created_at` to `deleted_at`, null `invites.created_by`, and either delete reports that reference her shares or scrub the snapshot. `tournament_members.role = 'creator'`, `joined_at` and `corrections.actor_id` also stay by design |
| F-8 | Low | **Kept rows can be linked back to a person by a member who saw the id before.** The anonymised row keeps the same uuid; `get_leaderboard`, `get_visible_bets` and `tournament_members` all return it. Bob, who saw Alice's `user_id` earlier (cached by the app, or from a screenshot of a response), can match it. This is backend open question 4. Accept it for A3 (names and sign-in gone), or fix by never returning `user_id` to members for deleted users (return a per-tournament pseudonym) |
| F-9 | Low | **A live user can name himself "Deleted  user"** (two spaces) or with a look-alike letter; the check (`:71`) compares the exact trimmed string. Run: accepted, `is_deleted` false. Cosmetic impersonation of a placeholder. Fix: compare after collapsing whitespace and stripping non-letters, or reject names containing "deleted" |
| F-10 | Low | **Repeated `cancel_bet` reports the refund again.** The second call returns `refunded = 50` with `already_cancelled = t` (`:928`); the ledger has one row. The app may show "refunded" twice. Fix: return 0 when `v_already` |
| F-11 | Low | **Row ids still show hidden activity** (phase 0 B-5, not fixed). Bob saw bet legs with ids 1 and 7: five legs of hidden bets lie between; his own ledger ids were 2, 4, 10. Gap sizes show how many legs and ledger rows others wrote, across all tournaments. Fix: do not return `id` columns to clients (use `(bet_id, leg_no)`); the API contract can do that |
| F-12 | Low | **A leg voided early is revealed before its kickoff.** `leg_started` is true for any result other than pending. Run: cancelled fixture five days ahead, leg voided: Bob reads that leg and the bet becomes locked and its stake leaves the board. No secret (the match is void) but the owner can no longer cancel. Accept or exclude `void` when the fixture has not kicked off |
| F-13 | Low | **Refund rows are not tied to a cancelled bet.** The ledger check only needs `amount > 0` and a bet id (`:451-460`). Run: a `stake_refund` of 500 on a live bet with stake 250 was accepted. Server code only, but one wrong call pays money. Fix: a trigger that allows `stake_refund` only for a cancelled bet and only up to its stake, once |
| F-14 | Low | **No rule that a bet has at least one leg.** A bet row with no legs is "not started" for ever (`n.started = 0`): stake hidden, cancellable always. `place_bet` must insert both in one transaction; a deferred check would enforce it |

Decided leaks, recorded so nobody calls them bugs: `open_bets` shows when a member placed or cancelled a bet; the
stake and number of legs are known from the first kickoff; leg order (`leg_no`) and `price_group` of visible legs.

## 4. Questions asked in the brief, answered

- *Learn anything about a not-yet-started leg?* Not through `bet_legs`, `bets`, `get_visible_bets`, `shares`,
  `settlements`, the ledger (own rows only), the leaderboard, counts or before/after comparison (section 2), except
  F-1 for non-members of the tournament only after kickoff, F-6 (needs a server bug), F-11 (counts of hidden legs).
  Combined odds and payout: not derivable before the last kickoff.
- *Hidden stakes?* Not recoverable by Bob from any view (hash test); F-6, F-11 are the only weak signals.
- *cancel_bet?* Held for others' bets, after kickoff, twice, settled, race; weak on F-3 and F-5.
- *Deletion?* No role can UPDATE or DELETE ledger or corrections; F-7, F-8 are what remains.
- *No creator?* Nobody gains creator powers; old invites survive (F-4).
- *Writable by clients that should not be?* Nothing found.

## 5. What this leaves untested

Plain PostgreSQL with a stub is not Supabase. Untested: real JWTs, `auth.uid()` from PostgREST, which schemas the
API exposes (`private` must not be exposed; its helpers are executable by `authenticated`, so `bet_visibility(id)`
would be an oracle for anyone holding an id), real default grants, whether triggers on `auth.users` are allowed and
fire when deleted from the dashboard, the `postgres` role's ability to disable triggers, `service_role` privileges
there (it holds TRUNCATE and UPDATE on `bets` and `bet_legs`: server code can rewrite a placed bet, nothing stops it),
realtime and its row filtering. Functions that do not exist yet (`place_bet`, settle, close, share, copy, correct,
report, join) are unreviewed. Two real sessions raced once; no load.

## 6. Fix list for the Backend agent, in order

F-1, F-2, F-3, F-4, F-5, then F-6, F-13, F-10, F-7, F-11, F-9. Each needs a check in `02` or a new `03` test file that
fails on the current migration. Owner questions: F-1 (should a feed share ever leave the tournament?), F-8.

## 7. Signing workflow review

Read: `.github/workflows/android.yml` (commit `1797c3c`), `app/build.gradle.kts:19-31`, `.gitignore`. Not run:
I cannot trigger Actions. The handover records run 43854216367 green with the expected certificate fingerprint.

**Could the keystore leak?**

- **Logs: no path found.** The secret is passed as an environment variable of the one step only
  (`android.yml:66-67`), not on a command line; the default `bash -e` shell does not echo commands. The decoded
  file goes to `$RUNNER_TEMP`, mode 600 (70-72). The log shows only `keytool -list -v | grep SHA256` (public
  fingerprint) and the `apksigner` fingerprint (95). The keystore password is the well-known "android" on a
  command line (75), which is harmless for a debug key. A `base64 --decode` failure stops the step.
- **Artifacts: no.** Uploaded: the signed APK (public certificate only) and test reports. The keystore is outside
  the workspace, so it is in neither. `DEBUG_KEYSTORE_FILE` (a path) is exported to later steps, including the test
  JVM; its content is not.
- **Pull requests from forks: no.** GitHub withholds secrets from them; the workflow falls back (below).
- **Branches and same-repository pull requests: yes, by design.** `on: push` and `pull_request` have no branch
  filter, and a run uses the workflow file of the pushed commit. Anyone who can push a branch (the owner, every agent) can
  add a step that prints the secret in a form GitHub does not mask (masking matches the exact value; a re-encoding
  such as `base64 | rev` is not matched; general knowledge, not tested) and read it from the log. The same holds for
  any Gradle plugin, KSP processor or dependency that runs during the build, and for the two third-party actions that
  run in this job (`android-actions/setup-android@v3`, `gradle/actions/setup-gradle@v4`, both still pinned by tag:
  phase 0 A-1 is open, and `setup-gradle` has a post step that runs after the keystore is on disk).
  What a thief gains: the ability to sign an APK that installs over the owner's and friends' copies and reads their
  app data. A condition such as `if: github.ref == 'refs/heads/main'` stops accidents, not a pusher who edits it.

**Is the fallback safe when the secret is absent?** Safe for the secret: `[ -n "$DEBUG_KEYSTORE_BASE64" ]` is false,
`DEBUG_KEYSTORE_FILE` is never set, and `build.gradle.kts:23-24` keeps Gradle's own throwaway debug key. **Not safe
for the owner's data**: the run stays green with only a warning (77), and that APK cannot be installed over the
existing app, so a friend or the owner who uninstalls first loses the on-device v1.3 data (HANDOVER section 8).
The same happens silently if `DEBUG_KEYSTORE_FILE` points to a missing file (the `exists()` test falls through).

**Changes I recommend (not made):**

1. Fail instead of warn on `main`: if the secret is empty and the ref is `main`, `exit 1`.
2. After the build, compare the printed certificate fingerprint with the expected one
   (`06f8981a60180246d7e7a2d394261889b2890d2578f665e84606a263a49ddbb7`, public, from the handover) and fail on a
   mismatch, on `main` and on branches that publish an APK.
3. Move the secret into a GitHub environment (for example `signing`) limited to `main`, with `main` protected
   so changes need a pull request; then run the signing step in a job that only `main` can start. Whether the free
   plan supports environment branch rules on a private repository was not verified.
4. Delete the keystore in a last `if: always()` step (`rm -f "$RUNNER_TEMP/debug.keystore"`) so post steps of
   third-party actions cannot read it, and pin `setup-android` and `setup-gradle` to full commit hashes (A-1).
5. In `build.gradle.kts`, fail the build when `DEBUG_KEYSTORE_FILE` is set but the file is missing.
6. Use a dedicated app signing key before the first friend install, not the Android Studio debug key (shared by every
   debug app on the owner's PC, kept in clear in `~/.android`, password public). The PRD already says a public release needs
   a release key; changing keys later means one uninstall for everyone, so decide before friends install.
7. Add `*.keystore`, `*.jks`, `.env*` to `.gitignore` (still missing; `git ls-files` shows no such file tracked).
8. The `release` build type is signed with the debug config (`build.gradle.kts:35`); fine while CI builds only debug,
   change it with item 6.
9. Remove the double trigger (push and pull request both build, phase 0 A-4) so a branch uses the secret once.
