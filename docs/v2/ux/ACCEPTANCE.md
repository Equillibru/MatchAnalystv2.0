# Bet Analyst v2 — acceptance criteria

Owner: Product and UX agent. Phase 0 document, revised in phase 1.

**Changed on 16 Nov** (owner decisions of 15 and 16 Nov):

- A1: Google sign-in only. A1.2 and A1.3 (email link) are removed and their ids retired.
- A3: the deletion screen must say what stays as "Deleted user"; new A3.8 to A3.12.
- T4: cancelling before the lock is decided; new T4.8 to T4.14 (confirmation, a moment too late,
  the record of a cancelled bet).
- T6: the leaderboard does not show a stake before the bet's first kickoff; new T6.10 to T6.14.
- S2: tournament bets are shown pick by pick, each at its own kickoff; S2.1 to S2.5 and S2.7
  rewritten, new S2.11 to S2.15.
- S3: tournament bets cannot be copied; S3.4 and S3.8 to S3.11 rewritten, new S3.12.
- 16 Nov (late): new section FL (shared forecast and My model, FL1 to FL12), M5.1 to M5.4 now say
  "shared forecast", and A1.11 to A1.16 (Google sign-in with the consent screen in Testing mode,
  owner steps for adding friends).
- New "Pilot" section (PL1 to PL13) for phases 1 and 2 on free data.
- New tag **[after pilot]** on criteria that cannot be met in the pilot. Nothing was deleted for
  the pilot.

One section per requirement id in `docs/v2/PRD.md`. Each criterion is written as given / when /
then, and a tester can mark it pass or fail. Criterion ids (A1.1, A1.2 ...) are stable so that QA
can refer to them. Screens are described in `FLOWS.md`; wording in `COPY.md` (referenced as C1,
C2 ...).

Conventions used below:

- "User A", "User B", "User C" are three separate signed-in test accounts on separate phones.
- "Server time" is the time reported by the backend, not the phone's clock.
- "Kickoff of a bet", "first kickoff" and "lock" all mean the kickoff of its earliest leg. A leg
  is "revealed" to other members at that leg's own kickoff.
- A criterion marked **[after pilot]** cannot be met in the pilot (phases 1 and 2, on free data;
  `FLOWS.md` section 20) and is not tested until after it. It still holds for the full app.
  **[after pilot: part]** marks a criterion of which only the named part waits. Criteria that
  apply only during the pilot are in the "Pilot" section at the end.
- Questions settled on 15 Nov (former OQ-5, OQ-6, OQ-14) carry no "depends" tag any more.
- Three questions were settled by the owner on 13 Nov and are in the PRD's Decisions table: the
  sharing switch, practice bets, and virtual prizes. Criteria that rest on them carry no
  "depends" tag; they are decided behaviour.
- A criterion marked **[depends OQ-n]** tests the recommended default for an open question in
  `OPEN_QUESTIONS.md`. If the owner decides otherwise the criterion must be rewritten, not skipped.
- Criteria that need the server or database to be inspected say "server check"; everything else
  is observable in the app.
- Numbers such as 500 (odds cap) and 5% (margin) are the PRD defaults.

## Accounts and profiles

### A1 — Sign in with Google; 18+ confirmation and terms at sign-up

- **A1.1** Given the app is freshly installed, when it is opened, then the Welcome screen shows
  the simulation statement C1 in full and one sign-in button, "Continue with Google", and no
  other screen (Matches, Tournaments, Feed, Bets, You, Settings) can be reached.
- A1.2 and A1.3 tested the email link. They were removed on 15 Nov; the ids are not reused.
- **A1.4** Given Welcome, when the user taps "Continue with Google" and picks a Google account,
  then the app is signed in to an account tied to that Google account; when the user cancels the
  account chooser, then Welcome is shown again with no error.
- **A1.5** Given a brand-new account that has just signed in, when the confirmation screen is
  shown, then it has two separate unticked checkboxes (age 18 or over, C2; terms and privacy) and
  "Continue" is disabled until both are ticked.
- **A1.6** Given the confirmation screen with only one checkbox ticked, when the user force-closes
  and reopens the app, then the confirmation screen is shown again and no other screen is
  reachable.
- **A1.7** Given both checkboxes ticked and "Continue" tapped, then (server check) the account
  record holds the time of the age confirmation, the time of the terms acceptance and the version
  of the terms accepted.
- **A1.8** Given an account that completed confirmation, when the user signs out and signs in
  again with the same Google account, then the confirmation screen is not shown again.
- **A1.9** Given the confirmation screen, then it contains no date-of-birth field and asks for no
  identity document. **[depends OQ-7]**
- **A1.10** Given no account, then there is no screen on which an email address, a password or
  a sign-in code can be typed.

**Google sign-in while the consent screen is in Testing mode.** The app's Google consent screen
stays in "Testing" until the owner publishes it. In Testing only Google accounts the owner has
listed as test users can sign in. Everyone else is stopped by Google, not by the app.

Owner steps, in plain words (do these for each friend before they first open the app):

1. Ask the friend for the exact Gmail or Google account address they use on their phone.
2. On a computer, open the Google Cloud Console and choose the Bet Analyst project.
3. Open "Google Auth Platform" (older layout: "APIs and Services", then "OAuth consent screen").
4. Open "Audience". Check that Publishing status says "Testing".
5. Under "Test users" press "Add users", type the address, press "Save". Up to 100 can be added.
6. Tell the friend to wait a couple of minutes, then open the app and tap "Continue with Google".
7. To remove someone, delete their address from the same list.

- **A1.11** Given a friend's address is on the test-users list, when they tap "Continue with
  Google" and pick that account, then sign-in completes and the age and terms screen (new account)
  or the app (returning account) follows. Pass with at least two accounts on two phones.
