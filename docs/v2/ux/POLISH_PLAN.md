# Bet Analyst v2: UI polish audit and plan

Owner: Product and UX agent. 17 Nov 2026. Design only: no app code is changed. Mobile implements
later, after the "My model" row work. Rules from the PRD still apply to everything below: virtual
money only, no wording that urges a bet, a badge or flag with every match, and the labels
"Shared forecast" and "My model" kept apart (`FORECAST_LABELS.md`).

Files read: `ui/nav/AppRoot.kt`, `ui/onboarding/Onboarding.kt`, `ui/theme/Theme.kt`,
`ui/common/Components.kt`, `ui/suggestions/SuggestionsScreen.kt`, `ui/match/MatchDetailScreen.kt`,
`ui/slip/BetSlip.kt`, `ui/tournaments/TournamentsScreen.kt`, `ui/tracker/TrackerScreen.kt`,
`ui/scan/ScanScreen.kt`, `ui/stats/StatsScreen.kt`, plus `FLOWS.md`. I read code, not a running
app, so colour and size remarks come from the code values.

## Part 1. The ten biggest problems today

1. **Two tabs for one job: Scan, then Picks (navigation).** `AppRoot.kt` TABS. To see a match you
   open Scan, choose dates, tick competitions, load matches, run a scan, then switch to Picks. The
   Picks tab is empty until you do (`SuggestionsScreen.kt` empty state: "Pick dates on the Scan
   tab..."). A new user must learn the app's internal pipeline before seeing a single match. v2
   already plans one "Matches" list (FLOWS 1.2); this is the biggest daily friction.

2. **Top bar is crowded and unclear (navigation).** `AppRoot.kt` TopAppBar. A title, a small green
   tournament name under it that is only tappable when you have two or more tournaments, and two
   icons (Account, Settings). The tournament switcher has no visible button shape when there is one
   tournament, and its arrow icon is described to TalkBack as "Switch tournament" but the whole
   column is the click target, not the icon. Account and Settings next to each other is confusing
   (where do I put my API key? where is my profile?).

3. **First run asks for the hardest thing first (onboarding).** `Onboarding.kt` step 1 is "Add
   your API keys", naming four providers. A non-technical player cannot do this and has not yet
   seen any value. Skip ends the intro with nothing explained, and there is no way back except a
   Settings option. The intro also says nothing about virtual money, which the PRD wants stated
   early. The overlay hides the whole app, so it cannot point at real screens.

4. **Pick cards cram too much into one card (information density).** `SuggestionsScreen.kt`
   SuggestionRow. One card holds a date line, match name, a 22sp pick-plus-odds headline, a
   probability chip, a value pill, a break-even line, an "Edge over the market" line, a same-game
   line, a multis line and a "Scanned" timestamp, plus an Add button. That is up to ten pieces of
   information; the match name is one line of small text, and the most visually loud item is the
   odds, not the match.

5. **Probability, odds and "value" are shown three different ways with no explanation
   (odds and probability display).** `Components.kt` ProbChip colours a percentage green, amber or
   grey by size; ValuePill shows "+4% value" in green or "-6% value" in red; BreakEvenLine shows
   "Below break-even (needs 73.5%)" in red; EdgePill shows "EDGE" in amber. The colours mean
   "confidence" in one place and "good or bad bet" in another. Percentages round to whole numbers
   in chips but to one decimal in the break-even line. Odds always show decimals ("2.00") with no
   hint what they mean. None of the three has a tap-for-meaning.

6. **The words "value", "edge" and "EDGE" conflict with the v2 rules (consistency, PRD).**
   `Components.kt` ValuePill and EdgePill, `SuggestionsScreen.kt` ("Edge over the market"),
   `BetSlip.kt`. Green "+4% value" and an amber "EDGE" badge read as "this is a good bet, take it",
   which `FORECAST_LABELS.md` section 4 forbids. Red "Below break-even" shouting at the user is
   the opposite problem: scolding. These need neutral wording and neutral colours.

7. **Bet builder is a bottom sheet of rows with fine print (bet builder).** `BetSlip.kt`. The bar
   above the tabs is called "slip", the button says "Add to slip" or "Slip" or "In slip" depending
   on size, the sheet is titled "Bet slip", and the final button says "Track bet in {tournament}".
   Four names for one thing, and "Track" is not what a player means by "place". The stake, the
   returns and the "Estimates only, virtual money" line are in `labelSmall` (12sp), the only place
   the virtual-money reassurance appears, and it is the smallest text on screen. A tournament
   picker is an outlined button inside the sheet and easy to miss.

8. **Tournament screens are a settings form, not a competition (tournament screens).**
   `TournamentsScreen.kt`. Each tournament card shows balance, goal, a progress bar and a line of
   rules shorthand: "Odds 1.50-3.00 · stake >=10% until $200 · prefer 1X/X2 · 7 comps". That
   shorthand is unreadable to a beginner. There is no leaderboard, no members, no deadline, no
   "what do I do next". A small pencil icon is the only way to edit. The create dialog is a
   scrolling dialog with comma-separated text fields ("Other competitions (comma separated)").
   FLOWS section 4 and 11 already specify better; the current screens cannot grow into them.

9. **Touch targets and text size are below comfortable levels (accessibility).** `Components.kt`
   Pill uses `labelMedium` with 3dp vertical padding; `labelSmall` is set to 12sp in `Theme.kt`;
   timestamps, break-even notes, the virtual-money line and the "x% to goal" caption all use it.
   Icons inside buttons are 16 to 18dp. `TrackerScreen.kt` puts "Won", "Lost" and "More..." side
   by side in a row with 6dp between, and next to a Delete icon; one mis-tap settles a bet (there
   is an Undo snackbar, which helps). Pills that carry meaning (Pending, Won, Void) are not
   buttons but look like them.

10. **Screen-reader support is almost absent (accessibility: TalkBack).** I found only two uses of
    `semantics`, `clearAndSetSemantics` or `stateDescription` in the whole `ui/` folder and 33
    icons with `contentDescription = null`. Cards are read as loose fragments ("62 percent model",
    "plus 4 percent value", "2.00") with no sentence tying them to a match. Probability bars and
    charts (`Charts.kt`) rely on colour and a legend; the code comment says dash patterns back up
    colour in charts, but the chips do not have an equivalent. Nothing groups a card so that
    TalkBack reads "Arsenal v Chelsea, Saturday 15:00, home win 62 percent, odds 2.00" as one
    stop. Large font scale (200%) is not handled: the five-tab bottom bar uses `maxLines = 1`
    labels, and "Tournaments" will clip.

Also noted, smaller: no team badges anywhere in the v1.3 code (PRD M6 needs them); the Stats screen
leads with money charts and puts model accuracy far down; the app follows the phone's light or dark
setting, so the dark look is a choice the owner cannot make inside the app; empty states are
decent (one title, one sentence, one button) but each points at a different tab, so a new user
bounces between Tournaments, Scan and Settings.

## Part 2. Prioritised plan

Effort is for the Mobile agent: **S** about a day or less, **M** a few days, **L** a week or more.
"Needs you" marks owner decisions, listed in Part 3.

### Must (do before anyone else uses the app)

| # | Item | Effort | What you will see | Needs you |
| --- | --- | --- | --- | --- |
| M1 | Neutral wording for value and edge (problem 6): replace "value" and "EDGE" pills with a plain "Gap +4 points vs bookmaker" line in normal text colour; remove red "Below break-even" scolding; keep the break-even figure inside a tap-for-meaning help sheet | S | The loud green and amber badges disappear. Numbers stay, but nothing says "bet this". | D1 (wording) |
| M2 | Group every card for TalkBack and set content descriptions (problem 10): one spoken sentence per match card, per pick, per leaderboard row; real labels for icons | M | Nothing visible. TalkBack users get a usable app. | no |
| M3 | Bigger minimum sizes (problem 9): no text under 12sp, body text 14sp at least, every tap target 48dp, 8dp gaps between Won, Lost, More; support 200% font size without clipping (tabs become icons with a label that wraps or shows below) | M | Slightly larger, calmer spacing. Nothing moves around. | no |
| M4 | One name for the builder (problem 7): "Bet builder" bar, "Add to bet" button, "Place bet" final button; virtual-money line in normal size, always visible above the button | S | Same sheet, clearer words, stake and returns easier to read. | D2 (button word) |
| M5 | Match card redesign, mockup 1 (problems 1, 4, 5): badge, teams, kickoff, a one-line flag row, then two forecast rows labelled "Shared forecast" and "My model" with identical bar style and one "Add" on the shared row only | M | Each match is a calm card with two clear rows instead of ten fragments. | D3 |

### Should (the next release after that)

| # | Item | Effort | What you will see | Needs you |
| --- | --- | --- | --- | --- |
| S1 | Merge Scan and Picks into "Matches" with a "For you" toggle (problem 1), scan becomes a pull-down "Refresh" plus a "Filters" sheet | L | One tab instead of two. You see matches immediately; no manual scan step. | D4 |
| S2 | First run in value order (problem 3): 1) one screen saying what the app is and that money is virtual, 2) sign in with Google, 3) join or create a tournament, 4) browse matches with sample data. API keys move behind "Advanced" in Settings | M | A 30-second intro that ends on a real match list, not on a keys form. | D5 |
| S3 | Tournament home with leaderboard, mockup 3 (problem 8): rank, avatar, name, balance, change since yesterday, your row pinned at the bottom, rules in plain sentences | L | You see standings and your position first, rules one tap away. | no |
| S4 | Simplify the top bar (problem 2): title plus a visible tournament chip with a down arrow (always visible, even with one tournament, then opens "Create or join"); one profile avatar that opens a screen with Account and Settings entries | S | One avatar instead of two icons; the tournament chip looks tappable. | no |
| S5 | One format for odds and percentages (problem 5): percentages whole numbers everywhere except a "details" view; odds as decimal with a small "pays 2.00 for each 1" line in the builder; same colour for all probability bars | S | Numbers look the same in every screen. | no |
| S6 | Bet builder redesign, mockup 2 (problem 7): leg list with remove buttons, stake chips (10 / 25 / 50 / max), a large "Returns if it wins" line, a "Practice or tournament" switch, rules check ("Within this tournament's odds limit") | M | A builder that explains itself and shows what each rule means before you place. | no |

