# Product and UX — phase 0 handoff

Branch: `v2/p0-ux-flows`. Agent: Product and UX. Date: 13 Nov 2026.
Scope of this task: documents only, all under `docs/v2/ux/`. No app, backend or tool code was
changed.

## Update, 16 Nov (phase 1, first task)

Branch: `v2/p1-ux-decisions`. Task: bring `docs/v2/ux/` in line with the owner's decisions of
15 Nov and 16 Nov. Documents only; no app, backend or tool code was changed.

**Changed on 16 Nov:**

- Sign-in is Google only. The email link, the one-time code, their wording (C22) and criteria
  A1.2 and A1.3 are removed. Age confirmation, terms and the simulation statement are unchanged.
- Cancelling a bet (T4) is written as decided: `FLOWS.md` 9.4, `COPY.md` C24, criteria T4.4 and
  T4.8 to T4.14. The action is on bet detail, has a confirmation dialog, and a request that
  arrives after the first kickoff is refused with a plain message.
- Per-leg reveal (S2): `FLOWS.md` 10.2 has a new visibility table and a description of a partly
  shown bet; the feed placeholder no longer names a kickoff time. Criteria S2.1 to S2.5, S2.7
  rewritten, S2.11 to S2.15 new. `COPY.md` C9 rewritten.
- Leaderboard: stakes on bets that have not started are not taken off the balance others see,
  and a fixed line says so (`FLOWS.md` 11.2, `COPY.md` C26, T6.10 to T6.14).
- Copying (S3): another member can never copy a tournament bet; one line says why. Practice-bet
  copying is unchanged. `FLOWS.md` 10.4, S3.4, S3.8 to S3.12.
- Account deletion (A3): the screen states first what stays as "Deleted user", then that open
  bets keep running, then what is deleted. `FLOWS.md` 16, `COPY.md` C22, A3.2, A3.8 to A3.12.
- Pilot: new `FLOWS.md` section 20, `COPY.md` C25, criteria PL1 to PL13.
- `ACCEPTANCE.md` now holds 283 criteria. 117 carry **[after pilot]** and 4 more carry
  **[after pilot: part]** (A4.1, A4.8, M3.2, M6.3). None was deleted for the pilot.
- `OPEN_QUESTIONS.md`: OQ-5, OQ-6 and OQ-14 settled; OQ-33 to OQ-39 new; 33 questions open.

Verified, and how: by script, every OQ id used in `FLOWS.md`, `ACCEPTANCE.md` and `COPY.md` is
either defined in `OPEN_QUESTIONS.md` or named as retired; every C id used is defined in
`COPY.md`; the tag counts above were counted from the file. Decisions were read from
`docs/v2/PRD.md` (Decisions table, A1, A3, T4, S2), `docs/v2/HANDOVER.md` section 4 and
`docs/v2/qa/REVIEW_P0.md` section 5.

Unverified:

- Nothing was run. No backend exists; every statement about what the server sends, hides or
  refuses is a requirement on Backend. `backend/` and `qa/` documents were not read for this
  task beyond the QA review's section 5, and they still describe the older behaviour.
- What the free data sources cover (competitions, markets with odds, refresh rate, images) is
  not in the repository. The pilot section assumes none of it: "to be confirmed in phase 1"
  (OQ-39).
- The after-pilot tags follow the plan's phase table (builder, sharing, copying, practice bets
  and the assistant wait). Whether model-priced singles and practice bets should come earlier is
  OQ-38.

Choices made beyond the letter of the decisions, each an open question with a default:

- Stake shown and counted from the bet's first kickoff; payout odds only when every leg is shown
  (OQ-33).
- One leaderboard for everyone, own row included (OQ-34). Backend needs a member-visible balance
  beside the ledger balance.
- A partly shown bet says how many picks are still to come; the placeholder shows no time
  (OQ-35). QA should confirm against the threat model.
- Practice bets can be cancelled too (OQ-36).
- Deletion details: created tournaments, corrections log, prizes, open bets (OQ-37).

Not done: no change outside `docs/v2/ux/`. The sections of this file below this update are the
phase 0 record and are left as written, except where marked "(16 Nov)".

For the next agent:

- Backend: `FLOWS.md` 9.4, 10.2, 11.2 (points 8 to 12) and 16, and the criteria marked "server
  check" among T4.9 to T4.13, T6.10, S2.2, S2.12, S3.12, A3.10 and A3.11.
- QA: T4.4 and A3.5 no longer carry a "depends" tag; ids A1.2 and A1.3 are retired; `TEST_PLAN.md`
  can take the **[after pilot]** tags as the list of what the pilot does not test.
- Mobile: `FLOWS.md` 20.1 and 20.2 list what a pilot build shows and leaves out.

## Update, 13 Nov (second task)

Main was merged into this branch to bring in the PRD change of 13 Nov (owner decisions and M6).

