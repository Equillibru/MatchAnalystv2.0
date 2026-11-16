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

- [ ] Phase 0 gate (changed 16 Nov, pilot on free data): the owner installs the automated build over the app on the phone and confirms data is kept. Build 43847881886 on main is green and signed with the fixed key. The API-Football data check is deferred to the subscription decision at the end of phase 2; the pilot's competitions are those v1.3 already serves from free sources.
- [x] Signing: secret `DEBUG_KEYSTORE_BASE64` added by the owner 16 Nov; workflow installs it before the build.
- [ ] Backend fixes before phase 2 (REVIEW_P0.md B-1, B-2, B-3) and the 15 Nov decisions in PRD.md.
- [ ] Bring UX, Backend and QA documents in line with the 15 Nov decisions.
- [ ] Requested by the owner on 15 Nov: at the next usage-limit reset, write a comprehensive handover
      document (`docs/v2/HANDOVER.md`) so another AI agent can pick the work up where it stopped.
- [ ] Phase 1 runs with at most two agents at a time (usage limits).
