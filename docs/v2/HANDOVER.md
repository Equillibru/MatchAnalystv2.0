# Bet Analyst v2 — handover

Written 16 Nov 2026 by the project-manager agent, at the owner's request, so that another AI agent
can pick the work up without the original conversation. Keep it current: update the "State" and
"Next steps" sections whenever a phase gate passes or a decision changes.

## 1. What this project is

Bet Analyst is the owner's Android app (Kotlin, Jetpack Compose, package `com.rk.betanalyst`) for a
football betting game played with virtual money. Version 1.3, the baseline in this repository, is
single-user and runs entirely on the phone with provider keys the user types in. Version 2 turns it
into a small multi-user service for a group of friends: one shared prediction model on a server,
invite-only tournaments with server-kept balances, a bet builder, sharing and copying of bets, and
an assistant that personalises what is shown without changing probabilities.

The owner is not a professional developer. He builds in Android Studio on Windows, uses GitHub
through the website, and wants plain-language reports and exact click-by-click steps for anything
he must do. He asked for a "cynical principal architect and technical PM": say what will not work,
do not over-engineer, do not over-simplify.

## 2. Where everything is

| Thing | Location |
| --- | --- |
| Code and documents | GitHub `Equillibru/BetAnalyst`, branch `main` |
| Requirements and decisions | `docs/v2/PRD.md` (the copy agents work from) |
| Phases, folders, rules, PM backlog | `docs/v2/PLAN.md` |
| Phase 0 deliverables | `docs/v2/ux/`, `mobile/`, `backend/`, `model/`, `qa/` — each has a `HANDOFF.md` |
| Cross-review of phase 0 | `docs/v2/qa/REVIEW_P0.md` |
| v1.3 background | `HANDOFF.md`, `README.md`, `CONTRACT.md`, `NOTES_*.md` at the repository root |
| Owner-facing PRD and plan | The owner's Claude doc "Bet Analyst v2 — PRD and implementation plan" (two tabs). It mirrors `PRD.md`; when a decision is made, update both |
| v1.3 source on the owner's PC | `C:\Users\rkion\Desktop\Projects\Betting Tournament Analyst\BetAnalyst-v1.3` |
| Owner's phone | Samsung Galaxy S22 Ultra, Android 16, One UI 8.0 |

`C:\Users\rkion\AndroidStudioProjects\BetAnalyst` on the PC is an empty Android Studio starter
project (`com.example.betanalyst`). It is not the app. Ignore it.

## 3. State on 16 Nov 2026

**Phase 0 (Foundations) is passed.** Evidence:

- `main` builds on GitHub Actions ("Android build", `.github/workflows/android.yml`). Run
  43854216367 at commit `1797c3c` is green.
- The automated APK is signed with the owner's Android Studio debug key (certificate SHA-256
  `06f8981a60180246d7e7a2d394261889b2890d2578f665e84606a263a49ddbb7`). The owner installed it over
  the app on his phone on 16 Nov and confirmed his "Europe" tournament survived.
- All five agents delivered and their branches were reviewed by QA and merged.

**Phase 1 has not started.** No server exists. No server function is implemented. Nothing has run
on Supabase. The app is still v1.3 in behaviour.

### What phase 0 produced, and how far each item was verified

| Area | Deliverable | Verified | Not verified |
| --- | --- | --- | --- |
| Mobile | Android build workflow; `mobile/MIGRATION_INVENTORY.md` (every file: stays, moves to server, retired) | Workflow runs green; signing fingerprint checked | Unit-test count in CI was never read (reports could not be downloaded from the agent workspace) |
| Backend | `backend/supabase/migrations/0001_init.sql` (28 tables, row-level security on all); `backend/supabase/tests/` stub and smoke test; `backend/API_CONTRACT.md`, `SCHEMA.md`, `FREE_TIER.md` | Loads on local PostgreSQL 16 with a stub of Supabase's auth; 68 access-rule checks pass; QA ran its own hostile queries | Never loaded on Supabase. The contract is text only |
| Model and Data | `model/MODEL_REVIEW.md`; `model/check_reference.py`; `tools/datacheck/` and the "Data check" workflow | Python engine matches 12 of 12 golden predictions; 20 offline tests pass | The data check has never run against the live API |
| Product and UX | `ux/FLOWS.md`, `ACCEPTANCE.md` (249 criteria), `COPY.md`, `OPEN_QUESTIONS.md` | Built on a reading of the v1.3 screens | No visual design; nothing run |
| QA and Security | `qa/BASELINE_AUDIT.md`, `THREAT_MODEL.md`, `TEST_PLAN.md`, `scan-apk.sh`, `REVIEW_P0.md` | `bash tools/jvm-check/run.sh` observed "96 passed, 0 failed"; secret scan clean | `scan-apk.sh` tested on made-up archives only |

### Findings that shape the next phases

- **Same-match pricing in v1.3 is an approximation** (`engine/Correlation.kt`): product of leg
  probabilities with a fixed correlation table. It was off by up to 0.09 on a test match and gave
  8% to an impossible combination. Requirement B3 needs a scoreline grid stored per fixture and
  combinations summed over its cells. All four first-release markets are exact from a grid.