- Settled decisions: the sharing switch, practice bets and virtual prizes are now written as
  decided behaviour in `FLOWS.md`, `ACCEPTANCE.md` and `COPY.md`; the `[depends OQ-1/2/3]` tags
  are gone; `OPEN_QUESTIONS.md` has a "Settled 13 Nov" section. New criteria A2.8, S2.9 and S2.10
  cover practice bets.
- Copying limit (accepted by the owner): `FLOWS.md` 10.4 was rewritten so that every shared bet
  either offers Copy, offers "Copy n of m picks" with a sheet that gives the reason, or shows a
  line saying why it cannot be copied. Wording is in `COPY.md` C9 "Copying"; criteria S3.3, S3.4
  and S3.8 to S3.11.
- M6 (team badges and flags): new `FLOWS.md` section 19 (what is shown, placeholder, loading,
  caching, offline, accessible text, and a size-and-placement table for every surface), pointers
  from sections 6, 7, 8, 9, 10, 11, 14 and 17, new `ACCEPTANCE.md` criteria M6.1 to M6.16, new
  `COPY.md` C23.
- Verified for M6 by searching the code: no Kotlin or Gradle file under `app/` or `gradle/`
  references an image-loading library or a team logo, so v1.3 shows teams as text only and M6 is
  new on every surface.
- Unverified for M6: whether the data feed supplies badge and flag images at all, for which
  teams, in what size and format, from what address, with what quota cost and on what terms. No
  source is assumed anywhere; see the new OQ-32. The sizes in section 19 (20, 24, 48 dp) are a
  design proposal that has not been tried on a device.
- New open question: OQ-32 only.

## What was done

| File | Contents |
| --- | --- |
| `FLOWS.md` | Defined terms; the v2 tab and route map; what happens to the v1.3 Scan tab and API-key settings; step-by-step flows for first run and sign-in, profile and avatar, tournament creation (every T2 field), invite and join, fixtures list, match detail, bet builder, placing a bet, share / feed / copy with a before-and-after-kickoff visibility table, leaderboard and prizes, creator correction, assistant settings, "For you", My patterns, "Explain this price", "What I learned about you" with reset, block and report, account deletion. Each flow says which v1.3 screen is kept, changed or replaced; section 18 is a one-table summary. |
| `ACCEPTANCE.md` | Given / when / then criteria for all 32 requirement ids (A1-A4, M1-M6, B1-B6, T1-T7, S1-S4, P1-P5), 249 criteria in total including 6 cross-cutting compliance checks (X1-X6). Criteria that rest on an open question are tagged `[depends OQ-n]`. |
| `COPY.md` | Wording entries C1-C22: simulation statement, age confirmation, break-even warnings (v1.3 strings kept, with their source files), contradiction and other builder messages, model-priced label, odds cap, visibility explanations, sharing switches, empty states, creation and join text, assistant lines, the profiling explanation, reset, block and report, corrections, settlement, account. Includes a list of words the app does not use. |
| `OPEN_QUESTIONS.md` | A "Settled 13 Nov" section (former OQ-1, OQ-2, OQ-3 and the copying limit), then 29 open questions (OQ-4 to OQ-32), each with a recommended default and reason. |

## What was verified, and how

Verified by reading the files named. Nothing was compiled or run; the Android app cannot be built
in this workspace (see `docs/v2/PLAN.md`).

| Claim in the documents | Verified in |
| --- | --- |
| v1.3 has five tabs (Tournaments, Scan, Picks, Bets, Stats), a top bar with a tournament switcher and Settings icon, routes `tournaments`, `scan`, `suggestions`, `suggestion/{id}`, `match/{sid}/{fid}`, `tracker`, `stats`, `settings`, and a slip bar above the tabs | `app/src/main/java/com/rk/betanalyst/ui/nav/AppRoot.kt` (read in full) |
| The v1.3 intro has three cards: add API keys, create tournament, run first scan | `ui/onboarding/Onboarding.kt` |
| v1.3 tournament form fields (name, start, goal, min/max odds, min stake %, threshold, stake % above threshold, prefer double chance, one bet at a time, competitions, free-text competitions), edit and delete | `ui/tournaments/TournamentsScreen.kt` (strings and validation messages); `core/Models.kt` (`TournamentRules`) |
| v1.3 Settings holds four provider keys, Claude model id, AI research card, quotas, diagnostics, a notifications switch, "Show the intro again" and the About disclaimer | `ui/settings/SettingsScreen.kt` (strings) |
| The exact v1.3 break-even wording and where each string lives | `ui/common/Components.kt` (`BreakEvenLine`), `ui/suggestions/Explain.kt`, `ui/suggestions/SuggestionsScreen.kt`, `ui/suggestions/SuggestionDetailScreen.kt`, `ui/match/MatchDetailScreen.kt` |
| The v1.3 footer "Estimates only, not guarantees. Virtual-money tournament." | `ui/match/MatchDetailScreen.kt` |
| v1.3 slip: each entry is a separate bet, free-text odds and stake, tournament picker, rule-minimum line | `ui/slip/BetSlip.kt` (strings), `NOTES_UI.md` Round 4 |
| v1.3 Bets tab: add / edit / settle / quick Won-Lost / Undo / delete, "Cashed out" status, "Lessons (60 days)" | `ui/tracker/TrackerScreen.kt` (strings), `core/Models.kt` (`BetStatus`) |
| v1.3 Stats blocks | `ui/stats/StatsScreen.kt` (strings), `NOTES_UI.md` Round 4 |
| v1.3 match detail sections and "How to read this" entries | `ui/match/MatchDetailScreen.kt` (strings and section headers) |
| v1.3 engine already has a same-match contradiction check with the example "Under 1.5 with BTTS Yes" | `engine/BuilderOptimiser.kt` (comment and `contradicts` signature only) |
| Scan tab behaviour (date picker, chips, tick boxes, schedules, AI research options, builder preferences) | `NOTES_UI.md` Rounds 2-4. `ui/scan/ScanScreen.kt` and `ScanViewModel.kt` were **not** read line by line |
| Requirements, decisions, non-goals, phases | `docs/v2/PRD.md`, `docs/v2/PLAN.md`, root `HANDOFF.md`, `README.md` |

