# Product and UX — phase 0 handoff

Branch: `v2/p0-ux-flows`. Agent: Product and UX. Date: 13 Nov 2026.
Scope of this task: documents only, all under `docs/v2/ux/`. No app, backend or tool code was
changed.

## What was done

| File | Contents |
| --- | --- |
| `FLOWS.md` | Defined terms; the v2 tab and route map; what happens to the v1.3 Scan tab and API-key settings; step-by-step flows for first run and sign-in, profile and avatar, tournament creation (every T2 field), invite and join, fixtures list, match detail, bet builder, placing a bet, share / feed / copy with a before-and-after-kickoff visibility table, leaderboard and prizes, creator correction, assistant settings, "For you", My patterns, "Explain this price", "What I learned about you" with reset, block and report, account deletion. Each flow says which v1.3 screen is kept, changed or replaced; section 18 is a one-table summary. |
| `ACCEPTANCE.md` | Given / when / then criteria for all 31 requirement ids (A1-A4, M1-M5, B1-B6, T1-T7, S1-S4, P1-P5), 226 criteria in total including 6 cross-cutting compliance checks (X1-X6). Criteria that rest on an open question are tagged `[depends OQ-n]`. |
| `COPY.md` | Wording entries C1-C22: simulation statement, age confirmation, break-even warnings (v1.3 strings kept, with their source files), contradiction and other builder messages, model-priced label, odds cap, visibility explanations, sharing switches, empty states, creation and join text, assistant lines, the profiling explanation, reset, block and report, corrections, settlement, account. Includes a list of words the app does not use. |
| `OPEN_QUESTIONS.md` | 31 questions (OQ-1 to OQ-31), each with a recommended default and reason, the three most important first. |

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
- Whether email-link sign-in can open a directly installed app, and whether the chosen backend can
  send a code with the link (OQ-6).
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

- Cancelling a bet before it locks (OQ-5).
- Practice bets as the meaning of "bets outside tournaments" (OQ-2).
- Refusing a redundant same-match leg (OQ-28).
- A typed one-time code as a fallback for the email link (OQ-6).
- A static landing page for links opened without the app (OQ-30).
- A member leaving a tournament (OQ-23).
- A "Service status" block in Settings in place of diagnostics.
- Removing all notifications, including v1.3's "Results settled" (OQ-18).
- Dropping six v1.3 tournament rules that T2 does not list (OQ-10).

## Open questions

All 31 are in `OPEN_QUESTIONS.md`. The ones that block the Backend-Mobile contract are marked
High: OQ-1 (sharing off versus tournament visibility), OQ-2 (bets outside tournaments), OQ-3 (what
a virtual prize is), OQ-4 (cap behaviour), OQ-5 (lock moment and cancellation), OQ-11 (close and
correction window), OQ-14 (account deletion and the ledger), OQ-26 (same-match groups in a
multi-match bet; margin formula).

One finding worth raising with the owner now: because a tournament bet is hidden until its
earliest kickoff (S2) and copy drops legs that have kicked off (S3), copying a tournament bet
always loses at least one leg, and copying a tournament single always yields nothing. The two
requirements are consistent but the combination may not be what the owner pictured.

## For the next agent

- Mobile: section 18 of `FLOWS.md` is the list of v1.3 files and what happens to each; section
  1.3 proposes route names.
- Backend: the visibility table in `FLOWS.md` 10.2 and the criteria marked "server check" in
  `ACCEPTANCE.md` are the access rules this design needs.
- QA: criterion ids are stable; `[depends OQ-n]` marks the ones to revisit after owner decisions.
