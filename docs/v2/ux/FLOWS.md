# Bet Analyst v2 — screen flows

Owner: Product and UX agent. Phase 0 document, revised in phase 1. No app code is changed by this
file.

**Changed on 16 Nov** (owner decisions of 15 and 16 Nov; `docs/v2/PRD.md` is authoritative):

- Sign-in is with Google only. The email link and the one-time code are removed (sections 1.3,
  1.5, 2).
- Cancelling a bet before it locks is decided, not a proposal: where the action is, the
  confirmation, and what happens a moment too late (section 9.4).
- A tournament bet is shown to other members pick by pick, each pick at its own kickoff. Before
  that others see a count only. New table and a description of a partly shown bet (section 10.2);
  feed card and bet detail follow it (10.3, 10.5).
- The leaderboard does not show a stake until the bet's first match kicks off, and says so
  (section 11.2).
- Tournament bets cannot be copied by other members at all; copying stays for practice bets
  (section 10.4).
- Account deletion: tournament bets stay as "Deleted user", everything else goes, and the user is
  told so before confirming (section 16).
- New section 20, "Pilot": what phases 1 and 2 include on free data, what waits, how missing
  information is worded, and how the age of odds is shown.
- New open questions OQ-33 to OQ-39 are referenced where a flow follows their recommended default.

This document describes, step by step, what a user sees and does in Bet Analyst v2. It builds on
the v1.3 screens that exist in the repository today. Requirement ids (A1, M2, B4 and so on) refer
to `docs/v2/PRD.md`. Exact wording for messages is in `COPY.md`; pass/fail tests are in
`ACCEPTANCE.md`; decisions the PRD does not settle are in `OPEN_QUESTIONS.md` and are referenced
here as OQ-4, OQ-8 and so on. Where a flow depends on such a decision, the flow follows the
recommended default and says so. Three questions (formerly OQ-1, OQ-2 and OQ-3) were settled by
the owner on 13 Nov, and OQ-5, OQ-6 and OQ-14 on 15 Nov. They are in the PRD's Decisions table;
the flows state them as decided behaviour.

## 0. Terms used in this document

| Term | Meaning |
| --- | --- |
| Fixture | One scheduled football match. |
| Market | A kind of bet on a fixture, for example "match result" or "both teams to score". |
| Leg | One selection in one market of one fixture, for example "Arsenal to win". |
| Builder | The screen where a user collects one or more legs into one bet. A bet with one leg is a single. |
| Single-match builder | A bet whose legs all come from the same fixture. |
| Multi-match builder | A bet whose legs come from two or more fixtures. |
| Model probability | The chance the shared server model gives an outcome. It is the same for every user (M5). Also called the shared forecast. |
| My model | The v1.3 learning model on this phone. Shown beside the shared forecast, never used for prices, differs per phone (`FORECAST_LABELS.md`). |
| Implied probability | The chance implied by the bookmaker's odds, with the bookmaker's margin removed. |
| Gap | Model probability minus implied probability, in percentage points. |
| Break-even | The chance a pick needs to break even at its odds: 1 divided by the odds. |
| Model-priced | The payout odds come from the model's probability less a margin (default 5%), not from a bookmaker (B5). |
| Odds cap | The highest payout odds a tournament allows for one bet (default 500 to 1) (B6). |
| Tournament | An invite-only competition between users, played with virtual money and rules fixed by its creator. |
| Creator | The user who created a tournament. |
| Member | A user who has joined a tournament. The creator is also a member. |
| Balance | A member's virtual money in one tournament. It is kept on the server. |
| Lock | The moment a bet can no longer be cancelled: the kickoff of its earliest leg, by server time (T4). Also called the bet's first kickoff. |
| Reveal | The moment other members of a tournament can see one leg of a tournament bet: that leg's own kickoff, by server time (S2). Each leg has its own reveal. |
| Pilot | Phases 1 and 2, run on free data sources before any paid data subscription (section 20). |
| Void | A leg or bet that is cancelled. A void bet returns its stake. A void leg is removed and the bet is re-priced without it. |
| Feed | A list of bets that members of your tournaments have shared. |
| Practice bet | A bet placed outside any tournament. It has no balance behind it, is settled automatically, is private unless its owner shares it, and is not counted in the lifetime record (PRD Decisions). |
| Badge | The image shown beside a team name: the club's official badge, or the country flag for a national team (M6, section 19). |
| Assistant | The part of the app that orders picks, suggests stakes and words explanations for one user. It never changes a probability. |
| v1.3 | The app as it is in this repository today: single user, all data on the phone. |

## 1. Navigation map

### 1.1 What v1.3 has today

Verified in `ui/nav/AppRoot.kt`. v1.3 has a top bar (screen title, a switcher for the active
tournament, a Settings icon, a back arrow on detail screens) and five bottom tabs:

| v1.3 tab | Route | What it does today |
| --- | --- | --- |
| Tournaments | `tournaments` | List, create, edit and delete on-device tournaments. |
| Scan | `scan` | Pick dates and competitions, load fixtures with the user's own provider keys, run an on-device scan. Also holds scheduled scans. |
| Picks | `suggestions`, `suggestion/{id}`, `match/{sid}/{fid}` | List of scan results, a three-part suggestion detail, and the match detail screen. |
| Bets | `tracker` | The bet log: add, edit, settle and delete bets by hand. |
| Stats | `stats` | Profit, hit rate, bankroll chart, model accuracy charts. |

A bet slip bar sits above the tabs when the slip has entries (`ui/slip/BetSlip.kt`). Settings is
opened from the top bar. A three-card intro is shown on first run (`ui/onboarding/Onboarding.kt`).

### 1.2 v2 tabs

v2 keeps five bottom tabs and the top bar.