Internal checks run on the documents: every OQ id used in `FLOWS.md`, `ACCEPTANCE.md` and
`COPY.md` is defined in `OPEN_QUESTIONS.md`; every C id used is defined in `COPY.md`; every one of
the 31 requirement ids has a section in `ACCEPTANCE.md`. Worked numbers in the acceptance criteria
(hit rates, returns, re-priced odds, break-even 73.5% at 1.36) were recomputed by hand.

## What is unverified

- Nothing in these documents has been checked against a backend, because none exists yet. Every
  statement about what the server sends, hides or refuses is a requirement on Backend, not an
  observation.
- `ui/scan/ScanScreen.kt`, `ScanViewModel.kt`, `ui/stats/*` maths, `ui/tracker/TrackerViewModel.kt`
  and `ui/suggestions/SuggestionDetailScreen.kt` were read for their strings or through
  `NOTES_UI.md`, not in full.
- (16 Nov) The email-link point that stood here is closed: sign-in is Google only.
- Whether goalkeeper saves and offsides will be offered (the form shows them only if the server
  lists them); which over/under lines have bookmaker prices (OQ-31).
- How the 5% margin is applied and rounded (OQ-26). Acceptance examples B5.2 and B5.3 were chosen
  so both readings give the same displayed figure.
- Where a static page for invite and share links could be hosted (OQ-30).
- The direction of dependence asserted in acceptance criterion B3.2 (over 2.5 goals and both teams
  to score being more likely together than the product suggests) is a property expected of any
  scoreline model, not something measured on this project's model.
- The Terms of use and Privacy notice do not exist; C1, C2 and C16 are proposed wording and have
  had no legal review (OQ-25).
- No visual design (layouts, colours, components) was produced; the flows describe content and
  behaviour only.

## Design choices made beyond the letter of the PRD

These are in the flows because a flow could not be written without choosing, and each is listed as
an open question so the owner can overrule it. They are not new features in the sense of the
non-goals, but the project manager should know they are choices:

- Cancelling a bet before it locks (decided by the owner on 15 Nov).
- Refusing a redundant same-match leg (OQ-28).
- (16 Nov) A typed one-time code for the email link: removed with email sign-in.
- A static landing page for links opened without the app (OQ-30).
- A member leaving a tournament (OQ-23).
- A "Service status" block in Settings in place of diagnostics.
- Removing all notifications, including v1.3's "Results settled" (OQ-18).
- Dropping six v1.3 tournament rules that T2 does not list (OQ-10).

## Open questions

(16 Nov) This paragraph is the phase 0 state; the current list is in the update at the top.

29 remain in `OPEN_QUESTIONS.md`. The ones that block the Backend-Mobile contract are marked
High: OQ-4 (cap behaviour), OQ-5 (lock moment and cancellation), OQ-11 (close and
correction window), OQ-14 (account deletion and the ledger), OQ-26 (same-match groups in a
multi-match bet; margin formula), and the new OQ-32 (whether and how the feed supplies team
images).

## For the next agent

- Mobile: section 18 of `FLOWS.md` is the list of v1.3 files and what happens to each; section
  1.3 proposes route names.
- Backend: the visibility table in `FLOWS.md` 10.2 and the criteria marked "server check" in
  `ACCEPTANCE.md` are the access rules this design needs.
- QA: criterion ids are stable; `[depends OQ-n]` marks the ones to revisit after owner decisions.
