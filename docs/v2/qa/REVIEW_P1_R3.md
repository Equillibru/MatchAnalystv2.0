# Phase 1, round 3: review of the built backend, app, server job and workflows

QA and Security agent, 17 Nov 2026. Written to the project manager. Reviewed `main` at `196af17` (confirmed equal to
`git ls-remote origin main` before reading and again before writing).

**No secret was found.** A pattern scan over every tracked file (JWT-shaped strings, `sb_secret_`, a service-role
assignment, a database URL with a password) matched only the documentation that describes those patterns
(`BASELINE_AUDIT.md`, `TEST_PLAN.md`, `scan-apk.sh`). No keystore file is tracked. Nothing to report by path and line.

## Verdict

**Backend: sound; I could not make a client take money, read a hidden stake, or spend twice.** One medium bug in
how a leg's line is stored (M-1) and a few low items. **App: sign-in and the public config are clean; two phase 1
checks fail on the code as written** (session fallback, image URLs) and the v1.3 provider keys are still in the app.
**Server job and workflows: the job itself handles secrets well, but the secrets are still reachable by anyone who can
push a branch (H-1), and nothing runs settlement (H-2).** Do not give builds to friends or put real tournaments on
this until H-1 and H-2 are decided.

## 1. What was run and what was only read

Run (local PostgreSQL 16, own cluster in `/tmp/qa3-scratch`, port 54330, scripts not committed):

| Run | Result |
|---|---|
| `0001_init.sql` + `0002_fix_private_usage.sql` loaded after `00_local_supabase_stub.sql`, then the 7 SQL test files under `backend/supabase/tests/` | all pass: 86, 73, 34, 58, 62, 57, 51 checks (421), no error |
| My hostile queries as role `authenticated` (files `a1.sql`, `a2.sql`, `p4.sql`, `p5.sql`): odd lines, 5 legs at odds 300, NaN and Infinity stakes, stake above balance, expected-odds mismatch, malformed legs, `select *` on `ledger_entries` and `bet_legs`, function privileges, schema usage, joins with wrong codes | results in sections 2 and 3 |
| Two simultaneous `place_bet` calls from one user with a balance for one (`race.sh`) | one placed, the other `INSUFFICIENT_BALANCE`, balance 0: no double spend |
| Hidden stake probe: user A stakes 100 then 400 on a future match; user B queries every granted column and function | B's view hash is identical in both cases; the control (a visible bet) differs |
| `python3 -B -I model/server/test_server.py` and `test_identity.py` | 0 failed each |
| `--dry-run`, `--plan-only`, repair without confirm (inside those tests) | exit codes as designed |

Read only, not run: both `.github/workflows/*.yml`, `deploy/apply.sh`, every Android file named below, `jobs.py`,
`identity.py`, `governor.py`, `store.py`, `providers.py`. A repair-with-a-bet probe I wrote against
`test_identity.py` failed 3 assertions; it was an adapted copy and I did not isolate whether the failure is my
script or the code, so L-5 below is a reading, not a result.

**Not tested, and what that leaves open.** Plain PostgreSQL with a stub is not Supabase: PostgREST, the real `auth`
schema, the real role setup, "exposed schemas" settings and the dashboard are not in play. The live REST probe of the
project was blocked by the agent proxy (403 on CONNECT); I did not work around it. Section 6 gives three read-only
commands for the PM or owner. The SVG decoder inside Coil, GitHub Actions behaviour, and any real APK were not tested
(none could be built here).

## 2. Findings, ranked

### HIGH

**H-1. Every repository secret is readable by anyone who can push a branch.**
Evidence (read): `model-job.yml` guards its `live`, `backfill`, `audit` and `repair` jobs with
`if: github.ref == 'refs/heads/main'`, and `deploy-db.yml` and `data-check.yml` do the same. That condition lives
inside the workflow file, and a run uses the file from the pushed commit, so a branch that deletes the `if` and adds
`env | base64 | rev` runs with the secrets (same mechanism as R1 section 7, general knowledge, not tested). Since R1
the stakes changed: the secrets are now `SUPABASE_SERVICE_ROLE_KEY` (full read and write, bypasses every rule tested
above), `SUPABASE_DB_URL` (can drop schemas; `apply.sh` has a reset path) and the two provider keys. `android.yml` is
still on `push` and `pull_request` with no branch filter and prints the SHA-1 and SHA-256 of the key.
Impact: whoever has push access, including every agent token, can read the service-role key.
Fix, in order of effort: (1) put all four production secrets in a GitHub Environment named `production` whose
deployment branches are limited to `main`, and give the jobs `environment: production`; (2) protect `main` so changes
need a pull request; (3) rotate the service-role key and the DB password after (1) is in place, because they have been
available to branch workflows since they were added. If the free plan cannot restrict environment branches on a private
repository (not verified), the fallback is a separate repository for the scheduled job that only the owner can push to.