| v2 tab | Replaces | Contents |
| --- | --- | --- |
| Matches | Scan and Picks | Fixtures list (M1) with two views: "All matches" and "For you" (the assistant's ordering, P2). Opens match detail. |
| Tournaments | Tournaments (changed) | Tournaments you are a member of, create, join, and each tournament's home: leaderboard, your balance, rules, members, corrections log. |
| Feed | new | Shared bets from members of your tournaments (S1). Each can be opened and, if allowed, copied (S3). |
| Bets | Bets (changed) | Your own bets, per tournament or practice, read from the server. No manual settling. |
| You | Stats (changed) | Your profile and lifetime record (A2), your patterns (P3), and entry points to assistant settings (P1) and "What I learned about you" (P5). |

Top bar in v2:

- Screen title, as today.
- Active-tournament switcher, kept. It lists the tournaments you are a member of, plus "Practice
  (no tournament)". The active choice decides which tournament the builder places into by default
  and which bets the Bets tab shows first.
- Settings icon, kept. Settings is rebuilt (section 1.5).
- Back arrow on every screen that is not a tab root.

The builder bar (the v1.3 slip bar) stays above the bottom tabs whenever the builder holds at
least one leg, on every tab.

### 1.3 Route map

Routes are named here so that Mobile and Backend can refer to screens. Names are proposals.

| Route | Screen | Status |
| --- | --- | --- |
| `welcome`, `signup/confirm`, `signup/profile` | First run and sign-in | New; replaces the v1.3 intro overlay |
| `matches` | Fixtures list | New; replaces `scan` and `suggestions` |
| `match/{fixtureId}` | Match detail | Changed from `match/{sid}/{fid}`: the suggestion id is dropped |
| `builder` (bottom sheet) | Bet builder | Changed from the v1.3 slip sheet |
| `tournaments` | Tournament list | Changed |
| `tournament/new` | Create tournament | Changed from the v1.3 create dialog; now a full screen |
| `tournament/join`, `tournament/join/{code}` | Join by code or link | New |
| `tournament/{id}` | Tournament home (leaderboard, rules, members, corrections) | New |
| `tournament/{id}/member/{userId}` | One member's bets in this tournament | New |
| `feed` | Feed | New |
| `bet/{betId}` | Bet detail (own or shared) | New; also the target of a share link |
| `bets` | Your bets | Changed from `tracker` |
| `you` | Profile, record, patterns | Changed from `stats` |
| `user/{userId}` | Another user's profile | New |
| `settings` and sub-screens | Settings | Changed |

### 1.4 What happens to the Scan tab

The v1.3 Scan tab exists because each phone fetched fixtures and ran the model itself with the
user's own provider keys. In v2 the server fetches fixtures, odds and results and runs the model
(PRD, Architecture). The Scan tab is therefore removed from phase 1 onward.

| Part of v1.3 Scan (`ui/scan/ScanScreen.kt`, `ScanViewModel.kt`) | In v2 |
| --- | --- |
| Date range picker and quick chips (Today, Tomorrow, Weekend, Next 3, Next 7) | Kept. Moved to the Matches tab as the date filter. |
| Competition chips | Kept. Moved to the Matches tab as the competition filter. The list becomes the 22 covered competitions. The "needs API-Football Pro" label is removed. |
| Fixtures grouped by day, then by competition, with sticky day headers | Kept. This becomes the fixtures list. Each row gains odds and a fetch time (M1). |
| Tick boxes, "Tick all", "Scan N" / "Scan all" button, live progress text, "Scans can take several minutes on free keys" | Removed. Nothing is scanned on the phone; predictions are already on the server. |
| "AI news research" switch, research limits, cost per match, month's spend | Removed. The match analyst runs on the server under the owner's cap. |
| Builder preferences (target odds per risk tier, max legs, corners/props switch) | Removed. The user builds bets in the builder; risk appetite and preferred markets move to assistant settings (P1). |
| "Run in background" switch | Removed. |
| Schedules tab (scheduled scans, alert threshold) | Removed. It depended on on-device scans and on notifications (OQ-18). |
| Error card with "Open Settings" for a missing key | Removed. Replaced by a plain "Could not load matches" state with Retry. |

The v1.3 Picks tab (the list of past scan results and the three-part suggestion detail in
`ui/suggestions/`) is also removed. Its useful parts move: the per-pick explanation ("Why this
pick", news lines, flag codes in plain words from `ui/suggestions/Explain.kt`) is reused on match
detail; "For you" on the Matches tab takes over the job of suggesting picks.

### 1.5 What happens to API-key settings

v1.3 Settings (`ui/settings/SettingsScreen.kt`) holds four provider keys, the Claude model id, AI
research limits, free-tier quotas and diagnostics. In v2 no provider key ships in or is entered
into the app (PRD, Compliance). From phase 1:

| Part of v1.3 Settings | In v2 |
| --- | --- |
| API key fields (Anthropic, football-data.org, API-Football, The Odds API), show/hide, "Get key" links | Removed. |
| Claude model id | Removed. |
| "AI research" card (enabled, matches per scan, searches per match, monthly budget, spend, Reset spend) | Removed. |
| Free-tier quotas | Removed. |
| "Run diagnostics" and the grouped diagnostics report | Replaced by a short "Service status" block: signed-in account, server reachable or not, time of the last fixtures update, app version. No provider names, quotas or keys. |
| "Notifications for scheduled scans" switch | Removed (OQ-18). |
| "Show the intro again" | Kept. It replays the new introduction cards (section 2.6), not sign-in. |
| About text (virtual money, estimates) | Kept and extended with the simulation statement (`COPY.md` C1). |

On the first start after upgrading from v1.3, keys stored on the phone are deleted from the
encrypted store without asking, and the upgrade notice (section 2.7) says so.

New Settings sections in v2:

1. Account: the Google account in use, Sign out, Delete account (section 16).
2. Profile: display name, avatar (section 3).
3. Assistant: the P1 settings and "What I learned about you" (section 14).
4. Sharing and privacy: sharing on/off, copying on/off (section 10.6), Blocked users (section 15).
5. Legal: Terms of use, Privacy notice, the simulation statement.
6. Service status and About.

### 1.6 When each tab appears

The plan delivers v2 in phases. The tab bar changes with them.

| Phase | Tabs shown | Notes |
| --- | --- | --- |
| 1 | Matches, Tournaments, Bets, You | Sign-in, profile, Matches and match detail are v2. Tournaments and Bets still show the v1.3 on-device data, imported once (OQ-17). Scan, Picks and key settings are already gone. |
| 2 | Matches, Tournaments, Bets, You | Tournaments and Bets become server-backed. Bets are singles only. |
| 3 | Matches, Tournaments, Feed, Bets, You | Builder, share, feed, copy. |
| 4 | same | Assistant settings, "For you", patterns, written analysis, extra markets. |

Phases 1 and 2 are the pilot. Section 20 says what the pilot shows and leaves out.

## 2. First run and sign-in (A1)

Replaces: the v1.3 three-card intro (`ui/onboarding/Onboarding.kt`), whose cards say "Add your
API keys", "Create your tournament" and "Run your first scan". The first and third no longer
apply. New: everything in this section.

No screen of the app other than those in this section can be reached without a signed-in account
that has confirmed age and accepted the terms.

### 2.1 Welcome

1. The user opens the app and is not signed in.
2. The Welcome screen shows the app name, one line saying what the app is, and the simulation
   statement in full (`COPY.md` C1). The statement is on this screen, not behind a link.
3. One button: "Continue with Google". There is no other way to sign in (owner decision,
   15 Nov), no email field and no password.
4. Links to Terms of use and Privacy notice open in-app reading screens.

### 2.2 (removed)

Email-link sign-in and the typed one-time code were removed on 15 Nov. The number is kept so that
later section numbers do not move.

### 2.3 Sign in with Google

1. The user taps "Continue with Google". The Android account chooser appears. A phone with no
   Google account gets Android's own "add account" step; the app adds nothing to it.
2. On success the app is signed in. On cancel the user is back on Welcome with no error. On
   failure a one-line error appears with "Try again" (`COPY.md` C22).
3. The same button serves new and returning users: there is no separate "register" form.

### 2.4 Age confirmation and terms (new accounts only)

Shown once, straight after the first successful sign-in of a new account, and again to any
account that has not completed it.

1. The screen repeats the simulation statement (`COPY.md` C1).
2. Two separate, unticked checkboxes:
   - age confirmation (`COPY.md` C2);
   - acceptance of the Terms of use and Privacy notice, each a link.
3. "Continue" is disabled until both are ticked.
4. A user who will not tick both can only tap "Sign out". On sign-out a new account that never
   completed this step is removed by the server.
5. The server records the time and the version of the terms accepted. The app does not ask for a
   date of birth (OQ-7).
6. If the terms change later, the user sees this screen again at next start with only the terms
   checkbox (OQ-25).

### 2.5 First profile

1. Display name field (3 to 20 characters, OQ-24), pre-filled from the Google name, and a grid of
   preset avatars with one preselected.
2. "Done" saves and continues. This step cannot be skipped because a name and avatar are shown to
   other members.

### 2.6 Introduction cards

Three cards, skippable, in the layout of the v1.3 intro (kept component, new content):

1. "Matches": every covered fixture has the same probabilities for everyone.
2. "Tournaments": create one or join with a code; balances are virtual and kept on the server.
3. "Build and share": combine legs in the builder; share and copy bets.

Each card has one action button (Open Matches, Open Tournaments, Done). "Skip" is always visible.
If the app was opened from an invite link, the cards are skipped and the join screen opens
(section 5.3).

### 2.7 Upgrading from v1.3

A user who installs v2 over v1.3 sees, after sign-in and before the introduction cards, a one-time
notice: what moved to the server, that stored provider keys were deleted from the phone, that
scheduled scans and their alerts no longer exist, and an offer to import v1.3 history (OQ-17).
"Import" or "Not now"; "Not now" leaves an "Import v1.3 history" entry in Settings.

### 2.8 Returning user

A signed-in user who completed 2.4 and 2.5 goes straight to the last-used tab. If the session has
expired, Welcome is shown and after sign-in the user returns to where they were.

## 3. Profile and preset avatar (A2)

New. v1.3 has no user profile. The You tab replaces the v1.3 Stats tab.

### 3.1 Your profile (You tab)

1. Header: avatar, display name, "Edit".
2. Lifetime record card with exactly four figures: bets (count of settled bets), hit rate (won
   divided by won plus lost; void bets excluded), return (total returned minus total staked,
   divided by total staked), tournaments won (count of closed tournaments finished in rank 1).
   Only tournament bets count. Practice bets are excluded from all four figures and the card
   says so in one line ("Tournament bets only").
3. Trophies: virtual prizes received (section 11.3).
4. "My patterns" (section 14.4) and "Assistant settings" (section 14.1).
5. With no settled bets the record card shows dashes and the empty-state text, never zeros that
   look like a result.

The v1.3 Stats content is treated as follows (`ui/stats/StatsScreen.kt`):

| v1.3 Stats block | In v2 |
| --- | --- |
| Profit, ROI, hit rate, average odds, W-L, streaks | Kept inside "My patterns", per tournament and overall. |
| Bankroll line with start and goal lines | Kept on the tournament home as "Your balance over time". The goal line is removed (OQ-10). |
| By bet type | Kept inside "My patterns" as single, single-match builder, multi-match builder. |
| Model accuracy (rolling won versus predicted, Brier scores, calibration, by market) | Removed from the phone: it was computed from on-device scan history, which no longer exists. Whether a server-fed version is shown is OQ-19. |

### 3.2 Edit profile

1. Tap "Edit". Change display name; pick a different preset avatar from the grid.
2. There is no camera, gallery or file option anywhere (PRD non-goal: no photo uploads).
3. "Save" applies the change everywhere the user is shown: leaderboards, feed, corrections log.

### 3.3 Another user's profile

Reached by tapping a name or avatar on a leaderboard, in the feed or on a bet.

1. Shows avatar, display name, the same four lifetime figures, trophies, and tournaments shared
   with the viewer.
2. Overflow menu: "Block" and "Report" (section 15).
3. It does not show the other user's email, assistant settings, patterns or note.

## 4. Tournament creation (T1, T2)

Changed: v1.3 creates tournaments in a dialog (`ui/tournaments/TournamentsScreen.kt`) and allows
editing and deleting them later. v2 uses a full-screen form, sends it to the server, and allows no
edit after creation.

### 4.1 Entry

Tournaments tab, "New" button (kept from v1.3), then a choice: "Create a tournament" or "Join with
a code".

### 4.2 The form

One scrolling screen with the sections below, in this order. Every field in T2 is present. Each
field shows its default, and a fixed note at the top says the rules cannot be changed after
creation (`COPY.md` C12).

| # | Field (T2) | Control | Default | Validation |
| --- | --- | --- | --- | --- |
| 1 | Name | Text, single line | empty | 3 to 40 characters |
| 2 | Dates | Start date and end date pickers | start today, end 30 days later | Start not in the past; end after start; both shown with the time zone used (OQ-11) |
| 3 | Competitions | Multi-select chips of the 22 covered competitions, grouped as in the PRD, with "Select all" | none | At least one |
| 4 | Starting balance | Number | 100 | Above 0 (OQ-15) |
| 5 | Allowed markets | Multi-select chips: match result, double chance, over/under goals, both teams to score; plus goalkeeper saves and offsides only if the server lists them as available | the four first-release markets | At least one |
| 6 | Staking rule | Choice: "No rule" or "Minimum share of balance until a threshold". The second shows two numbers: minimum share (percent) and threshold (balance) | No rule | Share 1 to 100; threshold above 0 |
| 7 | Odds cap | Number, "to 1" | 500 | 2 to 500 (upper bound to confirm, OQ-4) |
| 8 | Virtual prizes per final rank | A list of rows, "1st", "2nd", ..., each a short text; "Add rank" adds a row | one empty row for 1st | 0 to 10 rows; each up to 40 characters. A prize is a title only (section 11.3) |

Fields that exist in the v1.3 dialog but are not in T2 are removed: goal balance, minimum and
maximum single odds, "stake % above threshold", "prefer double chance", "one bet at a time", and
the free-text "other competitions" box (OQ-10). The v1.3 staking fields "Min stake %" and
"Until $" map onto field 6.

### 4.3 Review and create

1. "Review" opens a summary of all eight fields in sentences, for example "Stake at least 50% of
   your balance on every bet until your balance is above 100."
2. The summary repeats that rules cannot be changed, and that this is virtual money.
3. "Create tournament" sends the form. On success the tournament home opens with the invite card
   on top (section 5.1) and this tournament becomes the active one.
4. On a validation error from the server, the form reopens at the field named in the error. On a
   network error nothing is created and the form keeps its contents.

### 4.4 After creation

- The rules appear read-only under "Rules" on the tournament home, to every member.
- There is no Edit and no Delete for a tournament in v2 (T2 "at creation only"). The v1.3 "Edit
  tournament" dialog and "Delete tournament" button are removed.

## 5. Invite and join (T1)

New. v1.3 tournaments are private to one phone.

### 5.1 Invite (creator and members)

1. The tournament home shows an Invite card: the code (short, upper-case letters and digits) and
   two buttons, "Copy code" and "Share link".
2. "Share link" opens the Android share sheet with a line of text and the link (`COPY.md` C13).
   The app does not send invitations itself.
3. Only the creator sees "New code", which makes the old code and link stop working for people who
   have not joined yet.
4. Whether members other than the creator may see the code is covered by OQ-23; the default is
   that every member can share it.

### 5.2 Join by code

1. Tournaments tab, "New", "Join with a code". Type or paste the code. Letter case and spaces are
   ignored.
2. "Find" shows the tournament preview: name, creator's name and avatar, dates, number of members,
   and the full rules (the same sentences as 4.3).
3. "Join" adds the user as a member with the starting balance. The tournament home opens.
4. Errors, each with its own message (`COPY.md` C14): code not found; tournament has ended; you
   are already a member (opens the tournament); the creator has blocked you or you have blocked
   the creator (shown as "code not found", OQ-13).

### 5.3 Join by link

1. Tapping an invite link opens the app at the preview in 5.2 step 2.
2. If the user is not signed in, sign-in and sign-up (section 2) run first and the preview opens
   afterwards; the invite is not lost.
3. If the app is not installed, the link opens a plain page that shows the code and says the app
   is installed directly by invitation. It has no store link (PRD: no public store release) and no
   bookmaker content (OQ-30).

### 5.4 Invite-only

There is no list of public tournaments, no search by name and no way to see a tournament's
leaderboard, members or bets without being a member.

### 5.5 Leaving

A member can leave from the tournament home overflow menu. Their row stays on the leaderboard
marked "left", their pending bets still settle, and they cannot place new bets or rejoin (OQ-23).

## 6. Fixtures list (M1, M5)

Replaces the v1.3 Scan tab's Calendar view and the Picks list. Reuses the date filter, the
competition filter and the day/competition grouping from `ui/scan/ScanScreen.kt`.

### 6.1 Layout

1. Filter row: date range (default today to today plus 2 days; quick chips kept), competitions
   (default: the active tournament's competitions, or all 22 in Practice).
2. View switch: "All matches" (kickoff order) and "For you" (assistant order, section 14.3). "For
   you" appears in phase 4.
3. Fixture rows grouped under sticky day headers, then competition.

### 6.2 A fixture row

Each row shows:

- kickoff time in the phone's time zone, home team, away team, each team name with its badge
  immediately before it (M6, section 19);
- the three match-result odds (home, draw, away) from the bookmaker, when the server has them;
- the fetch time of those odds as a relative time ("odds 2 h ago"); tapping it shows the exact
  time. Section 20.4 says how older odds are labelled;
- "No bookmaker odds" in place of the odds when there are none. The row is still tappable;
- a small mark when the fixture's competition or all of its markets are not allowed in the active
  tournament.

Tapping an odds cell adds that leg to the builder (section 8). Tapping anywhere else opens match
detail.

### 6.3 States

- Loading: skeleton rows.
- Empty: "No matches in these dates" with the next date that has matches, as v1.3 does.
- Offline or server error: the last cached list with a banner "Showing saved data from {time}";
  odds cells are not tappable while offline, because a bet cannot be priced.
- A fixture that has kicked off stays in the list until the end of its day, marked "Started", and
  nothing on it can be added to the builder.

### 6.4 Same for everyone (M5)

Odds, fetch times and every shared-forecast probability on this list and on match detail come from the server and
do not depend on who is signed in. The only figure that differs between phones is the labelled "My model" row on match
detail (section 7.1); the list shows none. "For you" changes the order of rows and adds an assistant note
under a row; it never changes a number.

## 7. Match detail (M2, M3, M4, M5)

Kept and changed: `ui/match/MatchDetailScreen.kt`. v1.3 opens it from a scan result
(`match/{sid}/{fid}`) and shows only the picks that scan produced. v2 opens it from any fixture
and reads everything from the server.

### 7.1 Sections, top to bottom

| Section | v1.3 | v2 |
| --- | --- | --- |
| Scoreboard header: competition, teams, kickoff, expected goals, ratings, confidence badge, "How to read" | exists | Kept. Adds the odds fetch time and the time the forecast was made. Adds each team's badge above its name, the largest badge size in the app (M6, section 19). The form, injuries and lineups blocks below show the small badge beside each team heading. |
| Match result: model and market bars, biggest gap called out | exists | Kept. |
| Markets table (M2) | partly (Over 2.5 and BTTS rows) | Changed. One block per market offered for this fixture: match result, double chance, over/under goals for each offered line, both teams to score, and count markets when offered. Every outcome row shows: model probability, bookmaker odds, implied probability, gap in points, and an "Add" button. Where there is no bookmaker price the row shows the model probability and "Model-priced {odds}" and leaves implied probability and gap empty. |
| My model row (D1, Option A) | partly: v1.3 showed one blended number | New. Under the shared row of match result, over 2.5 and both teams to score: a labelled "My model" row with a one-line explainer, the gap to the shared forecast, and the missing, weaker or loading states. No "Add" on it. Wording and rules: `FORECAST_LABELS.md`, `COPY.md` C27. |
| Break-even warning (M4) | exists as `BreakEvenLine` and in the pick cards | Kept with the v1.3 wording (`COPY.md` C4). Shown on every outcome row whose model probability is below 1 divided by its bookmaker odds. |
| "What the model sees" (reasons) | exists | Kept, fed by the server: recent form and team ratings. |
| Injuries and lineups (M3) | only as "News:" lines | New block. Lists unavailable players and confirmed lineups when the server has them; otherwise the line "No injury or lineup data for this match yet." Nothing is invented. |
| Written analysis (M3) | "News and sources" from on-device research | Changed. One short written analysis per fixture, the same for all users, with the time it was written. When none exists yet: "No written analysis yet." with the reason when known (more than 48 hours to kickoff, or monthly limit reached). |
| "Picks evaluated for this match" | exists | Removed. Its role is taken by the markets table, where every outcome can be added. |
| Assistant note | none | New, phase 4. One or two sentences worded for this user, clearly labelled "Assistant", placed below the shared content. It never shows a probability different from the tables. |
| Footer disclaimer | exists | Kept (`COPY.md` C3). |

### 7.2 "How to read this" sheet

Kept from v1.3 with its existing explanations of expected goals, model and market bars, value,
break-even, confidence and fair price. Added entries: "Model-priced", "Implied probability" and
"Gap", "Shared forecast" and "My model" (C27). The v1.3 entry about the learning model's confidence is
reworded to refer to the shared forecast.

### 7.3 After kickoff

Once a fixture has kicked off the "Add" buttons are disabled and a line says the match has
started. Probabilities and odds remain as they were before kickoff, with their times. After full
time the final score is shown when the server has it.

## 8. Bet builder (B1 to B6, P4)

Changed: the v1.3 bet slip (`ui/slip/BetSlip.kt`). In v1.3 each slip entry becomes its own bet,
the user types odds and stake freely, and the bet is written to the phone's database. In v2 the
slip becomes the builder: its legs form one bet, the server prices it, and the server places it.

### 8.1 Adding legs

1. The user taps an odds cell on the fixtures list or an "Add" button on match detail. The button
   changes to "Added" (v1.3 "In slip" behaviour) and tapping again removes the leg.
2. The builder bar above the tabs shows the number of legs, the payout odds and "Review" (kept
   component, new content).
3. Legs may come from one fixture (single-match builder) or several (multi-match builder). The
   user does not choose a mode; the builder header says which it is. A multi-match builder may
   hold more than one leg from the same fixture.
4. The 21st leg is refused with the leg-limit message (`COPY.md` C7) and the builder is unchanged.
5. The builder holds one bet at a time (OQ-27). It survives leaving the screen and restarting the
   app (PRD Architecture: "unsent bet slip").

### 8.2 The builder sheet

Top to bottom:

1. Header: "Single", "Single-match builder" or "Multi-match builder", leg count "n of 20", "Clear".
2. Where to place: tournament picker (kept from the v1.3 slip), listing tournaments the user is a
   member of that are open, plus "Practice (no tournament)". Under it: balance, and the staking
   rule minimum when one applies.
3. Leg list. Each leg shows fixture (both team names, each with its small badge, section 19),
   kickoff, market and selection, the leg's model probability
   (B2), its price, and a price source tag: "Bookmaker" or "Model-priced". A remove button on each.
4. Totals block (B2): combined probability; payout odds; a line saying how the payout odds were
   formed; the line "Priced from the shared forecast." (C27); no My model figure anywhere in the builder; the break-even warning when the combined probability is below 1 divided by the payout
   odds (M4 wording).
5. Stake field with the assistant's suggested stake as a tappable chip (phase 4) and "Returns
   {amount} if it wins".
6. "Explain this price" (P4, section 14.5).
7. Primary button "Place bet in {tournament}" or "Save practice bet".
8. Footer (`COPY.md` C3).

Odds and stake are no longer free-text as in v1.3: odds are read-only, set by the server.

### 8.3 Pricing rules as the user sees them (B3, B5)

The app never multiplies leg probabilities itself. After every change the builder asks the server
for a price and shows a short "Pricing..." state on the totals block; the place button is disabled
until the price returns.

| Builder contents | Combined probability shown | Payout odds shown | Tags |
| --- | --- | --- | --- |
| One leg with a bookmaker price | The leg's model probability | The bookmaker odds | "Bookmaker" |
| One leg with no bookmaker price | The leg's model probability | Model price less the margin | "Model-priced" |
| Several legs, each from a different fixture, all with bookmaker prices | From the server | Product of the bookmaker odds | every leg "Bookmaker" |
| Several legs from different fixtures, some without a bookmaker price | From the server | Bookmaker odds for the legs that have them, model price less the margin for the others | per leg |
| Two or more legs in the same fixture | From the joint model of that match; not the product of the leg probabilities | Model price less the margin for that fixture's legs as a group | the group is tagged "Model-priced" and shows one group price, not per-leg prices |
| Multi-match builder that includes a same-fixture group | Each fixture priced as above, then combined by the server | As above, combined by the server | per leg or per group |

When a same-fixture group is model-priced even though its legs individually have bookmaker prices,
the builder says why (`COPY.md` C6): bookmaker prices for separate legs cannot simply be
multiplied when the legs depend on each other. The treatment of same-fixture groups inside a
multi-match builder is the reading of B5 this document assumes (OQ-26).

### 8.4 Contradictory legs (B4)

1. Legs contradict when they cannot all win, for example "Under 1.5 goals" with "Both teams to
   score: yes", or "Home win" with "Draw or away".
2. When the user adds a leg that contradicts one already in the builder, the server's pricing
   reply says so. The new leg is not added. A message names both legs in words (`COPY.md` C5) and
   offers "Replace" (swap the old leg for the new one) and "Keep current".
3. The same market on the same fixture cannot be picked twice with different selections; choosing
   a second selection is treated as this contradiction case.
4. Legs that are not contradictory but where one makes another certain (for example "Over 2.5"
   with "Over 1.5") are also refused, with the redundant-leg message (`COPY.md` C5b), because the
   second leg adds nothing. The PRD does not ask for this; see OQ-28.
5. A contradictory builder can never reach the place button.

### 8.5 Odds cap (B6)

1. The cap is the selected tournament's odds cap. Practice bets use the default 500.
2. When the uncapped payout odds are above the cap, the totals block shows the capped figure as
   the payout odds, the uncapped figure struck through beside it, and the cap message
   (`COPY.md` C8). Returns are calculated from the capped odds.
3. The bet can still be placed at the capped odds. This follows the PRD wording "capped"; the
   alternative of refusing the bet is OQ-4.
4. Changing the tournament in the picker re-applies that tournament's cap, allowed markets and
   competitions (section 9.2).

### 8.6 Other builder messages

All in `COPY.md` C7: leg limit reached; a leg's fixture has kicked off (the leg is removed
automatically with a notice); a price changed since it was added (old and new shown, the user must
confirm, OQ-22); a market or competition is not allowed in the selected tournament; stake below
the staking-rule minimum; stake above balance; pricing unavailable (offline or server error) with
Retry. In every case the place button stays disabled until the problem is gone.

## 9. Placing a bet in a tournament (T3, T4)

Changed: v1.3 "Track N bets" writes pending bets to the phone and the user later marks them Won or
Lost. v2 sends one bet to the server, which checks, prices, records and later settles it.

### 9.1 Steps

1. In the builder the user picks the tournament (default: the active one) and enters a stake.
2. The stake field enforces what the phone can check at once: a number above 0, not above the
   balance shown, and not below the staking-rule minimum. The minimum is shown as a sentence,
   reusing the v1.3 slip's rule line, for example "Rule: stake at least 50.00 (50% of your balance)
   until your balance is above 100."
3. The user taps "Place bet in {tournament}". A confirmation sheet shows the legs, payout odds,
   stake, possible return, "Priced from the shared forecast." (C27), the lock time ("You can cancel until {earliest kickoff}"), and when
   others will see it (`COPY.md` C9: each pick when its match kicks off).
4. "Confirm" sends the bet. The button shows progress and cannot be tapped twice.
5. The server replies with one of:
   - Placed: the builder empties; a receipt shows bet id, odds recorded at placement (T4), stake
     and new balance; "View bet" opens bet detail.
   - Price changed: the sheet shows old and new odds and asks the user to confirm again or go back.
   - Refused: the reason in plain words (kicked off, rule broken, balance too low, tournament
     ended, not a member). The builder keeps its legs.
6. If the phone gets no reply, the app does not assume either result. It shows "Checking..." and
   asks the server whether the bet exists before letting the user try again, so one tap can never
   place two bets.

### 9.2 Tournament rules in the builder

When a tournament is selected, legs that break its rules are marked and the place button is
disabled until they are removed: competition not included, market not allowed, fixture kicks off
outside the tournament's dates. One "Remove legs that are not allowed" action clears them all.

### 9.3 Balance (T3)

The balance shown anywhere in the app is the last value read from the server, with its time when
it is older than a minute. There is no field, dialog or gesture in v2 that sets a balance. The
v1.3 "Balance after (optional)" field and manual start-balance edits are removed.

### 9.4 Cancelling a bet before it locks (T4)

Decided by the owner on 15 Nov: the owner of a bet can cancel it until its first leg kicks off, by
server time, and the stake is returned.

1. Who and when. Only the bet's owner, and only until the lock. For a bet with several matches the
   lock is the earliest kickoff; once it has passed, the whole bet stays, including picks whose
   matches are days away. Practice bets follow the same rule, with no balance to return (OQ-36).
2. Where. On bet detail, as a "Cancel bet" button under the bet's details, with the line "You can
   cancel until {lock time}." above it. The Bets list has no cancel control of its own: a bet
   with status Open opens bet detail. The placement receipt reaches the same place through "View
   bet". Nobody else is ever shown the button.
3. Confirmation. Tapping "Cancel bet" opens a dialog (`COPY.md` C24) that names the stake and the
   tournament it goes back to and says a cancelled bet cannot be restored. Buttons: "Cancel bet"
   and "Keep bet". "Keep bet" and a tap outside close the dialog and change nothing.
4. Result. The server cancels the bet and returns the full stake. Bet detail shows status
   Cancelled and the new balance. The bet stays in the owner's Bets list as Cancelled, and both
   the stake and its return stay on record. A cancelled bet does not count in the hit rate, the
   bet count or the lifetime record.
5. What others see. Nothing of the bet, before or after. The count of that member's bets not yet
   shown goes down by one (sections 10.2 and 11.2). If the bet had been posted to the feed or
   shared by link, the post is removed and the link shows "This bet is not available".
6. A moment too late. The server decides by its own clock. If the first match has kicked off when
   the request arrives, the server refuses it and nothing changes: the stake stays placed. The app
   shows the "this bet has locked" message (`COPY.md` C24), closes the dialog, and reloads bet
   detail with status Locked and no "Cancel bet" button. The message is a plain statement, not
   an error: nothing went wrong.
7. The button also goes away by itself when the lock passes while the screen is open. The
   countdown follows server time (section 17, rule 2), so a wrong phone clock neither adds nor
   removes time.
8. No reply. If the phone gets no answer, the app does not assume either result. It shows
   "Checking..." and asks the server for the bet's state before letting the user try again, as
   for placement (section 9.1, step 6).
9. Offline, the button is disabled (section 17, rule 3).
10. There is no editing of a placed bet. To change a bet, the user cancels it and places a new
    one at the current odds.

### 9.5 The Bets tab

Changed from `ui/tracker/TrackerScreen.kt`.

| v1.3 Bets element | In v2 |
| --- | --- |
| Summary card (balance, W-L, hit rate versus predicted, balance chart) | Kept, read from the server. Goal progress removed. |
| Bet list with status pills | Kept. Each leg line shows both team names with their small badges (M6, section 19). Statuses: Open (before lock), Locked (after kickoff, not settled), Won, Lost, Void, Cancelled. A bet with a voided leg shows "Re-priced" with old and new odds. |
| "Add bet" button and the add/edit bet dialog with manual legs | Removed. Bets come only from the builder. |
| Quick "Won" / "Lost" / "More..." and the Undo banner | Removed. Settlement is automatic (T5). |
| Settle dialog (Won, Lost, Void, Cashed out, payout, balance after) | Removed. "Cashed out" does not exist in v2 (PRD: no cash-out). |
| Delete bet | Removed. A bet can only be cancelled before lock. |
| "Lessons (60 days)" card | Removed with on-device learning. Replaced by "My patterns" (section 14.4). |

A filter at the top switches between the active tournament, each other tournament, and Practice.

### 9.6 Settlement as the user sees it (T5)

1. After full time the server settles each leg from the results feed and then the bet. The bet
   moves to Won or Lost and the balance changes; the user sees this the next time the app reads
   from the server. There is no notification (PRD non-goal; OQ-18).
2. A leg that still has no result data 48 hours after kickoff is voided. The bet is re-priced
   without it and bet detail shows: which leg was voided and why, the odds before and after. If
   every leg is voided the bet is Void and the stake is returned.
3. While waiting, a locked bet shows "Waiting for the result" and, after a few hours, "Result data
   is late. If none arrives by {time}, this leg will be voided."

## 10. Share, feed and copy (S1 to S4)

New. v1.3 has no sharing.

### 10.1 Sharing a bet (S1)

1. On bet detail, or on the placement receipt, the user taps "Share".
2. A sheet offers two independent choices: "Post to feed" and "Share link". Before either, the
   sheet states who will see the bet and when (`COPY.md` C9).
3. "Post to feed" makes the bet appear in the Feed of the members of the sharer's tournaments
   (scope in OQ-8). "Share link" opens the Android share sheet with a link to the bet.
4. A shared bet shows a "Shared" mark on the sharer's bet detail, with "Stop sharing", which
   removes it from the feed and makes the link stop working.
5. If the user has turned sharing off (section 10.6) the Share button is replaced by a line that
   says so, with a link to the setting.

### 10.2 What is visible, and when (S2)

Decided by the owner on 15 Nov. A tournament bet is shown to other members leg by leg. Each leg
is revealed at its own kickoff, by server time. Until a leg's kickoff nobody but the owner
receives that leg. Before the bet's first kickoff, others learn only that a bet exists, as part
of a count.

| Bet | Viewer | Before the bet's first kickoff | From the first kickoff, while some legs have not kicked off | Once every leg has kicked off |
| --- | --- | --- | --- | --- |
| Tournament bet, shared or not | The owner | Everything | Everything | Everything |
| Tournament bet, shared or not | Another member of that tournament | Only that it exists: it is counted in "{n} bets placed, not shown yet" on the member's bet list and in the leaderboard's open-bets count. No leg, fixture, kickoff time, stake, odds or time of placing. | A partly shown bet (below): the legs that have kicked off, and the stake (OQ-33). Not the other legs, the payout odds or the possible return. | The full bet: every leg, odds, stake, status. |
| Tournament bet, posted to the feed or shared by link | Another member / link holder | A placeholder card: sharer's name and avatar, the tournament name, and the line that picks appear as their matches kick off. No kickoff time or countdown, because a time would point to the match (OQ-35). | The same partly shown bet, in the feed and by link. | The full bet, in the feed and by link. |
| Tournament bet | A user who is not a member of that tournament | Nothing, even with the link. | With the link only, if shared, and only the same partly shown bet; never through a leaderboard or member list (OQ-9). | With the link only, if shared. |
| Practice bet, not shared | Anyone else | Nothing | Nothing | Nothing |
| Practice bet, shared | Feed audience / link holder | The full bet at once | The full bet | The full bet |
| Any bet | A user the owner has blocked, or who has blocked the owner | Nothing | Nothing | Nothing through feed, link or profile (OQ-13) |

Rules that follow from the decision:

1. The owner's sharing switch does not change the second row. Members of a tournament see each
   other's tournament bets in that tournament, leg by leg from each leg's kickoff, on the member's
   bet list reached from the leaderboard (PRD Decisions, "Sharing switch", read with the 15 Nov
   decision).
2. Legs in the same match kick off together and are revealed together.
3. A cancelled bet (section 9.4) is never revealed.
4. The hiding is enforced by the server: until a leg's kickoff the server does not send that leg
   to anyone but the owner, and until the bet's first kickoff it does not send the stake. The app
   does not receive hidden fields and then hide them.
5. A bet with one match has no partly shown state: it goes from counted to fully shown at its
   kickoff. This is every bet in the pilot (section 20).

#### What a partly shown bet looks like to another member

The same layout is used on the member's bet list, on a feed card and on bet detail.

1. Header: the owner's name and avatar, the tournament, and the bet's status (Locked, or Lost if
   a shown pick has already lost).
2. A count line: "{k} of {m} picks shown" (OQ-35).
3. The shown picks, in kickoff order. Each has the fixture with both badges, the market and
   selection, the odds recorded for that pick at placement (for picks in one match, the one price
   of that group), and the pick's result: Waiting, Won, Lost or Void.
4. One line for all the picks not yet shown: "{n} more picks. Each one appears when its match
   kicks off." (`COPY.md` C9). There are no blank rows, no fixtures and no kickoff times for them.
5. Stake: shown from the bet's first kickoff (OQ-33).
6. Payout odds, combined probability and possible return: not shown. In their place the line
   "Shown when every pick is shown." This is because the total price together with the shown
   picks would give away the price of the hidden ones (OQ-33).
7. No Copy button (section 10.4). The overflow keeps "View profile", "Report" and "Block".
8. If the bet is already Lost, the picks not yet shown still stay hidden until their own kickoff.
9. When the last pick kicks off, the count line and the hidden-picks line go, and the payout odds
   and return appear.

### 10.3 The Feed tab

1. A list of cards, newest first. Each card: sharer's avatar and name, tournament name or
   "Practice", time shared, legs (fixture with both teams' small badges, section 19; selection), payout odds, combined probability at
   placement, stake as a share of the sharer's balance at placement for tournament bets (so
   members can compare risk without comparing wallets), status (Open, Locked, Won, Lost, Void).
   For a tournament bet seen by another member, each of these appears only when section 10.2
   allows it.
2. A filter chip row: All, then one chip per tournament.
3. Card actions: "Copy" (section 10.4) when allowed; overflow with "View profile", "Report",
   "Block".
4. There are no comments, reactions or messages (PRD non-goal).
5. Placeholder cards (10.2) show no picks, no time and no countdown, and no actions except the
   overflow. A partly shown tournament bet uses the layout in 10.2.
6. Empty state (`COPY.md` C11).

### 10.4 Copy (S3)

Copying is for practice bets. A tournament bet cannot be copied by another member, at any time.
The reason is short: each pick of a tournament bet is shown to others only when its match kicks
off (section 10.2), and a copy never includes a pick whose match has started (S3). So every pick
another member can see is one that can no longer be copied, and the picks that could still be
copied are ones they cannot see. This replaces the "Copy n of m picks" case that the earlier
whole-bet reveal allowed for tournament bets. The PRD already accepts that copying mainly serves
practice bets (Decisions, "Copying tournament bets"). The app says this in one plain line where
the button would be, never leaves a missing button unexplained, and never suggests something
went wrong.

What each shared bet shows in place of, or beside, the Copy button:

| Shared bet | What the viewer sees |
| --- | --- |
| Practice bet, no match started | "Copy". |
| Practice bet, some matches started | "Copy {n} of {m} picks", with the line that started matches are left out. |
| Practice bet, every match started | No Copy button. The line that it cannot be copied because every match has started. |
| Tournament bet, at any time (placeholder, partly shown or fully shown) | No Copy button. One line: tournament bets cannot be copied, because each pick appears only when its match kicks off (`COPY.md` C9). |
| Owner has turned copying off | No Copy button and the line "{name} has turned copying off." |

The server applies the same rule: a copy request for another member's tournament bet returns no
picks, whatever the app sends.

Steps (practice bets):

1. The user taps "Copy" or "Copy {n} of {m} picks" on a feed card or on a shared bet's detail.
2. If picks will be left out, a sheet says so before anything is loaded: how many picks will be
   copied, which are left out, and that their matches have started. Buttons: "Copy {n} picks" and
   "Cancel".
3. If the builder already holds legs, the app asks: "Replace the picks in your builder?" with
   Replace and Cancel.
4. The remaining legs are loaded into the copier's builder. The server prices them at current
   odds; the original bet's odds are not carried over. The builder shows a line "Copied from
   {name}. Odds are today's, not the original {odds}." and, when picks were left out, "{n} of {m}
   picks. The others had already started."
5. If the last remaining match kicks off between showing the button and the tap, nothing is
   loaded and the "cannot be copied" message is shown.
6. The stake is not copied. The copier chooses tournament or Practice and a stake as for any bet;
   a tournament's rules apply (section 9.2). A copied practice bet may be placed in a tournament.
7. A bet placed from a copy shows "Copied from {name}" on its detail. The original owner sees a
   count "Copied n times" on their bet, not who copied.

### 10.5 Bet detail

One screen for the owner and for viewers. Each leg shows both team names with their badges
(M6, section 19); this applies equally when the screen is opened from a share link. Owner sees: legs with status, odds at placement,
stake, return, tournament, placed time, lock time, share state, Cancel (before lock), Share, any
re-pricing or correction history. A viewer sees the same without Cancel and Share, and with Copy
when allowed. Another member viewing a tournament bet sees only what section 10.2 allows: the
partly shown layout until every pick has kicked off, and never the lock time before the first
kickoff.

### 10.6 Turning copying or sharing off (S4)

Settings, "Sharing and privacy", two switches, both on by default:

1. "Let others copy my bets". Off: the Copy button disappears from all of the user's shared bets,
   including ones already shared.
2. "Sharing". Off: the Share button is removed from the user's bets, bets already shared leave the
   feed, and their links stop working. The "copy" switch is shown disabled and off.

What turning sharing off does not change is stated under the switch (`COPY.md` C10): members of a
tournament can still see the user's bets in that tournament, each pick from its kickoff, on the
leaderboard's member view. This is the owner's decision of 13 Nov (PRD Decisions, "Sharing switch").

## 11. Leaderboard and prizes (T6)

New. v1.3 shows only the user's own balance per tournament.

### 11.1 Tournament home

Sections: header (name, dates, state: Not started, Running, Ended - settling, Closed); your
balance and "Your balance over time" chart; Invite card (while not closed); Leaderboard; Rules;
Prizes; Members; Corrections log (section 12.3). The Rules section carries one line: "Bets here are priced from the shared forecast." (C27).

### 11.2 Leaderboard

1. One row per member: rank, avatar, display name, balance, return, hit rate, and the number of
   open bets. The open-bets number counts bets not yet shown as well; it is the only thing the
   row says about them.
2. Order: balance, highest first. Ties share a rank and are listed by return, then by name.
3. Return is balance minus starting balance, divided by starting balance, shown as a signed
   percentage. Hit rate is won bets divided by won plus lost bets; a member with no settled bets
   shows a dash.
4. The viewer's own row is highlighted and pinned at the bottom when off screen.
5. Tapping a row opens that member's bets in this tournament, subject to section 10.2: bets and
   picks that have kicked off, and above them the line "{n} bets placed, not shown yet" when there
   are any. The leaderboard rows themselves show people (avatars), not teams, so they carry no
   badges; the member's bet list behind a row shows badges on every shown pick as the Bets tab
   does (section 19).
6. The leaderboard reads from the server and shows "Updated {time}". Pull to refresh.
7. A member who deleted their account stays listed as "Deleted user" with a neutral avatar, with
   the same balance, return, hit rate and bets (owner decision, 15 Nov; section 16). The row
   opens the bets but no profile. A member who left stays listed, marked "left" (OQ-23).

Stakes that are not yet shown (owner decision, 15 Nov: the leaderboard must not reveal a hidden
stake):

8. The balance on the leaderboard does not yet take off the stake of a bet whose first match has
   not kicked off. The stake is taken off the leaderboard balance at that kickoff, when the bet
   stops being cancellable and its first pick is shown. A balance, a return or a rank therefore
   never moves because someone placed or cancelled a bet.
9. Every row is worked out this way, the viewer's own included, so all members see the same
   leaderboard (OQ-34).
10. The leaderboard explains this in a fixed line under its title, always visible, not behind a
    tap: "Stakes on bets that have not started are not shown yet. A balance changes when a bet's
    first match kicks off." (`COPY.md` C26). An info button beside it opens a short sheet with
    the same thing at more length.
11. The viewer's own row carries a second line when it applies: "Available to stake: {amount}.
    {amount} is on bets that have not started." The "Your balance" card on tournament home shows
    the available balance, which is the one the builder checks stakes against (section 9.3).
12. The server sends each member only the leaderboard balance of other members. It does not send
    another member's available balance, hidden stake, or the time a bet was placed.

### 11.3 Prizes

1. The Prizes section lists the creator's prize text for each rank, for example "1st - Golden
   Boot". With no prizes set it says so.
2. When the tournament closes (end date passed and every bet settled or voided, OQ-11), the server
   credits prizes: the state changes to Closed, the final leaderboard is frozen, each prize row
   shows the winner's name, and each winner gets the prize as a trophy on their profile. The
   rank-1 member's "tournaments won" count rises by one.
3. A prize is a title typed by the creator for a final rank. It is shown as a trophy on the
   winner's profile. It has no balance value, cannot be transferred and cannot be exchanged for
   anything (PRD Decisions, "Virtual prizes").
4. On a tie for a prize rank, every tied member receives that prize.
5. The next time a member opens the app after closing, the tournament home shows a "Final result"
   card with their rank and any prize. No notification is sent.

## 12. Creator correction (T7)

New. In v1.3 the user settles and re-settles their own bets by hand.

### 12.1 Who and when

Only the creator sees the action. It is available on any settled bet (Won or Lost) in their
tournament, including their own, until the tournament is Closed (OQ-11, OQ-12).

### 12.2 Steps

1. The creator opens a member's settled bet from the leaderboard and chooses "Void this bet" from
   the overflow menu.
2. A sheet explains the effect in numbers before anything happens: "{name}'s bet will be voided.
   The stake of {stake} is returned and the payout of {payout} is taken back. {name}'s balance
   changes from {old} to {new}."
3. A reason is required (10 to 200 characters).
4. "Void bet" sends the correction. The server applies it; the app does not change any balance.
5. The bet shows status Void with a "Corrected by creator" mark, the reason and the time.
6. The only correction is to void. The creator cannot change a result from lost to won, edit odds
   or stake, or set a balance (T7 says "void"; T3).
7. A correction cannot be undone by the creator (OQ-12).

### 12.3 Corrections log

1. The tournament home has a "Corrections" section, visible to every member, newest first.
2. Each entry: time, creator's name, whose bet, the bet's legs in short, the result before, the
   balance change, and the reason. Tapping opens the bet.
3. With none: "No corrections in this tournament."
4. The affected member sees a banner on the tournament home the next time they open it: "The
   creator voided one of your bets. See Corrections."
5. Entries cannot be edited or removed by anyone in the app.

## 13. Tournament list (Tournaments tab)

Changed from `ui/tournaments/TournamentsScreen.kt`.

| v1.3 element | In v2 |
| --- | --- |
| Tournament cards with balance, goal progress, rules summary, "Make active" | Kept without goal progress. Adds rank ("3rd of 8"), state and end date. |
| "New" button opening the create dialog | Kept; opens the Create / Join choice. |
| Tap a card to edit | Changed: opens the tournament home. |
| Delete tournament | Removed. |
| Empty state "No tournaments yet" | Kept with new text and two actions: Create, Join with a code (`COPY.md` C11). |

Closed tournaments move under a "Finished" heading.

## 14. Assistant (P1 to P5)

New. It replaces three v1.3 things: the scan's builder preferences, the Bets tab's "Lessons" card
and the per-phone learning described in `NOTES_ML.md`, none of which exist in v2.

### 14.1 Assistant settings (P1)

Settings, "Assistant" (also reachable from the You tab). One screen:

| Setting (P1) | Control | Default |
| --- | --- | --- |
| Risk appetite | Three choices: Cautious, Balanced, Bold | Balanced |
| Favourite leagues | Multi-select from the 22 covered competitions | none |
| Favourite teams | Search-and-add list of teams from covered competitions. Each search result and each chosen team shows its small badge before its name (M6, section 19) | none |
| Preferred markets | Multi-select from the markets the app offers | none |
| Stake style | Three choices: Smallest the rules allow, Steady share of balance, Scaled to confidence | Smallest the rules allow |
| Note to the assistant | Free text with a live counter "n / 500" | empty |

1. The top of the screen carries the fixed line that settings change order, stake suggestions and
   wording only, and never a probability (`COPY.md` C15).
2. The note cannot exceed 500 characters: typing stops at 500 and pasting longer text is cut with
   a notice.
3. Changes save when the user leaves the field; a "Saved" tick confirms.
4. A link "What I learned about you" opens section 14.6.

### 14.2 What the assistant may and may not do (P2, M5)

May: order fixtures and picks in "For you"; suggest a stake inside the tournament's rules; write
the assistant note on match detail and the explanation in the builder in words fitted to the user.
May not: show a probability, odds figure or gap that differs from the shared one; hide a
break-even warning; hide a fixture from "All matches"; send notifications; urge the user to bet.

### 14.3 "For you" view

1. The same fixtures as "All matches" for the chosen dates and competitions, in the assistant's
   order, with one line under each row saying why it is placed there in terms of the user's
   settings ("One of your favourite teams", "Matches your preferred market: over/under").
2. Each highlighted pick shows the shared model probability, odds and, when it applies, the
   break-even warning exactly as on match detail.
3. A fixed line at the top: "Same numbers as everyone. Only the order is personal."
4. With no settings and no history the view says so and links to Assistant settings; it then shows
   kickoff order.

### 14.4 My patterns (P3)

You tab, "My patterns". Three tables, each with a period filter (30 days, 90 days, all) and a
tournament filter:

1. Results by market: for each market, bets, won, lost, hit rate, staked, returned, net.
2. Results by odds range: the same columns for ranges 1.01-1.50, 1.51-2.00, 2.01-3.00, 3.01-5.00,
   5.01-10.00, above 10.
3. Where you bet against the model: legs the user placed where the model probability was below
   break-even at the odds taken; count, hit rate, net result; and the same figures for the legs
   where it was at or above break-even, side by side.

Rules for this screen: losses are shown as plainly as wins, in the same size and position, with
net results signed and never rounded in the user's favour; a row with fewer than 10 settled bets
carries "Too few bets to judge"; there is no praise, streak celebration or call to place a bet
(PRD Compliance). The v1.3 lines "On a run of n wins" and "Be stricter" are not carried over.

### 14.5 "Explain this price" (P4)

1. In the builder, with at least one leg and a valid price, the user taps "Explain this price".
2. A panel shows, from the same server reply as the totals block: each leg's probability, the
   combined probability, the payout odds (the B2 numbers, unchanged), and a written explanation of
   a few sentences: how same-match legs affect each other, which legs are bookmaker-priced and
   which model-priced, the margin, the cap if it applied, and the break-even comparison.
3. The explanation is worded for the user (short or detailed according to settings) but states no
   number that is not in the tables above it.
4. It works for any builder that can be priced, in a tournament or in Practice. For a builder that
   cannot be priced (contradiction, offline), the button is disabled.
5. Whether the text is written by a template or by a Claude API call is OQ-20.

### 14.6 "What I learned about you" and reset (P5)

Settings, "Assistant", "What I learned about you".

1. A plain-words explanation of profiling at the top (`COPY.md` C16).
2. "What you told me": the P1 settings, each with an Edit link.
3. "What I worked out from your bets": a list of statements in sentences, each with the evidence
   behind it, for example "You mostly bet on over/under goals (41 of your last 60 legs)." and "You
   usually stake close to the minimum the rules allow." Only statements the assistant actually
   uses are listed; if it uses something, it is listed.
4. "What I do not use": email address, contacts, location, other users' data.
5. "Reset what you learned" opens a confirmation that says exactly what is cleared and what is
   not (`COPY.md` C17). Two choices: "Reset learned patterns" (keeps P1 settings) and "Reset
   everything" (also clears settings and the note).
6. After reset the "worked out" list is empty with the line "Nothing yet. I start again from bets
   you place from now on.", and "For you" behaves as for a new user. Bets, balances and the
   lifetime record are not changed by a reset (OQ-21).

## 15. Block and report (A4)

New.

### 15.1 Where

"Block" and "Report" are in the overflow menu on: another user's profile, a feed card, a shared
bet's detail, a leaderboard row and a tournament preview (to report a tournament name or prize
text).

### 15.2 Report

1. Choose a reason: Offensive name; Offensive tournament name or prize text; Harassment;
   Promoting real-money gambling or a bookmaker; Something else.
2. Optional details, up to 300 characters.
3. "Send report". The confirmation says the report went to the admin, that the reported person is
   not told who reported them, and offers "Also block {name}".
4. The report carries what it is about (the user, and the bet or tournament when started from
   one) so the admin can see the content without the reporter retyping it.
5. The reporter is not shown an outcome in the app (OQ-29).

### 15.3 Block

1. Confirmation sheet states the effects (`COPY.md` C18), then "Block".
2. Effects, in both directions between the two users: neither sees the other's feed posts, shared
   bets or profile; share links from one do not open for the other; neither can join a tournament
   the other creates from then on.
3. If both are already members of the same tournament, both stay. Each still appears on the
   leaderboard to the other with name, rank and balance, because the standings must be complete;
   the bet list behind the row is closed to the other (OQ-13).
4. The blocked person is not told.
5. Settings, "Sharing and privacy", "Blocked users" lists them with "Unblock".

## 16. Account deletion (A3)

New. Decided by the owner on 15 Nov: a deleted user's tournament bets stay and are shown as
"Deleted user"; everything else of theirs is removed.

1. Settings, "Account", "Delete account".
2. Before anything can be confirmed, one screen tells the user plainly, in this order
   (`COPY.md` C22):
   - What stays. The user's bets in tournaments stay: picks, stakes, results, the balance and the
     place on each leaderboard. Other members see them under the name "Deleted user" instead of
     the user's name and avatar. The reason is given in one sentence: other members' standings
     and history depend on them.
   - Open bets keep running. Bets not yet settled stay placed and settle as normal. After
     deletion nobody can cancel them, so a user who wants one cancelled must do it first
     (section 9.4).
   - What is deleted for good: display name and avatar, the link to the Google account and its
     email address, the lifetime record and trophies, assistant settings and note, what the
     assistant learned, practice bets, feed posts and share links, and the list of blocked users.
   - That deletion cannot be undone.
3. If the user is the creator of a tournament that is not closed, the screen says the tournament
   carries on and settles automatically but nobody will be able to make corrections (OQ-37).
4. The user types the word DELETE to enable the button, then taps "Delete my account". A fresh
   Google sign-in may be requested first.
5. On success the app signs out, clears its local cache and unsent builder, and shows Welcome with
   a one-line confirmation.
6. Deletion needs no message to the admin and no step outside the app.
7. Signing in again with the same Google account creates a new, empty account that goes through
   section 2.4 again. It is not joined to the old tournament rows.
8. What other members see afterwards: wherever the user's name appeared with a tournament bet
   (leaderboard row, the member's bet list, bet detail, the corrections log, a prize row on a
   closed tournament) it reads "Deleted user" with a neutral avatar. It opens no profile and
   offers no "Report" or "Block". The picks of an open bet are still revealed one by one at their
   kickoffs, as for any member (section 10.2). A bet that someone copied earlier reads "Copied
   from a deleted user".

## 17. Cross-cutting rules

1. Every screen that shows a probability, odds or a balance carries the short footer
   (`COPY.md` C3) or sits under a header that carries it.
2. Time: kickoffs are shown in the phone's time zone; all locks and visibility changes use server
   time. When the phone's clock differs from the server's by more than a minute, lock countdowns
   are based on the server's time.
3. Offline: cached fixtures, bets and leaderboards are shown with their age; nothing can be
   priced, placed, cancelled, shared or corrected offline; the unsent builder is kept.
4. Missing data is shown as missing, never invented (kept v1.3 principle).
8. A team name is never shown without its badge or the placeholder, and a badge is never shown
   without the team name in text (M6, section 19).
5. No screen contains a purchase, cash-out, real-world prize, bookmaker name used as a link,
   bookmaker link or advertisement.
6. No notification is sent by v2 (OQ-18).
9. In the pilot, information the free data sources do not supply is worded as in section 20.3,
   and odds carry their age as in section 20.4.
7. Money is shown in one neutral virtual unit throughout (OQ-16).

## 18. Summary: v1.3 screens in v2

| v1.3 screen (file) | Kept | Changed | Replaced or removed |
| --- | --- | --- | --- |
| App root and tabs (`ui/nav/AppRoot.kt`) | Top bar, tournament switcher, builder bar position | Tabs become Matches, Tournaments, Feed, Bets, You | |
| Onboarding (`ui/onboarding/Onboarding.kt`) | Card layout | Card content | First-run sign-in flow is new and comes first |
| Tournaments (`ui/tournaments/`) | List and cards | Create form (T2 fields), server-backed | Edit and delete removed; home, leaderboard, invite, join, corrections are new |
| Scan (`ui/scan/`) | Date and competition filters, grouped fixture list | | Tab removed; scanning, schedules, AI research options, builder preferences removed; replaced by Matches |
| Picks list and suggestion detail (`ui/suggestions/`) | Explanation helpers in `Explain.kt` | | Both screens removed; replaced by "For you" and match detail |
| Match detail (`ui/match/MatchDetailScreen.kt`) | Header, bars, reasons, "How to read", break-even line | Opens from any fixture; full markets table; injuries, lineups, written analysis from server | "Picks evaluated" list removed |
| Bet slip (`ui/slip/BetSlip.kt`) | Bar, sheet, tournament picker, rule-minimum line | One bet with legs; server price; no free-text odds | Becomes the builder |
| Bets (`ui/tracker/`) | Summary and list | Read-only server data, new statuses | Add, edit, settle, quick Won/Lost, Undo, delete, Lessons removed |
| Stats (`ui/stats/`) | Result figures, balance chart | Moved into You and tournament home | Model accuracy charts removed from the phone (OQ-19) |
| Settings (`ui/settings/`) | About, "Show the intro again" | Rebuilt around account, profile, assistant, sharing, legal | Keys, model id, AI research, quotas, diagnostics, notifications switch removed |
| Team badges and flags (M6) | | | New on every surface that shows a match or team; v1.3 shows team names as text only |
| New in v2 | | | Welcome and sign-in, age and terms, profile, other user's profile, join, tournament home, leaderboard, corrections log, feed, bet detail, share sheet, assistant settings, My patterns, What I learned about you, block, report, delete account |

## 19. Team badges and country flags (M6)

New. v1.3 shows teams as text only: no file under `ui/` loads a team image, and the PRD records
that team images are "not yet in v1.3 data".

Unverified: whether the data feed supplies these images for all 22 competitions, in what format
and size, and on what terms, is not yet confirmed (PRD Decisions, "Team images"; OQ-32). This
section says what the app shows; it assumes no source. The placeholder rules below mean every
screen is complete even if the feed supplies no image at all.

### 19.1 What is shown

1. Every team name on every surface in 19.3 is accompanied by one image: the club's official
   badge for a club, the country's flag for a national team in an international competition
   (Nations League, World Cup qualifiers, Africa Cup of Nations and its qualifiers).
2. Which of the two applies is told to the app by the server for each team. The app does not
   guess from the team's name or the competition.
3. The image is shown as supplied: whole, not cropped, not tinted, not recoloured for the theme,
   scaled to fit inside a fixed square box with its proportions kept and centred. Flags, which are
   wider than tall, fit the box's width and are centred vertically.
4. The same team shows the same image everywhere and for every user.

### 19.2 Placeholder, loading, offline, accessibility

1. Placeholder: a plain shield outline in the theme's muted text colour, with no letters, colours
   or initials, the same shape for clubs and national teams and the same in light and dark
   themes. It is drawn by the app and needs no download.
2. The placeholder is shown when the server has no image for the team, when the image fails to
   load, and while an image is loading.
3. Loading: the box has its final size from the first frame, so nothing moves when the image
   arrives. The placeholder is shown at once and the image replaces it with a short fade. There
   is no spinner and no shimmer on badges.
4. Caching: an image is downloaded once and kept on the phone; later screens and later sessions
   show it from the phone without the network. How long before it is checked again is OQ-32.
5. Offline: a cached image is shown exactly as when online. A team with no cached image shows the
   placeholder. No error text, icon or Retry is ever shown for a badge; a missing badge never
   blocks or delays anything else on the screen. When the connection returns, missing badges
   load the next time the screen is shown.
6. One team in a fixture may show its badge while the other shows the placeholder; they are
   treated independently.
7. Accessible text: the team's name is always present as text next to the image, on every
   surface, at every size. The image itself is marked as decorative for screen readers so the
   name is read once, not twice ("Arsenal", not "Arsenal badge, Arsenal"). No surface shows a
   badge alone, uses a badge as the only way to tell home from away, or shortens a name to make
   room for a badge. If the name must be truncated on a narrow row, the full name is still what
   the screen reader reads.
8. A badge is not a button. Tapping it does what tapping the row or the team name does.
9. Badges are never used in notifications, adverts or share-sheet text; an invite or share link
   sends text only.

### 19.3 Size and placement on each surface

Sizes are given in density-independent pixels (dp), Android's screen-independent unit. Three
sizes are used: small 20 dp, medium 24 dp, large 48 dp. The gap between a badge and its name is
8 dp (6 dp at the small size).

| Surface | Size | Placement |
| --- | --- | --- |
| Fixtures list row, "All matches" and "For you" (section 6) | Medium | Home team on the first line, away team on the second; each badge at the start of its line, immediately before the team name, vertically centred on the text. Odds cells stay at the end of the row. |
| Match detail, scoreboard header (section 7) | Large | Home badge centred above the home name on the left half, away badge above the away name on the right half, expected goals between them as today. |
| Match detail, lower blocks: form, injuries and lineups, model-versus-market bars | Small | Before each team heading or team label. Outcome rows such as "Home win" or "Over 2.5" carry no badge. |
| Builder bar above the tabs (section 8.1) | None | The bar shows a count and odds, no team names, so no badges. |
| Builder sheet, leg list, and the placement confirmation sheet (sections 8.2, 9.1) | Small | On the fixture line of each leg: home badge, home name, "v", away badge, away name. In a same-match group the fixture line and its badges appear once, as the group heading. |
| "Explain this price" panel (section 14.5) | Small | As in the builder's leg list. |
| Bets tab list, and a member's bet list opened from the leaderboard (sections 9.5, 11.2) | Small | On each leg's fixture line, as in the builder. A bet with more than three legs shows three and "+ n more"; the hidden legs show their badges when the bet is opened. |
| Bet detail, own or shared, including from a share link (section 10.5) | Medium | On each leg's fixture line. The final score, when shown, sits between the two names. |
| Feed card (section 10.3) | Small | On each leg's fixture line, as in the Bets list. A placeholder card for a tournament bet with no pick shown yet has no teams and therefore no badges; a partly shown bet has badges on its shown picks only. |
| Copy sheet listing picks that will be copied or left out (section 10.4) | Small | Before each team name. |
| Leaderboard rows, tournament list, tournament home header (sections 11, 13) | None | These show people and tournaments, not teams. Competitions are shown as text; M6 does not ask for competition logos. |
| Tournament rules and join preview (sections 4, 5) | None | Competitions only, as text. |
| Assistant settings, favourite teams: search results and chosen teams (section 14.1) | Small | Before the team name in each search result and inside each chosen-team chip. |
| "For you" reason lines and assistant notes that name a team | None | Running text; the team is named in words. The row the note belongs to already shows the badges. |
| My patterns tables (section 14.4) | None | Rows are markets and odds ranges, not teams. |
| Corrections log entry (section 12.3) | None | One line of text; opening the bet shows badges. |
| v1.3 archive of imported bets (OQ-17) | Small where the imported leg can be matched to a known team | Otherwise the placeholder. |

## 20. Pilot (phases 1 and 2)

Owner decision of 16 Nov: no paid data subscription until a pilot works. Phases 1 and 2 run on
the free sources v1.3 already uses. The PRD lists the consequences: fewer competitions, slower
odds updates, no injuries, lineups or match statistics, no saves or offsides markets, and a
thinner written analysis. Which competitions are covered, how often odds are refreshed and which
markets have bookmaker odds on the free sources is not in the repository: to be confirmed in
phase 1 (OQ-39). Nothing below assumes an answer.

Acceptance criteria that cannot be met in the pilot are tagged "after pilot" in `ACCEPTANCE.md`;
pilot-only criteria are in its "Pilot" section.

### 20.1 In the pilot

| Flow or screen | Section | Phase | Notes for the pilot |
| --- | --- | --- | --- |
| Welcome, Google sign-in, age and terms, first profile, avatar | 2, 3 | 1 | As written. The third introduction card ("Build and share") is left out. |
| Upgrade notice and import of v1.3 history | 2.7 | 1 | As written (OQ-17). |
| Account deletion; block and report | 15, 16 | 1 | Block and report are reached from a profile or a leaderboard row. There is no feed card to reach them from. |
| Fixtures list | 6 | 1 | Covered competitions only (20.3). Odds carry their age (20.4). "All matches" view only. |
| Match detail: probabilities, odds, gap, form, ratings, break-even warning | 7 | 1 | The markets table shows the four first-release markets. Team news and the analysis are worded as in 20.3. |
| Team badges and flags | 19 | 1 | Shown where the server has an image, the placeholder otherwise. Whether the free sources supply images: to be confirmed in phase 1 (OQ-32). |
| Create a tournament, invite, join | 4, 5 | 2 | The allowed-markets field lists only the markets the server offers. |
| Place a single bet, cancel it, the Bets tab, automatic settlement | 9 | 2 | One pick per bet. The pick is added from match detail or a fixture row and placed from the same sheet as in section 9.1. |
| Leaderboard, a member's bets, prizes, creator corrections | 11, 12 | 2 | Reveal as in 10.2: with one pick per bet, a bet goes from counted to fully shown at its kickoff. Stakes as in 11.2. |

### 20.2 Waiting until after the pilot

| Flow or screen | Section | What the pilot shows instead |
| --- | --- | --- |
| Bet builder with more than one pick: single-match and multi-match bets, joint pricing, contradictory legs, model-priced bets | 8 | Single bets only: the sheet holds one pick, and several singles are placed one after another (OQ-27). A single is offered only on an outcome that has bookmaker odds (OQ-38). |
| Sharing, the Feed tab, share links, copying, and the two sharing switches | 10.1, 10.3 to 10.6 | No Feed tab and no Share or Copy button. Settings, "Sharing and privacy" holds only Blocked users. |
| Practice bets | 9, 10 | A bet needs a tournament. Before the user is in one, a tapped price explains that (OQ-38). |
| Extra markets: goalkeeper saves, offsides | 4.2, 7 | Not listed anywhere: not in match detail, not in the tournament form. |
| The assistant: settings, "For you", My patterns, "Explain this price", "What I learned about you", the assistant note | 14 | None of these screens or entries. Settings has no "Assistant" section. |
| Injuries, lineups and match statistics; the full written analysis | 7 | The wording in 20.3. |

A feature that waits is absent, not switched off: the pilot shows no disabled button, greyed tab
or "coming soon" label for it. The app as a whole says once, in Settings, "About", that this is a
pilot with fewer competitions and less match information (`COPY.md` C25).

### 20.3 How missing information is worded

Rules:

1. Say what is missing in one plain sentence, once, in the place where the information would be.
2. Use the normal text colour. No error colour, warning icon or "Retry": nothing has failed and
   retrying would not help.
3. Give no date and make no promise. "Not available yet" is enough.
4. Never fill the gap with a guess. Section 17, rule 4 still holds.
5. Missing information never blocks a screen: the rest of match detail works as usual.

| Where | What the pilot shows | Wording (`COPY.md` C25) |
| --- | --- | --- |
| Match detail, the block for injuries and lineups | The heading "Team news" and one line. No player names, no empty lists. | "Team news is not available yet." |
| Match detail, written analysis, when the server has one | The analysis, with the time it was written and one line under it saying what it is based on. | "Based on form, ratings and odds. Team news is not included yet." |
| Match detail, written analysis, when the server has none | One line. | "No written analysis yet." |
| Match detail, match statistics | No block and no line. v2 adds statistics only with the paid feed, so there is nothing to explain. | none |
| Match detail, an outcome with no bookmaker odds | The model probability, with the odds, implied probability and gap left empty, and no "Add" button (OQ-38). | "No bookmaker odds yet." |
| Fixtures list, a fixture with no bookmaker odds | As section 6.2: the row opens match detail; it has no price to tap. | "No bookmaker odds" |
| Competition filter and the tournament form's competitions field | Only the competitions the server covers. The others are not listed and not greyed out. One line under the list. | "{n} competitions are covered for now." |
| A team with no image | The neutral placeholder (section 19.2), with no message. | none |

After the pilot the block for injuries and lineups returns to section 7.1: its line then means
"none for this match yet", which is a different statement from "not available".

### 20.4 Odds and their age

1. Every bookmaker price is shown with the time the server fetched it (M1). This is the rule in
   section 6.2; the pilot only makes it matter more, because odds are refreshed less often. How
   often: to be confirmed in phase 1 (OQ-39).
2. Fixture row: "odds {n} min ago" under an hour, otherwise the day and clock time in the phone's
   time zone, "odds from Sat 14:05". Tapping shows the full date and time.
3. The server tells the app when a price is older than its own refresh interval for that
   competition. The app does not judge this itself. Such a price gets the longer label "Odds from
   Sat 14:05. They may have changed." in normal text colour.
4. Match detail repeats the fetch time in its header and labels its market table the same way.
5. The confirmation sheet for a single bet shows "Odds fetched {time}" beside the price. The
   server records the odds it holds at that moment (T4). If they differ from what the sheet
   showed, the "price changed" step of section 9.1 applies; the bet is never placed silently at
   another price.
6. The app never calls odds "live" or "current" and never hides their age.
7. Model probabilities carry the time the forecast was made (section 7.1), separately from the
   odds time, so a user can see which of the two is older.