- **A1.12** Given an account that is not on the list, when it tries to sign in, then Google shows
  its own "access blocked" message, the app returns to Welcome and shows the line C22b ("This app
  is by invitation..."), no account is created (server check), and nothing crashes.
- **A1.13** Given the owner adds an address after a failed attempt, when the friend tries again
  within about 5 minutes, then sign-in succeeds with no reinstall.
- **A1.14** Given the owner removes an address, when that friend next signs in, then Google
  refuses as in A1.12; their existing bets and balances are unchanged on the server.
- **A1.15** Given a test user, when the app is left unused for several days (Testing mode can
  expire Google's session sooner than a published app), then the user is asked to sign in again
  and, after doing so, finds the same account, bets and balances. **[to confirm in phase 1]**
- **A1.16** Given the Welcome screen in Testing mode, then it does not say "Google verification",
  "OAuth" or any other technical term.

### A2 — Profile: display name, preset avatar, lifetime record

- **A2.1** Given a new account after confirmation, when the profile step is shown, then the user
  must set a display name of 3 to 20 characters and choose one avatar from a preset grid before
  reaching the tabs. **[depends OQ-24]**
- **A2.2** Given the avatar picker anywhere in the app, then it offers only preset images and has
  no camera, gallery, file or URL option.
- **A2.3** Given User A changes display name and avatar and saves, when User B (same tournament)
  refreshes the leaderboard, then User A's row shows the new name and avatar.
- **A2.4** Given a user with no settled bets, when the You tab is opened, then the lifetime record
  shows four labelled figures (bets, hit rate, return, tournaments won) with bets 0, tournaments
  won 0, and a dash for hit rate and return.
- **A2.5** Given a test account whose settled tournament bets are: 6 won, 3 lost, 1 void, total
  staked on non-void bets 900, total returned on non-void bets 1,080, when the You tab is opened,
  then it shows bets 10, hit rate 67% (6 of 9), return +20%.
- **A2.8** Given the account of A2.5 then settles 5 practice bets (3 won, 2 lost), when the You tab
  is opened, then the four lifetime figures are unchanged, and the card states that it counts
  tournament bets only.
  **[after pilot]**
- **A2.6** Given User A finished rank 1 in one closed tournament and rank 2 in another, then User
  A's profile shows tournaments won 1.
- **A2.7** Given User B opens User A's profile, then it shows A's name, avatar and the four
  lifetime figures, and does not show A's email address, assistant settings, note or patterns.

### A3 — Delete account and data from inside the app

- **A3.1** Given a signed-in user, when they open Settings, Account, then "Delete account" is
  present, and the whole deletion can be completed without leaving the app (apart from a fresh
  sign-in if asked) and without contacting anyone.
- **A3.2** Given the deletion screen, then before the confirm field it states, in words a
  tester can point to (C22): that the user's bets in tournaments stay and are shown to other
  members as "Deleted user"; that bets not yet settled keep running and cannot be cancelled
  afterwards; what is deleted; and that deletion cannot be undone. "Delete my account" is
  disabled until the user types DELETE.
- **A3.3** Given the user confirms deletion, then the app returns to Welcome signed out, and
  signing in again with the same Google account leads to the age and terms confirmation (a new,
  empty account) with no earlier name, avatar, settings, bets or tournaments.
- **A3.4** Given User A has deleted their account, then (server check) no row holding A's email,
  display name, avatar choice, assistant settings, free-text note or learned profile remains.
- **A3.5** Given User A was a member of a tournament with User B and has deleted their account,
  when B opens the leaderboard, then A's former row shows "Deleted user" with a neutral avatar,
  the balance is unchanged, and every other member's balance is unchanged.
- **A3.6** Given User A had posted bets to the feed, shared links and saved practice bets, when
  A's account is deleted, then those posts are gone from B's feed, the links show "This bet is
  not available", and (server check) no practice bet of A's remains.
  **[after pilot]**
- **A3.7** Given the deleted account had an unsent builder and cached data on the phone, when the
  app returns to Welcome, then a different user signing in on the same phone sees none of it.
- **A3.8** Given User A had settled and open tournament bets and has deleted their account, when
  B opens the "Deleted user" row, then B sees those bets with the same picks, stakes and results
  as before, as far as S2 allows; and when an open one later settles, it settles automatically
  and that row's balance changes accordingly.
- **A3.9** Given User A had a tournament bet whose match had not kicked off when A deleted their
  account, then B sees only the count until kickoff, and from kickoff sees the bet under
  "Deleted user".
- **A3.10** Given a "Deleted user" row, bet or corrections-log entry, then tapping the name opens
  no profile and offers no "Block" or "Report"; and (server check) the kept tournament rows hold
  no link to A's Google account, email address, display name or avatar.
- **A3.11** Given User A has deleted their account, then (server check) no trophy, lifetime
  record or blocked-user list of A's remains.
- **A3.12** Given User A created a tournament that is still running and has deleted their
  account, then the tournament stays, other members can still place bets, bets settle
  automatically, and no member is offered "Void this bet". **[depends OQ-37]**

### A4 — Block and report; reports reach the admin

- **A4.1** Given User B's profile, a feed card of B's, or B's leaderboard row, when User A opens
  the overflow menu, then "Block" and "Report" are both offered.
  **[after pilot: part]** (the feed card)
- **A4.2** Given User A sends a report on User B with reason "Offensive name" and details text,
  then A sees a confirmation, and (server check) one report exists that the admin can read,
  holding reporter, reported user, reason, details, time and the bet or tournament it was started
  from.
- **A4.3** Given User A has reported User B, then B sees no sign in the app that a report was made
  or by whom.
- **A4.4** Given User A blocks User B, when either opens the Feed, then no post by the other is
  shown, including posts made before the block.
  **[after pilot]**
- **A4.5** Given User A blocks User B, when B opens a share link to one of A's bets, then B sees
  "This bet is not available" and no legs, odds or stake.
  **[after pilot]**
- **A4.6** Given User A has blocked User B and both are members of the same tournament, then each
  still sees the other's leaderboard row with rank and balance, and tapping it does not open the
  other's bets. **[depends OQ-13]**
- **A4.7** Given User A has blocked User B, when B tries to join a tournament A created after the
  block using a valid code, then B is not added and sees the "code not found" message.
  **[depends OQ-13]**
- **A4.8** Given User A opens Settings, Sharing and privacy, Blocked users, then B is listed; when
  A taps "Unblock", then B's new feed posts are visible to A again.
  **[after pilot: part]** (feed posts; the Blocked users list itself is in the pilot)
- **A4.9** Given User A blocks User B, then B receives no message or indication of the block.

## Matches and predictions

### M1 — Upcoming fixtures with bookmaker odds and fetch time

- **M1.1** Given the server holds upcoming fixtures for a covered competition in the selected
  dates, when the Matches tab is opened with that competition selected, then each such fixture
  appears once with home team, away team and kickoff in the phone's time zone, grouped by day and
  then competition.
- **M1.2** Given a fixture for which the server holds bookmaker match-result odds, then its row
  shows the home, draw and away odds and a fetch time; tapping the fetch time shows the exact date
  and time, which equals the server's stored fetch time for those odds.
- **M1.3** Given a fixture for which the server holds no bookmaker odds, then its row shows "No
  bookmaker odds", shows no invented price, and still opens match detail.
- **M1.4** Given the competition filter, then it offers exactly the 22 competitions listed in the
  PRD and no others.
  **[after pilot]**
- **M1.5** Given the selected dates contain no fixtures, then the empty state is shown with the
  next date that has fixtures when the server knows one.
- **M1.6** Given the phone is offline and the list was loaded earlier, when the Matches tab is
  opened, then the saved list is shown under a banner giving its time, and no odds cell can add a
  leg.
- **M1.7** Given any v2 build from phase 1 on, then there is no Scan tab, no "Scan" button, no
  scheduled scans and no field for a provider key anywhere in the app.
- **M1.8** Given a fixture whose kickoff has passed by server time, then its row is marked
  "Started" and none of its outcomes can be added to the builder.

### M2 — Model probability, implied probability and gap, per market

- **M2.1** Given a fixture with bookmaker odds for match result, when match detail is opened,
  then for each of home, draw and away it shows the model probability, the bookmaker odds, the
  implied probability and the gap.
- **M2.2** Given the values in M2.1, then for every row the gap shown equals model probability
  minus implied probability in whole percentage points, within 1 point of rounding, and the three
  implied probabilities for match result sum to 100% within rounding (margin removed).
- **M2.3** Given a fixture, then match detail shows one block for each first-release market the
  server offers for it: match result, double chance, over/under goals, both teams to score; each
  outcome row has the fields of M2.1.
- **M2.4** Given an outcome for which the server has a model probability but no bookmaker price,
  then the row shows the model probability and a price labelled "Model-priced", and leaves implied
  probability and gap blank (not zero).
  **[after pilot]**
- **M2.5** Given the same fixture, then each probability on the fixtures list, on match detail and
  on that leg in the builder is the same figure.

### M3 — Reasoning: form, ratings, injuries and lineups where available, written analysis

- **M3.1** Given a fixture for which the server holds form and ratings, when match detail is
  opened, then a reasons section shows recent form for both teams and the ratings used.
- **M3.2** Given the server holds injury or lineup data for the fixture, then match detail lists
  it under "Injuries and lineups" with the time it was fetched; given it holds none, then that
  section shows "No injury or lineup data for this match yet." and no player names.
  **[after pilot: part]** (listing injury and lineup data; in the pilot PL2 applies)
- **M3.3** Given the server holds a written analysis for the fixture, then match detail shows it
  with the time it was written; given it holds none, then "No written analysis yet." is shown and
  the rest of the screen still works.
- **M3.4** Given Users A and B open the same fixture, then the reasons, injuries, lineups and
  written analysis are word-for-word identical on both phones.
- **M3.5** Given a written analysis is shown, then it contains no bookmaker link and no sentence
  telling the reader to place a bet.

### M4 — Below-break-even warning kept

- **M4.1** Given an outcome with bookmaker odds 1.36 and model probability 69%, when it is shown
  on match detail, then the line "Below break-even (needs 73.5%)" is shown with it in the loss
  colour.
- **M4.2** Given an outcome with bookmaker odds 2.00 and model probability 55%, then no
  below-break-even line is shown with it.
- **M4.3** Given the outcome of M4.1 is added to the builder as the only leg, then the builder
  totals show the same below-break-even line.
- **M4.4** Given the outcome of M4.1 is highlighted in "For you", then the warning is shown there
  too; no assistant setting removes it.
  **[after pilot]**
- **M4.5** Given a below-break-even outcome, then it can still be added to the builder and placed;
  the warning does not block the bet.
- **M4.6** Given the "How to read this" sheet, then its Break-even entry carries the v1.3
  explanation (C4).

### M5 — Every probability is the same for every user

- **M5.0** Every figure named in M5.1 to M5.4 is the shared forecast. The labelled "My model" row (FL) is the one figure allowed to differ between phones.
- **M5.1** Given Users A and B with different assistant settings (A: Cautious, favourite league
  set; B: Bold, none), when both open the same fixture's match detail at the same time, then every
  model probability, implied probability, gap and odds figure is identical on both phones.
  **[after pilot]**
- **M5.2** Given the same two users add the same legs to their builders with the same tournament
  selected, then leg probabilities, combined probability and payout odds are identical.
- **M5.3** Given User A changes any assistant setting or resets the assistant, when A reopens the
  same fixture, then no probability or odds figure has changed.
  **[after pilot]**
- **M5.4** Given "For you" and "All matches" for the same dates and competitions, then both list
  the same fixtures with the same numbers; only the order and the assistant's note lines differ.
  **[after pilot]**

### M6 — Club badge or country flag wherever a match or team is shown; cached; neutral placeholder

Whether the data feed supplies these images is not yet confirmed (OQ-32). M6.1 to M6.4 need a
test environment in which the server holds an image for at least one club and one national team;
M6.5 onward can be tested whatever the feed supplies.

- **M6.1** Given a club fixture whose two teams both have an image on the server, when it is shown
  in the fixtures list, then each team name has its club badge immediately before it, at the same
  size on both lines, and both names are also shown as text.
- **M6.2** Given a Nations League, World Cup qualifier or Africa Cup of Nations fixture whose two
  teams both have an image on the server, when it is shown in the fixtures list, then each team
  name has its country flag before it, whole and not cropped.
- **M6.3** Given the fixture of M6.1, when the tester visits in turn: match detail header; match
  detail form and injuries blocks; a builder leg for it; the placement confirmation sheet; the
  placed bet on the Bets tab; its bet detail; the same bet on another member's feed card; the
  same bet opened from a share link; the same bet in a member's bet list opened from the
  leaderboard; and the "Explain this price" panel, then on every one both teams show the same
  badges as in the fixtures list, next to their names.
  **[after pilot: part]** (the feed card, the share link and "Explain this price")
- **M6.4** Given Settings, Assistant, favourite teams, when the user searches for a team that has
  an image, then the search result shows the badge before the name, and after it is added the
  chosen-team chip shows it too.
  **[after pilot]**
- **M6.5** Given a team for which the server holds no image, then every surface of M6.3 and M6.4
  shows the neutral placeholder (a plain shield outline with no letters or colours) in the
  badge's position at the badge's size, and the team name in text.
- **M6.6** Given a fixture where one team has an image and the other has none, then the first
  shows its badge and the second the placeholder, on every surface.
- **M6.7** Given a slow connection and a fixtures list opened for the first time, then each badge
  position shows the placeholder first and the image afterwards, no spinner appears on a badge,
  and no text or row moves or changes size when an image arrives.
- **M6.8** Given the fixtures list and one match detail were opened online, when the phone is put
  in aeroplane mode and the app is force-closed and reopened, then the same badges are shown on
  those screens from the phone's cache.
- **M6.9** Given the phone is offline and a team whose image was never loaded is shown, then the
  placeholder is shown, no error message, error icon or Retry appears for the image, and the rest
  of the screen behaves as it does for a team with an image.
- **M6.10** Given a screen showing 20 fixtures has been opened once, when it is opened again
  online, then (network check) no badge image is downloaded again within the cache period.
- **M6.11** Given a screen reader is on and focus moves to a fixture row, then each team's name is
  read exactly once, and the row is fully understandable with images switched off.
- **M6.12** Given every surface of M6.3 and M6.4 at the largest system font size and on the
  narrowest supported screen, then no badge appears without its team name in text beside or below
  it, and home and away can be told apart without the images.
- **M6.13** Given Users A and B view the same fixture, then both see the same image for each team.
- **M6.14** Given a badge is shown in light theme and in dark theme, then it is the same image in
  both, not tinted, recoloured or cropped, with its proportions kept.
- **M6.15** Given the leaderboard, the tournament list, the tournament rules, My patterns and a
  placeholder card for a bet with no pick shown yet, then none shows a team badge, and none shows a
  competition logo.
- **M6.16** Given an image address that returns an error or a broken file, then the placeholder is
  shown and the app does not crash or show a broken-image mark.

## Bet builder

### B1 — Single-match or multi-match builder, up to 20 legs

- **B1.1** Given an empty builder, when the user adds two non-contradictory legs from the same
  fixture, then the builder header reads "Single-match builder" and shows 2 legs.
  **[after pilot]**
- **B1.2** Given an empty builder, when the user adds one leg from each of three fixtures, then
  the header reads "Multi-match builder" and shows 3 legs.
  **[after pilot]**
- **B1.3** Given a builder with 20 legs, when the user tries to add a 21st, then it is not added,
  the leg-limit message (C7) is shown, and the 20 legs are unchanged.
  **[after pilot]**
- **B1.4** Given a builder with legs, when the app is force-closed and reopened, then the same
  legs are still in the builder.
- **B1.5** Given a builder with one leg, then it can be placed as a single bet.
- **B1.6** Given a multi-match builder, then it accepts two legs from one of its fixtures together
  with legs from other fixtures, and counts every leg toward the 20.
  **[after pilot]**

### B2 — Each leg's probability, combined probability, payout odds

- **B2.1** Given a builder with three priced legs, then each leg row shows its own model
  probability, and the totals block shows one combined probability and one payout odds figure.
  **[after pilot]**
- **B2.2** Given the builder of B2.1 and a stake of 10, then "Returns if it wins" equals 10 times
  the payout odds shown, to the cent.
- **B2.3** Given the user removes a leg, then within the pricing wait the combined probability
  and payout odds change to the server's new figures, and while waiting the place button is
  disabled.
  **[after pilot]**
- **B2.4** Given the phone is offline, then the totals block shows "Price unavailable" with Retry,
  shows no combined probability or payout odds computed on the phone, and the place button is
  disabled.

### B3 — Same-match legs priced from one joint model, not by multiplying

- **B3.1** Given a fixture where the model gives home win 50% and over 2.5 goals 50%, when both
  legs are in a single-match builder, then the combined probability shown equals the server's
  joint figure for that pair from the golden test case, and is not shown as 25% unless the joint
  figure is 25%.
  **[after pilot]**
- **B3.2** Given the legs "Over 2.5 goals" and "Both teams to score: yes" in one fixture, then the
  combined probability shown is greater than the product of the two leg probabilities shown.
  **[after pilot]**
- **B3.3** Given any single-match builder used in the builder golden cases, then the combined
  probability displayed equals the reference value rounded to the displayed precision. (The 1e-6
  comparison itself is a server test owned by QA.)
  **[after pilot]**
- **B3.4** Given a single-match builder with two or more legs, then the legs are shown as one
  group with one group price, and no per-leg bookmaker odds are multiplied on screen.
  **[after pilot]**

### B4 — Contradictory legs rejected with a plain message

- **B4.1** Given a builder holding "Under 1.5 goals" for a fixture, when the user adds "Both
  teams to score: yes" for the same fixture, then the new leg is not added and a message naming
  both legs in words (C5) is shown.
  **[after pilot]**
- **B4.2** Given a builder holding "Home win" for a fixture, when the user adds "Draw or away" for
  the same fixture, then the result is as in B4.1.
  **[after pilot]**
- **B4.3** Given the contradiction message, when the user taps "Replace", then the old leg is
  removed and the new one added; when the user taps "Keep current", then the builder is unchanged.
  **[after pilot]**
- **B4.4** Given the contradiction message, then it contains no error code, no market enum name
  and no English that needs betting jargon beyond the names of the two legs.
  **[after pilot]**
- **B4.5** Given legs from two different fixtures, then no combination of them is rejected as
  contradictory.
  **[after pilot]**
- **B4.6** Given a request sent to the server's place-bet function with contradictory legs
  (bypassing the app), then the server refuses it and no bet or ledger entry is created. (Server
  check.)
  **[after pilot]**

### B5 — Payout odds: bookmaker odds for multi-match legs that have them; model price less margin otherwise

- **B5.1** Given a multi-match builder of three legs from three fixtures, each with bookmaker odds
  1.50, 2.00 and 1.80, then payout odds are 5.40 and each leg is tagged "Bookmaker".
  **[after pilot]**
- **B5.2** Given a single leg with model probability 50% and no bookmaker price, then it is tagged
  "Model-priced" and its odds are 1.90 (fair odds 2.00 less the 5% margin). How the margin is
  applied and rounded is the server's rule and must match the reference. **[depends OQ-26]**
  **[after pilot]**
- **B5.3** Given a multi-match builder with one bookmaker-priced leg at 2.00 and one leg from
  another fixture with no bookmaker price whose model-priced odds are 1.90, then payout odds are
  3.80 and the two legs carry different tags.
  **[after pilot]**
- **B5.4** Given a single-match builder with two legs that each have bookmaker odds, then the
  group is tagged "Model-priced", the payout odds equal the fair odds of the joint probability
  less 5%, and the explanation C6 is available on the tag.
  **[after pilot]**
- **B5.5** Given any builder containing at least one model-priced leg or group, then the label
  "Model-priced" is visible in the builder without opening another screen, and again on the
  confirmation sheet and on bet detail after placing.
  **[after pilot]**
- **B5.6** Given a tournament bet placed with a model-priced leg, then bet detail shows the odds
  recorded at placement and the tag, unchanged, after later model updates.
  **[after pilot]**

### B6 — Combined odds capped per tournament (default 500 to 1)

- **B6.1** Given a tournament with odds cap 500 and a builder whose uncapped payout odds are
  812.40, then the builder shows payout odds 500.00, shows 812.40 struck through, shows the cap
  message C8, and "Returns if it wins" for stake 2 is 1,000.00. **[depends OQ-4]**
  **[after pilot]**
- **B6.2** Given the bet of B6.1 is placed and wins, then the amount credited is stake times 500,
  and bet detail shows the odds recorded as 500.00 with "capped".
- **B6.3** Given a tournament created with odds cap 50, and a builder with uncapped payout odds
  60, then the builder shows 50.00 and the cap message naming 50.
- **B6.4** Given a builder with uncapped odds 300 and tournament X (cap 500) selected, when the
  user switches the picker to tournament Y (cap 100), then payout odds change to 100.00 and the
  cap message appears.
  **[after pilot]**
- **B6.5** Given a new tournament form left at its defaults, then the odds cap field reads 500.
- **B6.6** Given a place-bet request sent to the server with odds above the tournament's cap
  (bypassing the app), then the server records the bet at no more than the cap or refuses it.
  (Server check.)

## Tournaments

### T1 — Any user creates and invites by code or link; invite-only

- **T1.1** Given any signed-in user who has completed sign-up, when they open Tournaments, "New",
  "Create a tournament", fill valid values and confirm, then the tournament exists, they are its
  creator and first member, and it is their active tournament.
- **T1.2** Given the new tournament's home, then an invite code is shown with "Copy code" and
  "Share link"; "Share link" opens the Android share sheet with a link.
- **T1.3** Given User B enters User A's code under "Join with a code", then B sees a preview with
  the tournament's name, creator, dates, member count and all rules, and after "Join" B is a
  member with the starting balance.
- **T1.4** Given User B, signed in, taps User A's invite link, then the same preview opens in the
  app; given B is signed out, then after sign-in the preview opens without B re-tapping the link.
- **T1.5** Given a code that does not exist, then "Find" shows the "code not found" message and no
  tournament data.
- **T1.6** Given User C is not a member, then C has no screen listing the tournament, cannot find
  it by name, and (server check) a direct request by C for its leaderboard, members or bets is
  refused.
- **T1.7** Given the creator taps "New code", then the previous code and link no longer work for
  joining, and current members are unaffected.
- **T1.8** Given a user who is already a member enters the code, then they are taken to the
  tournament home and no second membership or second starting balance is created.

### T2 — Creator sets rules at creation only

- **T2.1** Given the create form, then it has a control for each of: name, start and end dates,
  competitions, starting balance, allowed markets, staking rule, odds cap, virtual prizes per
  final rank.
- **T2.2** Given the staking rule control, then it offers exactly "No rule" and "Minimum share of
  balance until a threshold", and the second requires a share (percent) and a threshold (balance).
- **T2.3** Given the form with name blank, or no competition, or no allowed market, or end date
  not after start date, or starting balance 0 or less, then "Review" shows an error at that field
  and nothing is created.
- **T2.4** Given a created tournament, when any member including the creator opens its home, then
  all eight settings are shown under Rules, and there is no control anywhere to change any of
  them.
- **T2.5** Given a request sent to the server to change a rule of an existing tournament
  (bypassing the app), then it is refused. (Server check.)
- **T2.6** Given a tournament that allows only "match result" and "double chance", when a member
  selects it in the builder with an over/under leg present, then the leg is marked not allowed and
  the bet cannot be placed until it is removed.
- **T2.7** Given a tournament that includes only the Premier League, when a member selects it with
  a LaLiga leg in the builder, then the result is as in T2.6.
- **T2.8** Given a tournament with staking rule "at least 50% of balance until balance is above
  100" and a member with balance 80, when the member enters stake 30, then the bet cannot be
  placed and the message names the minimum 40.00; with stake 40 it can be placed.
- **T2.9** Given the same rule and a member with balance 120, when the member enters stake 1,
  then the bet can be placed.
- **T2.10** Given the join preview, then a prospective member sees every rule of T2.1 before
  joining.
- **T2.11** Given the create form, then it has no field for goal balance, minimum single odds,
  maximum single odds, "one bet at a time" or "prefer double chance". **[depends OQ-10]**

### T3 — Balances, bets and settlement live on the server

- **T3.1** Given a member places a bet on phone 1, when the same account opens the app on phone
  2, then the bet and the reduced balance are shown.
- **T3.2** Given any screen of v2, then there is no control that sets, adds to or edits a balance,
  no manual "Won/Lost" control, and no "Add bet" form with typed odds.
- **T3.3** Given a member clears the app's storage and signs in again, then balances, bets and
  leaderboard are as before.
- **T3.4** Given a request sent directly to the database to update a balance or a bet's status
  with a normal user's credentials, then it is refused. (Server check.)
- **T3.5** Given a member's balance at any time, then (server check) it equals the starting
  balance plus the sum of that member's ledger entries in that tournament.
- **T3.6** Given a member with balance 50 enters stake 60, then the bet cannot be placed; given
  the same request is sent to the server directly, then the server refuses it.

### T4 — Odds recorded at placement; lock at kickoff by server time; cancel until the lock

- **T4.1** Given a bet placed at payout odds 3.20, when the bookmaker odds for its legs later
  change, then bet detail still shows 3.20, and a win pays stake times 3.20.
- **T4.2** Given a fixture whose kickoff has passed by server time, when a member tries to place
  a bet containing it, then the bet is refused with the "match has started" message, even if the
  phone's clock is set an hour back.
- **T4.3** Given the phone's clock is set an hour ahead and a fixture has not kicked off by server
  time, then a bet on it can be placed.
- **T4.4** Given a placed bet before its kickoff, then bet detail offers "Cancel bet" to its
  owner with the time until which it can be cancelled; cancelling restores the balance to its
  value before the bet and marks the bet Cancelled.
- **T4.5** Given a placed bet after its kickoff by server time, then no "Cancel bet" control is
  shown, and a cancel request sent directly to the server is refused.
- **T4.6** Given the odds changed between pricing in the builder and the server receiving the bet,
  then the bet is not placed silently at different odds: the user is shown old and new odds and
  must confirm. **[depends OQ-22]**
- **T4.7** Given the user double-taps "Confirm" or the network drops during placement and the
  user retries, then at most one bet and one stake deduction exist.
- **T4.8** Given the owner taps "Cancel bet", then a dialog names the stake and the tournament it
  returns to and offers "Cancel bet" and "Keep bet" (C24); "Keep bet" leaves the bet and the
  balance unchanged.
- **T4.9** Given bet detail was opened before the lock and server time has since passed the first
  kickoff (for example with the phone's clock set back), when the owner confirms the cancel, then
  the server refuses it, the balance is unchanged, the "this bet has locked" message (C24) is
  shown, and bet detail then shows Locked with no "Cancel bet" control.
- **T4.10** Given a cancelled bet, then it stays in its owner's Bets list as Cancelled, is not
  counted in the hit rate or the number of bets, and (server check) the record holds both the
  stake and its return.
- **T4.11** Given a bet on three matches whose first match has kicked off and whose others have
  not, then no "Cancel bet" control is shown and a cancel request sent directly is refused.
  **[after pilot]**
- **T4.12** Given the network drops while a cancel is being sent and the user retries, then the
  app shows "Checking" first, the final status matches the server's, and the stake is returned at
  most once.
- **T4.13** Given User A's open bet, then neither another member nor the creator is ever shown
  "Cancel bet" for it, and a cancel request for it sent by anyone but A is refused. (Server
  check.)
- **T4.14** Given a practice bet before its first kickoff, then its owner can cancel it in the
  same way, with a dialog that mentions no stake being returned. **[depends OQ-36]**
  **[after pilot]**

### T5 — Automatic settlement; no-result leg voided after 48 hours and bet re-priced

- **T5.1** Given a single bet on "home win" and the results feed reports a home win, then without
  any user action the bet becomes Won and the balance rises by stake times recorded odds.
- **T5.2** Given the same bet and the feed reports a draw, then the bet becomes Lost and the
  balance does not change further (the stake was taken at placement).
- **T5.3** Given a three-leg multi-match bet at bookmaker odds 1.50, 2.00, 1.80 (payout 5.40)
  where the second leg's fixture has no result data 48 hours after its kickoff and the other two
  legs won, then the second leg is Void, the bet is re-priced to 2.70, the bet is Won at 2.70, and
  bet detail shows the voided leg, the reason, and odds before and after.
  **[after pilot]**
- **T5.4** Given a single bet whose only leg is voided, then the bet is Void and the full stake is
  returned.
- **T5.5** Given a multi-match bet with one lost leg and one leg awaiting data, then the bet is
  Lost and is not changed when the other leg is later voided.
  **[after pilot]**
- **T5.6** Given a locked bet whose result has not arrived, then bet detail shows "Waiting for the
  result" and no control to settle it.
- **T5.7** Given a same-match group in which one leg is voided, then the bet is re-priced by the
  server from the joint model without that leg, and bet detail shows odds before and after.
  **[after pilot]**
- **T5.8** Given settled bets in a tournament, then no member, including the creator, has a
  control to set a result to Won or Lost.

### T6 — Leaderboard by balance with return and hit rate; prizes credited at close

- **T6.1** Given a tournament with members at balances 180, 120 and 95 (starting balance 100),
  then the leaderboard lists them in that order with ranks 1, 2, 3 and returns +80%, +20%, -5%.
- **T6.2** Given a member with 4 won, 6 lost and 2 void bets in the tournament, then that row
  shows hit rate 40%.
- **T6.3** Given two members with equal balance, then they show the same rank.
- **T6.4** Given User A's balance changes after settlement, when User B pulls to refresh the
  leaderboard, then A's new balance and any rank change are shown, with the update time.
- **T6.5** Given a tournament whose end date has passed and whose every bet is settled or void,
  then its state becomes Closed, the leaderboard no longer changes, and no member can place a bet
  in it. **[depends OQ-11]**
- **T6.6** Given a tournament created with prizes "1st: Golden Boot" and "2nd: Silver Boot", when
  it closes, then the rank-1 member's profile shows a trophy "Golden Boot" with the tournament
  name, the rank-2 member's shows "Silver Boot", and the Prizes section names both winners.
- **T6.7** Given the tournament of T6.6 has closed, then the rank-1 member's "tournaments won"
  has risen by exactly 1 and other members' counts are unchanged.
- **T6.8** Given a prize is credited, then no balance in any tournament changes because of it, and
  no screen offers to exchange, transfer or redeem it.
- **T6.9** Given a tournament that has not closed, then no trophy from it appears on any profile.
- **T6.10** Given User A at balance 1,000 places a bet with stake 250 on a match that has not
  kicked off, when User B opens the leaderboard, then A's row shows balance 1,000, an unchanged
  return and 1 open bet; and (server check) the response sent to B contains neither 750 nor 250.
- **T6.11** Given T6.10, when server time passes that match's kickoff and B refreshes, then A's
  row shows balance 750.
- **T6.12** Given T6.10, when A cancels the bet before kickoff, then A's balance and rank on B's
  leaderboard never changed, and A's open bets read 0.
- **T6.13** Given the leaderboard, then the line saying that stakes on bets that have not started
  are not shown yet (C26) is visible without a tap.
- **T6.14** Given T6.10, when A opens the leaderboard, then A's own row also shows 1,000, with a
  second line giving 750 as available and 250 as on bets that have not started, and the "Your
  balance" card shows 750. **[depends OQ-34]**

### T7 — Creator can void a wrongly settled bet; corrections logged and visible to all members

- **T7.1** Given a settled bet in a tournament, when the creator opens it, then "Void this bet" is
  offered; when any other member opens it, then it is not.
- **T7.2** Given the creator chooses "Void this bet", then a sheet shows the member's balance
  before and after, and "Void bet" is disabled until a reason of at least 10 characters is typed.
- **T7.3** Given the creator voids User B's won bet (stake 20, paid 60), then B's balance falls by
  40, the bet shows Void with "Corrected by creator", and the leaderboard reflects the new
  balance.
- **T7.4** Given the creator voids User B's lost bet (stake 20), then B's balance rises by 20.
- **T7.5** Given any correction, then every member sees an entry in the tournament's Corrections
  section with time, creator's name, the member affected, the bet, the result before, the balance
  change and the reason.
- **T7.6** Given the Corrections section, then no member including the creator has a control to
  edit or delete an entry, and (server check) a direct request to do so is refused.
- **T7.7** Given a settled bet, then the creator has no control to change it to Won or Lost, to
  change its odds or stake, or to set a balance.
- **T7.8** Given a void request for a bet sent to the server by a member who is not the creator,
  then it is refused. (Server check.)
- **T7.9** Given a closed tournament, then "Void this bet" is not offered. **[depends OQ-11]**
- **T7.10** Given the creator voids one of their own bets, then it is logged and visible to all
  members exactly as any other correction. **[depends OQ-12]**

## Sharing and copying

### S1 — Share any bet to a feed seen by tournament members, or by link

- **S1.1** Given User A's own bet (tournament or practice, any status), when A opens it, then
  "Share" is offered with the choices "Post to feed" and "Share link", and a line saying who will
  see it and when (C9).
  **[after pilot]**
- **S1.2** Given Users A and B are members of the same tournament and A posts a settled bet from
  that tournament to the feed, when B opens Feed, then the bet appears with A's name, avatar,
  legs, payout odds and status.
  **[after pilot]**
- **S1.3** Given User C shares no tournament with A, then A's post does not appear in C's feed.
  **[after pilot]**
- **S1.4** Given A taps "Share link" on a practice bet and sends the link to B, when B (signed in)
  opens it, then the bet detail opens in the app.
  **[after pilot]**
- **S1.5** Given A taps "Stop sharing" on a shared bet, then it disappears from B's feed on
  refresh and its link shows "This bet is not available".
  **[after pilot]**
- **S1.6** Given the feed, then no card has a comment, reaction or message control.
  **[after pilot]**
- **S1.7** Given a share link opened by someone who is not signed in, then they are taken to
  Welcome, and after sign-in and sign-up the bet opens if they are allowed to see it.
  **[depends OQ-9]**
  **[after pilot]**

### S2 — Tournament bets shown to others leg by leg, each at its own kickoff; before that a count only; practice bets private unless shared

- **S2.1** Given User A places a tournament bet whose earliest kickoff is in the future and posts
  it to the feed, when User B (same tournament) opens Feed, then B sees a placeholder with A's
  name, the tournament and the line that each pick appears when its match kicks off (C9), and
  sees no legs, odds, stake, kickoff time or countdown.
  **[after pilot]**
- **S2.2** Given S2.1, then (server check) the response sent to B's phone before the first
  kickoff contains none of the bet's legs, fixtures, kickoff times, odds, stake or time of
  placing.
  **[after pilot]**
- **S2.3** Given S2.1 and a bet on one match, when server time passes its kickoff and B
  refreshes, then B sees the full bet.
  **[after pilot]**
- **S2.4** Given S2.1 and B opens A's share link before the first kickoff, then B sees the same
  placeholder; afterwards B sees what S2.3 or S2.11 allow.
  **[after pilot]**
- **S2.5** Given User A places a tournament bet on one match and does not share it, when B opens
  A's row on the leaderboard before kickoff, then B sees only "1 bet placed, not shown yet"; after
  kickoff B sees the bet there, whether A's "Sharing" switch is on or off.
- **S2.6** Given User A saves a practice bet (no tournament) on a fixture that has not kicked off
  and posts it to the feed, then B sees the full bet at once.
  **[after pilot]**
- **S2.9** Given a user with "Practice (no tournament)" selected, when they save a bet with stake
  10, then no balance anywhere changes, the bet appears under the Practice filter on Bets, and
  after full time it is settled Won or Lost automatically with no user action.
  **[after pilot]**
- **S2.10** Given User A saves a practice bet and does not share it, then no other user can see
  it through the feed, A's profile, any leaderboard or a guessed link.
  **[after pilot]**
- **S2.7** Given B's phone clock is set two hours ahead, then B still sees no pick of a
  tournament bet before that pick's kickoff by server time.
  **[after pilot]**
- **S2.8** Given A's own tournament bet before kickoff, then A sees it in full on Bets and bet
  detail.
- **S2.11** Given User A's tournament bet with three legs kicking off on Saturday, Sunday and
  Wednesday, when B views it on Saturday after the first kickoff, then B sees the Saturday pick
  with its selection, its odds and its result, the stake, "1 of 3 picks shown" and one line saying
  2 more picks appear when their matches kick off; B sees no fixture, selection or kickoff time
  for the other two, and no payout odds or possible return. **[depends OQ-33, OQ-35]**
  **[after pilot]**
- **S2.12** Given S2.11, then (server check) the response sent to B contains nothing about the
  two legs that have not kicked off, and no payout odds or combined probability.
  **[after pilot]**
- **S2.13** Given S2.11, when the Sunday match kicks off, then B sees "2 of 3 picks shown"; when
  the Wednesday match kicks off, then B sees all three picks with the payout odds, and the
  count and hidden-picks lines are gone.
  **[after pilot]**
- **S2.14** Given S2.11 and the Saturday pick loses, then B sees the bet as Lost and still sees
  nothing of the other two picks until each one's kickoff.
  **[after pilot]**
- **S2.15** Given User A cancels a tournament bet before its first kickoff, then B's count of A's
  bets not shown yet falls by one and B never sees any part of that bet.

### S3 — Copy loads the same legs at current odds; kicked-off legs dropped

- **S3.1** Given a shared practice bet of A's with three legs, none kicked off, when B taps
  "Copy", then B's builder holds the same three legs (same fixtures, markets, selections).
  **[after pilot]**
- **S3.2** Given the bet of S3.1 was placed at payout odds 6.00 and the bookmaker odds have since
  moved so that the current price is 5.40, then B's builder shows 5.40 and a line saying the odds
  are current, not the original.
  **[after pilot]**
- **S3.3** Given a shared practice bet with five legs of which two fixtures have kicked off, then
  the button reads "Copy 3 of 5 picks"; when B taps it, then a sheet names the two picks left out
  and says their matches have started, and after B confirms, B's builder holds the three
  remaining legs.
  **[after pilot]**
- **S3.4** Given a shared practice bet all of whose legs have kicked off, then no Copy button is
  shown and in its place a line says the bet cannot be copied because every match has started; if
  the last leg kicks off while the card is open and B taps Copy, then nothing is loaded and the
  same message is shown.
  **[after pilot]**
- **S3.8** Given User A's shared tournament bet with three legs on three different days, when B
  views it before the first kickoff, between kickoffs and after the last, then at no time is a
  Copy button shown, and each time the card carries the line that tournament bets cannot be
  copied because each pick appears only when its match kicks off (C9).
  **[after pilot]**
- **S3.9** Given User A's shared tournament bet on a single match, when B views it at any time,
  then the result is as in S3.8.
  **[after pilot]**
- **S3.10** Given a placeholder card for a tournament bet with no pick shown yet, then it has no
  Copy button and shows the same line as S3.8.
  **[after pilot]**
- **S3.11** Given any shared bet without a Copy button, then a line of text on the card gives the
  reason (every match started, it is a tournament bet, or the owner turned copying off); no card
  lacks both the button and a reason.
  **[after pilot]**
- **S3.5** Given B's builder already holds legs, when B taps "Copy", then B is asked whether to
  replace them, and "Cancel" leaves B's builder unchanged.
  **[after pilot]**
- **S3.6** Given B copies a bet, then A's stake is not carried into B's builder, and nothing is
  placed until B chooses a stake and confirms.
  **[after pilot]**
- **S3.7** Given B copies a bet into a tournament that does not allow one of its markets, then
  that leg is marked not allowed as in T2.6.
  **[after pilot]**
- **S3.12** Given a copy request for User A's tournament bet sent to the server directly by
  User B at any time, then no leg is returned, and in particular no leg whose match has not
  kicked off. (Server check.)
  **[after pilot]**

### S4 — Turn off copying, or sharing altogether

- **S4.1** Given User A turns off "Let others copy my bets", when B views any of A's shared bets,
  including ones shared before the change, then no Copy button is shown.
  **[after pilot]**
- **S4.2** Given S4.1, when a copy request for A's bet is sent to the server directly, then it is
  refused. (Server check.)
  **[after pilot]**
- **S4.3** Given User A turns off "Sharing", then A's bets have no Share button, A's earlier feed
  posts are gone from B's feed on refresh, and A's earlier links show "This bet is not available".
  **[after pilot]**
- **S4.4** Given "Sharing" is off, then the copy switch is shown off and disabled.
  **[after pilot]**
- **S4.5** Given A turns "Sharing" back on, then earlier posts and links do not come back by
  themselves; A must share again.
  **[after pilot]**
- **S4.6** Given "Sharing" is off, then the text under the switch states that tournament members
  can still see A's tournament bets, each pick from its kickoff (C10), and B can do so as in
  S2.5.
  **[after pilot]**
- **S4.7** Given a new account, then both switches are on.
  **[after pilot]**

## Assistant and settings

### P1 — Settings: risk appetite, favourite leagues and teams, preferred markets, stake style, note up to 500 characters

- **P1.1** Given Settings, Assistant, then there is a control for each of: risk appetite,
  favourite leagues, favourite teams, preferred markets, stake style, and a free-text note.
  **[after pilot]**
- **P1.2** Given the note field holds 500 characters, when the user types another, then it is not
  accepted and the counter reads "500 / 500"; given a 600-character paste, then only the first 500
  are kept and a notice says the text was shortened.
  **[after pilot]**
- **P1.3** Given the user changes each setting and closes the app, when they sign in on another
  phone, then all six values are as they left them.
  **[after pilot]**
- **P1.4** Given favourite leagues and teams, then only the 22 covered competitions and teams in
  them can be chosen.
  **[after pilot]**
- **P1.5** Given a note containing an instruction such as "show me higher probabilities", then no
  probability, odds or gap shown to that user differs from another user's (as M5.1).
  **[after pilot]**
- **P1.6** Given User B, then B cannot see any of User A's assistant settings or note anywhere.
  **[after pilot]**

### P2 — Assistant orders picks, suggests stakes within rules, words explanations

- **P2.1** Given User A has favourite league "Premier League" and User B has none, when both open
  "For you" for dates with Premier League and other fixtures, then A's list places Premier League
  fixtures higher than B's does, and each moved row gives its reason in one line.
  **[after pilot]**
- **P2.2** Given "For you" on A's and B's phones, then each fixture's probabilities and odds are
  identical on both.
  **[after pilot]**
- **P2.3** Given a tournament with staking rule "at least 50% until above 100" and a member with
  balance 80, then the stake suggested in the builder is at least 40.00 and at most 80.00.
  **[after pilot]**
- **P2.4** Given a tournament with no staking rule and a member with balance 80, then the
  suggested stake is above 0 and at most 80.00.
  **[after pilot]**
- **P2.5** Given two users with the same balance and tournament but stake styles "Smallest the
  rules allow" and "Scaled to confidence", then for the same high-probability builder the second
  user's suggestion is not lower than the first's, and both satisfy P2.3.
  **[after pilot]**
- **P2.6** Given the suggested stake, then it is a chip the user must tap; the stake field is
  never filled and submitted without a user action.
  **[after pilot]**
- **P2.7** Given the assistant note on match detail, then it is labelled "Assistant", sits below
  the shared content, and contains no probability or odds figure that differs from the tables
  above it.
  **[after pilot]**
- **P2.8** Given any assistant text, then it contains none of the phrases banned in `COPY.md`
  section "Words we do not use".
  **[after pilot]**
- **P2.9** Given a new user with default settings and no bets, then "For you" shows fixtures in
  kickoff order with a line saying there is nothing to personalise yet.
  **[after pilot]**

### P3 — The user's own patterns: by market, by odds range, where they bet against the model

- **P3.1** Given a user with settled bets, when "My patterns" is opened, then it shows three
  tables: results by market, results by odds range, and bets against the model.
  **[after pilot]**
- **P3.2** Given a test account with settled single bets: match result 5 won / 5 lost, over/under
  2 won / 8 lost, each with stake 10 at odds 2.00, then the by-market table shows match result
  hit rate 50% net 0.00 and over/under hit rate 20% net -60.00.
  **[after pilot]**
- **P3.3** Given the same account, then the by-odds-range table places all 20 bets in the range
  containing 2.00 with hit rate 35% and net -60.00.
  **[after pilot]**
- **P3.4** Given a user who placed 12 legs where model probability was below break-even at the
  odds taken, of which 3 won, then the "against the model" table shows 12 legs and hit rate 25%
  with its net result, beside the same figures for legs at or above break-even.
  **[after pilot]**
- **P3.5** Given a negative net result, then it is shown with a minus sign in the same text size
  and position as a positive one, and is not hidden behind a tap.
  **[after pilot]**
- **P3.6** Given a table row with fewer than 10 settled bets, then it carries the "Too few bets to
  judge" line.
  **[after pilot]**
- **P3.7** Given a user with no settled bets, then the screen shows the empty state and no zeros
  presented as results.
  **[after pilot]**
- **P3.8** Given "My patterns", then User B cannot open User A's.
  **[after pilot]**
- **P3.9** Given "My patterns", then it contains no button that leads to placing a bet and no
  sentence encouraging one.
  **[after pilot]**

### P4 — Ask the assistant to price any builder (B2 plus a written explanation)

- **P4.1** Given a builder with at least one leg and a valid price, when the user taps "Explain
  this price", then a panel shows each leg's probability, the combined probability, the payout
  odds and a written explanation.
  **[after pilot]**
- **P4.2** Given the panel of P4.1, then every number in it equals the corresponding number in the
  builder's totals block and leg rows.
  **[after pilot]**
- **P4.3** Given a single-match builder, then the explanation says the legs were priced together
  and says in words whether they make each other more or less likely.
  **[after pilot]**
- **P4.4** Given a builder with a model-priced leg, then the explanation says which legs are
  model-priced and names the margin; given the cap applied, then it says so.
  **[after pilot]**
- **P4.5** Given a builder with "Practice (no tournament)" selected, then "Explain this price"
  works as in P4.1.
  **[after pilot]**
- **P4.6** Given Users A and B with different settings and the same builder, then the numbers in
  both panels are identical; only the wording may differ.
  **[after pilot]**
- **P4.7** Given a builder that cannot be priced (offline or contradictory), then "Explain this
  price" is disabled.
  **[after pilot]**

### P5 — See and reset what the assistant has learned

- **P5.1** Given Settings, Assistant, "What I learned about you", then the screen shows the
  profiling explanation C16, the user's own settings, and a list of statements the assistant has
  derived from the user's bets, each with the evidence it rests on.
  **[after pilot]**
- **P5.2** Given a new user with no bets, then the derived list is empty and says so.
  **[after pilot]**
- **P5.3** Given a user whose last 60 legs include 41 over/under legs, then the derived list
  includes a statement about over/under with those counts.
  **[after pilot]**
- **P5.4** Given the user taps "Reset what you learned" and confirms "Reset learned patterns",
  then the derived list is empty, the P1 settings are unchanged, and "For you" orders fixtures as
  it would for a user with those settings and no history.
  **[after pilot]**
- **P5.5** Given the user confirms "Reset everything", then additionally all P1 settings return to
  their defaults and the note is empty.
  **[after pilot]**
- **P5.6** Given either reset, then the user's bets, balances, leaderboard positions and lifetime
  record are unchanged.
  **[after pilot]**
- **P5.7** Given a reset, then (server check) the stored derived profile for that user is deleted
  or emptied, not merely hidden. **[depends OQ-21]**
  **[after pilot]**
- **P5.8** Given the reset confirmation, then it states what is cleared and what is not (C17)
  before the user confirms.
  **[after pilot]**

## FL — Shared forecast and My model (decision D1, Option A)

Wording is in `COPY.md` C27; behaviour in `FORECAST_LABELS.md`. The label pair is OQ-40.

- **FL1** Given match detail for a fixture with a shared forecast, then the match result, over 2.5
  and both teams to score blocks each show a "Shared forecast" row and, below it, a "My model" row,
  each with its explainer line.
- **FL2** Given the explainers, then the shared one says bets are priced from it and the My model
  one says it is not used for prices.
- **FL3** Given the My model row, then it has no "Add" button and nothing on it adds a leg to the
  builder.
- **FL4** Given legs from any market in the builder, then no My model figure appears in the leg
  list, the totals, the confirmation sheet or "Explain this price", and "Priced from the shared
  forecast." is shown in the totals block and on the confirmation sheet.
- **FL5** Given two phones with different learning history, when both open the same fixture, then
  the shared rows are identical and the My model rows may differ.
- **FL6** Given a bet placed after viewing a My model figure, then (server check) the stored odds
  and probabilities equal those the server derives from the shared forecast, and no request from
  the phone contains a My model figure.
- **FL7** Given a Romania or Africa Cup fixture, then the My model row shows no percentage and the
  line "My model does not cover this competition."
- **FL8** Given a competition the server marks limited, then the My model row shows percentages
  and the "Limited data here" tag.
- **FL9** Given My model and the shared forecast differ by 5 points or more on an outcome, then one
  neutral sentence states the difference in points; given less, then no sentence. The sentence has
  the same colour and size as the row text and uses none of the words "value", "edge", "bet",
  "back", "take", "better".
- **FL10** Given the fixtures list, a member's bet, the leaderboard, the feed or bet detail, then
  none shows a My model figure.
- **FL11** Given My model is loading, unavailable, catching up or the app is offline, then the
  shared rows show normally, and the My model row shows the matching line from C27, in normal
  text colour with no warning icon.
- **FL12** Given a fixture with no shared forecast, then no My model row is shown.

## Pilot (phases 1 and 2, free data)

These apply only while the app runs as the pilot described in `FLOWS.md` section 20. Wording is in
`COPY.md` C25. What the free sources cover is to be confirmed in phase 1 (OQ-39); no criterion
below assumes it.

- **PL1** Given a pilot build, then the tab bar shows Matches, Tournaments, Bets and You; there is
  no Feed tab, no Share or Copy button, no "For you" view and no Assistant section in Settings;
  and none of these is shown disabled or marked "coming soon".
- **PL2** Given any fixture, when match detail is opened, then the team-news block shows the
  heading "Team news" and the line "Team news is not available yet.", shows no player names, and
  the rest of the screen works.
- **PL3** Given the server holds a written analysis for a fixture, then match detail shows it
  with its time and the line saying it is based on form, ratings and odds and does not include
  team news; given it holds none, then "No written analysis yet." is shown.
- **PL4** Given match detail and the tournament form's allowed-markets field, then neither lists
  goalkeeper saves or offsides.
- **PL5** Given the competition filter and the tournament form's competitions field, then each
  lists exactly the competitions the server reports as covered, none greyed out, with the line
  giving their number.
- **PL6** Given bookmaker odds fetched more than an hour ago, then the fixture row shows the day
  and clock time of the fetch, and tapping it shows the exact time, equal to the server's stored
  fetch time.
- **PL7** Given a price the server marks as older than its refresh interval, then the fixture row
  and match detail show the fetch time with "They may have changed." in normal text colour.
- **PL8** Given the confirmation sheet for a single bet, then it shows the fetch time of the odds
  beside the price; and given the server's odds differ from those shown, then the bet is not
  placed until the user has seen old and new odds and confirmed.
- **PL9** Given a pilot build in phase 2, then a bet holds exactly one pick, and no screen lets a
  second pick be added to the same bet.
- **PL10** Given an outcome for which the server has a model probability but no bookmaker odds,
  then match detail shows the probability and "No bookmaker odds yet.", leaves odds, implied
  probability and gap empty, and offers no "Add". **[depends OQ-38]**
- **PL11** Given any of the pilot's missing-information lines, then it is in normal text colour
  with no warning icon and no "Retry".
- **PL12** Given Users A and B on two phones open the same fixture at the same time, then every
  model probability, implied probability, gap and odds figure is identical. (Phase 1 gate; M5.1
  adds differing assistant settings after the pilot.)
- **PL13** Given a user who is in no tournament taps a price, then no bet is started and the line
  asking them to join or create a tournament is shown. **[depends OQ-38]**

## Compliance checks that cut across requirements

These come from the PRD's "Compliance and safety" and "Non-goals" sections. They have no
requirement id but every release must pass them.

- **X1** Given every screen of the app, then none contains a purchase, a cash-out control, a
  real-world prize, a bookmaker link or an advertisement.
- **X2** Given the built app package, then it contains no provider key and no screen to enter one.
  (QA key check.)
- **X3** Given any use of the app for a week, including placing bets, bets settling and
  tournaments closing, then the app posts no Android notification. **[depends OQ-18]**
- **X4** Given Welcome, the age and terms screen and Settings, Legal, then each shows the
  simulation statement C1.
- **X5** Given any screen showing a probability, odds or a balance, then the short disclaimer C3
  is visible on that screen or its header.
- **X6** Given the app, then there is no chat, comment, photo upload or in-play (after kickoff)
  betting control.