### Could (nice, not needed to launch)

| # | Item | Effort | What you will see | Needs you |
| --- | --- | --- | --- | --- |
| C1 | In-app theme choice: System, Dark, Light | S | A setting in Settings. Default stays "System". | D6 |
| C2 | Contextual tips instead of the overlay intro: a one-time hint bubble on the first match, the first builder, the first tournament | M | Small hints at the moment you need them. | no |
| C3 | Stats screen reorder: lead with "How accurate were the forecasts" (both Shared forecast and My model, same chart style), money below | M | The first thing in Stats is whether forecasts were any good. | no |
| C4 | Pull-to-refresh and "Updated 5 min ago" on every list (data age is already a PRD pilot rule) | S | A small grey line under the title. | no |
| C5 | Haptic tick and a short check-mark animation when a bet is placed | S | A moment of confirmation. | no |
| C6 | Replace comma-separated competitions in tournament create with a checklist and search | M | Tap to choose leagues, no typing. | no |

## Part 3. Decisions needed from the owner

**D1. Wording for the gap between the forecast and the bookmaker (M1).**
- (a) "Gap: +4 points" with a "?" help sheet. Neutral, short. **Recommended.**
- (b) "Forecast 62%, bookmaker 58%" with no difference shown. Safest, but you do the sum.
- (c) Keep "value" but in grey. Familiar to bettors; still sounds like a recommendation.