**H-2. Nothing calls `settle_bets` or `close_due_tournaments`.**
Evidence (read): both are granted to `service_role` only (`0001_init.sql:1930-1933`). A search of every `.py`, `.yml`,
`.sql` and `.md` outside `tests/` finds the names only in the migration and in `HANDOFF.md`, which says no `pg_cron`
is created and "scheduling stays in GitHub Actions". The job (`jobs.py`) calls the RPC `settle_fixture` and nothing
else. So bets on finished matches settle only if some code calls `settle_fixture` per fixture, and tournaments never
close, so no trophies, no final standings and no payout of the leaderboard result.
Fix: add `settle_bets` and `close_due_tournaments` as the last two calls of `results` and `all` modes, in the existing
8-per-day schedule (no extra Actions minutes), and add a test that a finished fixture with a bet ends `settled`.
If the PM intends to do it with `pg_cron`, say so in `HANDOFF.md`: it is the stated alternative in `FREE_TIER.md` and
needs the extension enabled, which the handoff says is not.

### MEDIUM

**M-1. A leg's line is priced unrounded but stored rounded, so a bet can settle differently from how it was priced.**
Evidence (ran): `place_bet` with `total_goals over line 1.96` priced at 2.3750 (probability 0.4, that is "two goals
or more"), and the stored leg has `line = 2.0`, `odds_at_placement 2.3750`, `probability_at_placement 0.4`.
`bet_legs.line` is `numeric(4,1)` (`0001_init.sql:506`), and `leg_wins` settles `over` as `hg + ag > p_line`
(`:1353`), so `over 2.0` needs three goals. The player was shown and charged for the two-goal price. The same for
`under 2.96` (priced as "three or fewer", stored 3.0, settles as "two or fewer"). It can only hurt the player in the
cases I found, but it makes a settled result disagree with the price shown, and the dedupe key at `:1449` uses the
unrounded text, so `over 1.96` and `over 2.0` count as different legs.
Fix: in `price_legs` reject any total_goals line that is not a multiple of 0.5 (`(v_line * 2) <> floor(v_line * 2)`)
with `INVALID_REQUEST`, which is what the grid knows (`:259`, lines 0.5 to 4.5). Add a test for 1.96, 2.04 and 2.0.

**M-2. The session token silently falls back to plain storage.**
Evidence (read): `v2/SessionStore.kt:19-21` catches any exception from the encrypted store and uses
`getSharedPreferences("v2_session_plain", MODE_PRIVATE)`. Test plan 1-11 says "fails closed, no plain-text fallback".
It fails as written. Private mode and `allowBackup=false` (`AndroidManifest.xml`) limit the exposure to a rooted
device, so I rate it medium, not high.
Fix: on failure keep the session in memory only and ask the user to sign in again; never write the token to plain prefs.
(The v1.3 `EncryptedSettingsStore.kt` has the same fallback for the provider keys, see M-4.)

**M-3. The app loads whatever image URL the server stores, over http or https, with SVG decoding on.**
Evidence (read): `SupabaseApi.imageUrl()` accepts `http` and `https`; `Rd.kt` `TeamBadge` passes it straight to Coil
`SubcomposeAsyncImage`; `BetAnalystApp.kt` builds the loader with `SvgDecoder` and a 50 MB disk cache. On the server
side `jobs.py:73-90` stores the `crest` URL from football-data.org without checking scheme or host. Test plan 1-12
(a) to (c) therefore cannot pass. Risk is bounded: the row comes from a provider the job trusts and writes are
service-role only, so today this is a tracking-pixel and parser-exposure risk, not a client-reachable one. It becomes
real if the provider is compromised or a different image source is added.
Fix: in the app accept only `https` and a hostname allowlist (exact hosts, written in code); in `jobs.py` store only
URLs that pass the same test; keep `SvgDecoder` only if the allowed host serves SVG (football-data crests do), and say
so. Add the unit tests from 1-12(b).

**M-4. The v1.3 provider-key code is still in the app.**
Evidence (read): it can ask the user for and store keys, and it still calls the providers directly.

| Site | What |
|---|---|
| `core/Contracts.kt:62-63` | `ApiKeys` model |
| `data/EncryptedSettingsStore.kt` | stores `anthropic`, `footballData`, `apiFootball`, `oddsApi`; plain-prefs fallback (same flaw as M-2) |
| `ui/settings/SettingsScreen.kt`, `SettingsViewModel.kt` | key entry screens |
| `data/remote/ApiFootballClient.kt:113` | `x-apisports-key` header |
| `data/remote/FootballDataOrgClient.kt:66` | `X-Auth-Token` header |
| `data/remote/OddsApiClient.kt:64` | `apiKey` query parameter |
| `ai/ClaudeAnalyst.kt:428`, `:480` | Anthropic request headers |
| `work/ScanDiagnostics.kt`, `ui/scan/ScanViewModel.kt` | read the key store |
| `app/build.gradle.kts:69` | `okhttp.logging` dependency, unused (nothing in `v2/` logs, `SupabaseApi.kt` has no logging) |

These hold no key (users type their own), so the "no key in the built app" scan passes, but the scan in
`scan-apk.sh` also looks for the provider host names and header names, and it will fail on this code. Decision for
the PM: either remove the v1.3 screens and clients in phase 1 (the intended end state, see the threat model) or put
an explicit allowlist into the scan with a removal date. Removing `okhttp-logging` is free.

**M-5. Signing workflow: R1 items 1, 2, 3, 4, 5, 6, 8 and 9 are still open; item 7 is done.**
Evidence (read, `android.yml` at `a952bf3`): still `on: push` and `pull_request`; action versions still pinned by tag;
the run stays green with only a warning when the secret is missing (the APK then cannot install over the existing
one); no fingerprint comparison step (it only prints SHA-1 and SHA-256); the secret is in repository secrets, not
an environment; the release build type is signed with the debug config (`build.gradle.kts`), which is deliberate
for now. H-1 is the same problem seen from the secrets side. Fix: R1 section 7 recommendations 1 to 3 (fail on `main`,
compare fingerprint to `06f8981a...ddbb7`, environment limited to `main`), plus pin actions by commit SHA.

### LOW

**L-1. Five legs at the odds cap overflow with a raw database error.** Ran: `place_bet` with 5 legs each at odds 300
(cap 500 applies to the product, but `uncapped_odds` is `numeric(14,4)`) fails with `numeric field overflow`, not a
coded error. Nothing is placed and nothing leaks; the client just sees a generic failure. Fix: cap `uncapped_odds`
(`least(v_uncapped, 1e9)`) before the insert, or raise `TOO_MANY_LEGS`.

**L-2. `over 4.5` and higher returns `CONTRADICTORY_LEGS`; `under 5.5` is priced at 1.01.** Ran (my test world, grid
truncated at the model's tail): the first because the grid has probability zero, the second because probability is 1
and the floor is 1.01. Harmless in play money but the first error code is misleading. Fix: restrict lines to the
grid (see M-1) so both become `INVALID_REQUEST`.

**L-3. Client-readable columns that look like ids** (F-8, F-11 leftovers). Ran: the column list for `authenticated`
still includes `ledger_entries.settlement_id`, `correction_id`, `idempotency_key`, and `id` on `bets`, `fixtures`,
`tournaments`, `profiles`, `shares` and others. Handoff says F-8 and F-11 are accepted for these. I could not use any
of them to read another user's data (the hidden-stake probe showed no difference), so this is information only.
`idempotency_key` of one's own ledger rows is the only one worth hiding; revoke it if the app does not read it.

**L-4. Client-callable functions are as intended.** Ran, privileges for anon, authenticated and service_role:
`anon` can execute none. `authenticated` can execute `place_bet`, `cancel_bet`, `join_tournament`, `price_builder`,
`get_leaderboard`, `get_visible_bets`, `odds_are_fresh`. `settle_*`, `close_*`, `erase_user` are service-role only.
Every function is `SECURITY DEFINER`; the `private` schema has usage for `authenticated` only (that is the 0002
fix) and the helper functions there are executable by `authenticated`, which is needed because policies call them.
Remaining dependency for the PM: `private` must stay out of the API's exposed schemas (section 6).

**L-5. Repair guard only covers one phase (read).** `identity.py` `plan_repair` skips deleting derived data for a
fixture with bets (`_has_bets`), but re-pointing a fixture's teams and detaching an Odds event are applied
regardless. That changes the fixture a bet is attached to without touching the bet. `repair` needs
`--confirm=repair` and is main-only, so it is deliberate and gated; I only note it. Fix: refuse (or list as
"manual") any re-point or detach on a fixture with bets, and test it.

**L-6. Schedule cost is close to the free Actions allowance (read, not measured).** `model-job.yml` has two crons: 8
runs a day (`10 2,5,...,23`) running step `all`, and an hourly `40 * * * *` running step `results`
(`STEP: ... github.event.schedule == '40 * * * *' && 'results' || 'all'`). That is 32 runs a day, about 960 a month.
Each live run also runs both python test files before the job. Billing rounds each job up to a whole minute, so at
1 to 2 minutes a run this is roughly 1,000 to 2,000 minutes against 2,000 free a month on a private repository (plan
not verified), shared with `android.yml` builds. Fix: measure the real duration of the last 10 runs; if the average is
over 1.5 minutes, drop the hourly cron to every 2 hours or run it only 12:00 to 23:00 UTC (`40 12-23 * * *`), and drop
the test step from the hourly run. The Odds governor (`governor.py`: reserve 60, cost 2 per call) keeps to
500 credits a month by its logic and tests; not run against the live API.

**L-7. Log hygiene is good (read; tests ran).** `util.py` redacts secrets and the `apiKey` parameter,
`real_get` hides URLs on error, `run.py` prints names only for missing variables, and the test "live mode without
Supabase variables refuses to start and prints names only" passes. The Odds key travels as a URL parameter by the
provider's design; no place logs the URL.

## 3. Backend checks that found nothing (so they are not repeated next round)

| Check | Result (ran unless stated) |
|---|---|
| Price manipulation: client-supplied odds | `place_bet` takes only `expected_odds`; a different value gives `ODDS_CHANGED` with the real price |
| Stake: NaN, Infinity, zero, negative | `INVALID_STAKE` each |
| Stake above balance | `INSUFFICIENT_BALANCE` with balance in the detail |
| Odds cap | 5 legs at 300 hits the numeric limit (L-1); the 500 cap applies below that |
| Idempotency: same `client_request_id` twice | returns the first bet (covered by the test files) |
| Double spend, two sessions at once | blocked by the member lock; second gets `INSUFFICIENT_BALANCE` |
| Hidden stakes and legs of a future match | no difference visible to another member (hash probe) |
| Direct table reads | `select *` on `ledger_entries` and `bet_legs`: permission denied (column grants hold) |
| Wrong or reused invite code | `INVITE_NOT_FOUND`; joining twice is `already_member: true`, no second balance |
| Settlement and void rules, close, trophies | the 7 test files cover them and pass; I also read `settle_legs`, `settle_bet`, `close_tournament` and found no path where one lost leg does not lose the bet |
| `0002` trigger functions | `SECURITY DEFINER`, `search_path ''`, execute revoked from clients; test files pass |

## 4. App checks that found nothing

Read: `V2Config.kt` holds the backend URL, the public key and the Google client id only. `GoogleSignIn.kt` uses a
random nonce hashed for the request (read, not run on a device). `SupabaseApi.kt` has no logging and builds `https`
URLs only. `AndroidManifest.xml`: `allowBackup=false`, one exported `MainActivity`, no intent filters for deep links,
no `res/xml` backup rules (not needed while backup is off, but 1-11 mentions `dataExtractionRules`; add them for
Android 12 and later if the owner turns backup on). `MyModel.kt` states it sends nothing and `MyModelController` only
calls read methods of `SupabaseApi` (`finishedFixtures`, `marketOdds`) and keeps its feed in local prefs; I found no
write call. Themes: not read in this round.

## 5. Phase 1 gate: status from this review

| Gate item | Status |
|---|---|
| Two phones show identical shared probabilities | Backend side: not run as a two-token comparison (TEST_PLAN 1-2); I did not find per-user data in the forecast tables when reading the schema. Phone side: not run, needs two devices (TEST_PLAN 1-1, 1-2) |
| No key found in the built app | Code side: no key found; v1.3 key screens remain (M-4); the APK scan has not run on a real APK |

## 6. Commands for the PM to run (read only, I could not reach the project)

Replace the two values with the project URL and the public (anon) key; never use the service-role key here.

```
curl -s -o /dev/null -w "%{http_code}\n" "$URL/rest/v1/ledger_entries?select=*" -H "apikey: $ANON" -H "Authorization: Bearer $ANON"
curl -s "$URL/rest/v1/" -H "apikey: $ANON" -H "Accept-Profile: private" | head -c 300
curl -s -o /dev/null -w "%{http_code}\n" -X POST "$URL/rest/v1/rpc/settle_bets" -H "apikey: $ANON" -H "Authorization: Bearer $ANON" -H "Content-Type: application/json" -d '{}'
```

Expected: the first is 401 or 403 (or an empty list), the second an error saying the schema is not exposed, the third
401, 403 or 404. Any 200 with data is a HIGH finding; report only the status code, not the body.

## 7. Next actions, in order

1. H-1: environment `production` limited to `main`, protect `main`, then rotate the service-role key and DB password.
2. H-2: call `settle_bets` and `close_due_tournaments` from `results` and `all` modes, with a test.
3. M-1: reject lines that are not multiples of 0.5, with tests.
4. M-2, M-3, M-4: session fail-closed, image allowlist on both sides, remove or allowlist the v1.3 key code.
5. M-5 and the low items as capacity allows.