- **The scoreline grid is computed inside both engines but never returned or stored.** The learning
  model outputs only home/draw/away, over 2.5 and both-teams-score, and after three separate
  calibrations these no longer belong to one grid.
- **The v1.3 blend counts the market twice** when odds exist, with fixed weights.
- **Recommendation (not yet an owner decision): run the Python pipeline on the server** and retire
  the on-device Kotlin model. Dropping the old form engine changes shown probabilities.
- **The seed model has no ratings for the English Championship or the Africa Cup of Nations.**
- `tools/ml/src/selfcheck.py` and `quicktest.py` fail as shipped: their data files are not in the
  repository.
- **Backend draft, fix before phase 2** (`REVIEW_P0.md` B-1, B-2, B-3): the leaderboard reveals a
  hidden stake; a multi-match bet is revealed whole at first kickoff; the account-deletion path
  allows ledger rows to be updated. The owner's decisions of 15 Nov settle the intended behaviour.
- **v1.3 security, must not carry into v2** (`BASELINE_AUDIT.md`): Claude research output about
  missing players or a coach change can move numbers beyond the intended ±0.05 cap with no source
  check. In v2 the match analyst must have no path to a shown probability.
- **Mobile seams** (`MIGRATION_INVENTORY.md`): reading fixtures and odds swaps cleanly to a server
  client. Bet tracking, the prediction engine and scan storage do not, and five places cast to
  concrete classes. No image-loading library exists; Coil is the recommendation (versions unverified).
- **Free backend tier** (`FREE_TIER.md`): no automatic backups; projects pause after a week of low
  activity; 500 MB database; built-in email cannot serve sign-in links (hence Google sign-in only).
  Whether scheduled jobs are allowed on the free plan was not explicitly confirmed.

## 4. Decisions

`PRD.md` is authoritative. In date order, the decisions made after the first PRD:

- **13 Nov:** budget about 26 euros a month approved. Throw-ins and free kicks skipped unless a feed
  in budget carries them. European club cups stay. Sharing switch stops feed posts and links only.
  Bets outside tournaments are practice bets with no balance. A virtual prize is a trophy title with
  no balance value. Copying tournament bets mostly cannot work (accepted). Requirement M6: club
  badge or country flag with every match.
- **15 Nov:** Google sign-in only. A bet can be cancelled until its first leg kicks off. Tournament
  bets are revealed leg by leg at each leg's kickoff. Before that, others see only that a bet
  exists; the leaderboard must not reveal a hidden stake. A deleted user's tournament bets are kept
  and shown as "Deleted user". Automated builds are signed with one fixed key.
- **16 Nov: pilot before paying.** No API-Football Pro subscription yet. Phases 1 and 2 run on the
  free sources v1.3 already uses (The Odds API free tier with 500 credits a month, football-data.org,
  API-Football free plan). So: fewer competitions, slower odds refresh, no injuries, lineups or match
  statistics, no saves or offsides markets, thinner match analysis. The subscription is decided at
  the end of phase 2, and the data check runs then.

**Update, 16 Nov evening:** `ux/` and `backend/` now reflect the 15 and 16 Nov decisions (branches
`v2/p1-ux-decisions` and `v2/p1-backend-fixes`, merged). B-1, B-2 and B-3 are fixed in the schema;
`backend/supabase/tests/01_rls_smoke.sql` (86 checks) and `02_decisions_15nov.sql` (73 checks) pass on a
local PostgreSQL, re-run by the project manager. Still to align: `qa/` (test plan, threat model). The
UX open questions OQ-33 to OQ-39 and the backend handoff's "for the owner to confirm" list await the owner.

## 5. Next steps, in order

1. Done 16 Nov for `ux/` and `backend/`. Remaining: bring `qa/` in line.
2. Agree in writing, between Backend and Model, the shape of the stored scoreline grid and of a
   forecast row, and the margin formula. Record it in `backend/API_CONTRACT.md`.
3. Write the phase 1 task breakdown for the pilot into `PLAN.md`: which competitions the free
   sources cover, a request budget that fits 500 odds credits a month, and what the server model job
   does on a schedule.
4. Owner sets up the free Supabase project and Google sign-in (see section 6). Then: deploy the
   schema; server model job (Python, run from GitHub Actions) writing fixtures, odds and forecasts;
   app signs in with Google and reads predictions from the server; provider keys leave the app.
5. Phase 1 gate: two phones show identical probabilities; no key found in the built app
   (`qa/TEST_PLAN.md` has the method).

Open decisions for the owner that phase 1 will need: whether to retire the on-device model and old
form engine (changes shown probabilities); which bookmaker counts as "the market"; whether the v1.3
learning data is imported or discarded.

## 6. Waiting on the owner

- Nothing blocks step 1 to 3 above.
- Before step 4: create a free Supabase project; set up Google sign-in (a Google Cloud OAuth
  client); add repository secrets. Give him exact steps when the work reaches that point.

Repository secrets (names only; values never go in chat, in files or to agents):