**D2. Final builder button (M4).**
- (a) "Place bet". Everyone understands it; virtual-money line sits right above. **Recommended.**
- (b) "Confirm bet". Slightly more careful.
- (c) "Track bet" (today). Accurate for v1.3 but wrong once bets are locked in a tournament.

**D3. Match card style (M5).**
- (a) Two stacked rows, Shared forecast on top, My model below, each with a bar. **Recommended** (mockup 1).
- (b) Side-by-side columns. Compact, but too narrow at large font sizes.
- (c) Shared forecast only on the list; My model only on the detail screen. Cleanest list, but hides the My model feature you asked for.

**D4. Merge Scan into Matches (S1).**
- (a) Merge fully; the app fetches in the background and you pull to refresh. **Recommended** for v2 (matches FLOWS 1.2).
- (b) Keep Scan as a small button inside Matches that opens today's scan screen. Less work, keeps the old pipeline.
- (c) Keep two tabs for now. No work, the first-run problem stays.

**D5. First-run order (S2).**
- (a) What the app is, sign in, tournament, matches; keys in Advanced. **Recommended.**
- (b) Keep keys first for now (today). Only sensible if the pilot needs every tester to bring their own data keys.
- (c) Skip the intro entirely and use contextual tips (C2) only.

**D6. Light and dark (C1).**
- (a) Follow the phone (today). **Recommended.**
- (b) Always dark, matching the mockups and the pitch-green look.
- (c) A switch in Settings. Most flexible, small extra work.

Mockups assume dark, because that is what you see on your phone today. They are in
`docs/v2/ux/mockups/index.html`.
