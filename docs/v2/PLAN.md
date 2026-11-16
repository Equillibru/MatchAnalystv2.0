# Bet Analyst v2 — implementation plan (repository copy)

Approved by the owner on 13 Nov 2026. See `PRD.md` for requirement ids.

## Phases

No phase starts until the previous gate is passed on the owner's phone.

| Phase | Delivers | Requirements | Gate |
| --- | --- | --- | --- |
| 0. Foundations | Automated Android build on every change; data check of all 22 competitions; backend schema draft; screen flows; threat model | none | Automated build produces an installable v1.3; data report confirms the budget holds |
| 1. Accounts and shared predictions | Sign-in, profiles, avatars; server fetches fixtures, odds, results; model runs on the server; app reads predictions from the server; provider keys removed from the app; one-time import of v1.3 history | A1–A4, M1–M5 | Two phones show identical probabilities; no key found in the built app |
| 2. Tournaments | Create with rules, invite, single bets through the server, automatic settlement, leaderboard, prizes, creator corrections, nightly ledger export | T1–T7 | A 3-account test tournament settles correctly end to end, including a voided leg |
| 3. Bet builder and sharing | Scoreline table per match; server pricing of builders; builder screen; share, feed, copy | B1–B6, S1–S4 | Builder prices match the reference to 1e-6; correlated-leg tests pass; a tournament bet is invisible to others before kickoff |
| 4. Assistant and extra markets | Written analysis with spending cap; settings and personal ordering; pattern report; shadow forecast scoring; saves and offsides; security review | P1–P5, M3, count markets | Month-long friends tournament starts; cost under 30 euros; no open high-severity finding |

## Agents and folders

| Agent | Owns | Writes only in |
| --- | --- | --- |
| Product and UX | Screen flows, wording, design of new screens, acceptance criteria | `docs/v2/ux/` |
| Mobile | The Android app | `app/`, `gradle/`, root Gradle files, `.github/workflows/android.yml`, `docs/v2/mobile/` |
| Backend | Database, access rules, server functions, scheduled fetches | `backend/`, `docs/v2/backend/` |
| Model and Data | Shared model, scoreline table, count models, provider checks, scoring | `tools/`, `model/`, `.github/workflows/data-check.yml`, `docs/v2/model/` |
| QA and Security | Tests, review of every merge, threat model, key checks | `docs/v2/qa/`, test folders by agreement |

## Working rules

- The automated build is the compiler. Agents cannot build Android in their workspace
  (Maven/Google are blocked). Nothing merges to `main` until the automated build and tests pass.
- One branch per agent per task, named `v2/p<phase>-<agent>-<topic>`. Never commit to `main`.
  The project manager merges.
- The QA agent reviews every change it did not write before merge.
- Contracts first: Backend and Mobile agree data shapes in writing before either builds.
- Secrets never pass through chat or agents. The owner adds provider keys as repository secrets;
  deployment and live data checks run from GitHub Actions.
- The existing golden tests and unit tests must keep passing (`bash tools/jvm-check/run.sh`).
- Each task ends with work pushed and a short handoff file `docs/v2/<area>/HANDOFF.md`:
  what was done, what was verified and how, what is unverified, open questions.
- Scope changes go to the owner. If a requirement cannot be met inside the budget, stop and report.
- Do not invent facts about providers, prices or coverage. Mark anything unverified as unverified.

## Project manager backlog

State on 16 Nov 2026. See `HANDOVER.md` for the full picture.

- [x] Phase 0 gate passed 16 Nov: `main` builds green, the automated APK is signed with the owner's
      key, and the owner installed it over his app with his data intact.
- [x] Handover document written: `docs/v2/HANDOVER.md`. Keep it current at every gate.
- [x] Phase 1, round 1 (done 16 Nov, merged; backend tests 86 + 73 pass on local PostgreSQL): Backend fixes B-1, B-2, B-3 and the 15 Nov decisions in schema,
      tests and contract; Product and UX brings `ux/` in line with the 15 and 16 Nov decisions.
- [ ] Phase 1, round 2: Backend and Model agree the scoreline grid and forecast shapes; Model plans the
      pilot's free-data server job (competitions, request budget); QA updates test plan and threat model.
- [ ] Owner: free Supabase project, Google sign-in, repository secrets (steps to be given when needed).
- [ ] Phase 1, round 3: deploy schema; server model job; app signs in and reads from the server.
- [ ] End of phase 2: subscription decision and the API-Football data check.
- Phase 1 runs with at most two agents at a time (usage limits).

### Project manager backlog: update 16 Nov (night)
- Phase 1 round 2 done and merged: Model pilot data plan and server job design, QA review of round 1 (5 medium fixed), Backend fixes F-1..F-5 plus change requests CR-1..CR-9 (suites 86, 73, 34, 58 pass on local PostgreSQL), hybrid options (owner chose A).
- Next: owner creates free Supabase project and Google sign-in; Backend: place_bet, join_tournament, settle, close; Model: server job; UX: label wording for "Shared forecast" / "My model"; Mobile: sign-in and server reading, keep on-device model (Option A).
- Open: F-8 (kept id of deleted user), F-11 (no id columns in API), margin duplicated in model_params and app_config, freshness measured from last_seen_at.
- 16 Nov night: Backend round 3 merged (place_bet, price_builder, join_tournament, settle, close; suites 86/73/34/58/62/57 pass locally). Open for Model+Backend: the derived 'market' odds row must carry BOTH de-vigged probabilities (for the blend) and the chosen bookmaker's payout odds (for bet pricing); Backend currently assumes it stores odds only. Also missing: create_tournament, create_invite, preview_invite, correct_bet, share/feed/copy, join rate limit (edge layer), error-to-HTTP mapping.