| Secret | State | Used by |
| --- | --- | --- |
| `DEBUG_KEYSTORE_BASE64` | Added 16 Nov | Android build (signing) |
| `API_FOOTBALL_KEY` | Not added (pilot) | Data check workflow |
| Supabase URL and keys, The Odds API key, football-data.org key, Claude API key | Not added; names to be fixed in phase 1 | Server jobs |

## 7. How to work on this repository

- **The automated build is the compiler.** Agent workspaces cannot reach Maven or Google's Maven, so
  Gradle cannot run there. Push a branch and read the "Android build" result with
  `gh run list -R Equillibru/BetAnalyst` and `gh run view <id> --log`. A build takes about 4 minutes.
- **Branches:** agents work on `v2/p<phase>-<agent>-<topic>` and never commit to `main`. The QA agent
  reviews every change it did not write; the project manager merges. Small project-manager fixes to
  documents and workflows have gone straight to `main`.
- **Each agent writes only in its own folders** (table in `PLAN.md`) and ends with a `HANDOFF.md`
  that separates what was verified from what was assumed. Hold agents to that; reports have been
  honest so far and that is worth protecting.
- **Workflows that use a provider secret run from `main` only** (`if: github.ref == 'refs/heads/main'`).
- **Signing:** `app/build.gradle.kts` reads the keystore path from the environment variable
  `DEBUG_KEYSTORE_FILE`; the workflow decodes the secret to `$RUNNER_TEMP` and prints the public
  fingerprint. Placing the keystore in `~/.android` on the runner did not work. Android Studio builds
  are unaffected. A public release will need a real release key.
- **Checks that run without Android:** `bash tools/jvm-check/run.sh` (needs a Kotlin compiler; the
  PyPI package `kotlin_jupyter_kernel` supplies one; the script exits 0 even on failure, so read the
  "TESTS:" line); `python3 -B model/check_reference.py`; `python3 -B tools/datacheck/test_check_coverage.py`;
  the backend smoke test in `backend/supabase/tests/` on a local PostgreSQL.
- **Commit trailers** used so far: a `Co-Authored-By: Claude …` line and a `Claude-Session:` line.

## 8. Pitfalls already hit

- **Usage limits.** Five agents in parallel exhausted the owner's five-hour limit within minutes and
  the weekly limit within two days. Run at most two agents at a time, give them small tasks, and
  tell them to commit and push after each deliverable. A stopped agent keeps its work and can be
  resumed with a message; do not start a replacement.
- **Scheduled reminders fired hours early** and more than once. Do not rely on them for timing.
- **Reading files from the owner's PC.** The file bridge refuses files more than 7 folders below the
  connected folder, which excludes all Kotlin source. Workaround used: the owner zips `app\src` and
  puts the zip in the project root. Files were changed on the PC after the original v1.3 archive
  was extracted, so the folder, not the archive, is the truth.
- **Artifacts cannot be downloaded from the agent workspace.** Only the owner can open an APK or a
  test report from a GitHub run. Ask him, or print what you need in the job log.
- **Git through the session proxy:** at most 2 concurrent operations per repository (HTTP 429
  otherwise; wait and retry). The clone is shallow; push with `git -c push.negotiate=true push`.
- **Do not ask the owner to uninstall the app** until his data lives on the server: uninstalling
  wipes the v1.3 tournament.
- **Do not state provider facts from memory.** API-Football's Pro price ("about $19") comes from the
  v1.3 handoff and was not confirmed on the provider's page. Coverage of the 22 competitions, of
  statistics and of team images is unknown until the data check runs.

## Supabase project (created 16 Nov by the owner)
- Project URL: https://kjzxurdwedzorxdmnivj.supabase.co (REST base is /rest/v1/; Google callback is /auth/v1/callback)
- Publishable key (public, safe to ship in the app): sb_publishable_c9f7yb4fK1XughDdkVHKMw_-EGocs2N
- Secret key: held only in the GitHub secret SUPABASE_SERVICE_ROLE_KEY (owner is adding it). Never in the repo or chat. Region Frankfurt; free plan.
- Schema DEPLOYED 16 Nov 23:20 via the "Deploy database (Supabase migration)" workflow (29 tables, 32 policies, no table without RLS; post-check passed). Server PostgreSQL 17.12. Secrets set in GitHub: SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY, SUPABASE_DB_URL (session pooler, user postgres.<ref>). Still to check by owner: Settings > API > Exposed schemas must not list private. Not yet seeded: model_params, competitions, admins.

## Google sign-in (16 Nov)
- Web OAuth client ID (public): 247163961247-ou1afojl50tieki9q83joajrdq5rvqnk.apps.googleusercontent.com (corrected 17 Nov; the earlier ID 247163961247-36934e... is the ANDROID client). The web client ID and its client secret must both be entered in Supabase Auth > Google.
- Android client SHA-1 registered by owner: 88:71:1D:CF:51:B2:60:1F:A0:94:D1:0D:66:0B:D6:6A:C1:53:E0:74 (to verify against the CI build log; android.yml prints SHA1 of the fixed key since 16 Nov)
- Package com.rk.betanalyst. Google consent screen in Testing mode: only listed test users can sign in.
