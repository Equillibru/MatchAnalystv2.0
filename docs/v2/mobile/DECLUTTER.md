# Mobile declutter, themes and navigation (17 Nov 2026)

Branch `v2/p1-mobile-declutter`. Owner feedback after testing the latest build on the phone: the screens are too crowded; Midnight's blue is too bright and the app needs warm themes; Settings must be left by tapping a bottom tab.

## The rule (measurable)

1. One primary thing per screen, and at most one filled primary button.
2. At most 3 to 4 pieces of information above the fold (what shows without scrolling on a 360 x 780 dp phone at default font size).
3. Anything else sits behind a `Show` row (`RdMore`, closed by default, 48 dp tall, announced as a button with Expanded / Collapsed) or a help sheet.
4. Plain sentences of at most about 20 words. No "tail mass", "kind", "blend". Percentages only as the headline forecast numbers.
5. Spacing: 16 dp between blocks, 20 dp screen margins, touch targets 44 dp or more.

`DeclutterTest` enforces the wording part on every new string: banned words (COPY house list), no jargon words, at most 160 characters each.

## Before and after, per screen

### Create tournament (`CreateTournamentScreen`)
Before: one long scrolling form of 8 cards (name, dates, competitions as a wall of chips, balance, markets, staking, odds limit, prizes) plus a note on top, then a review page with 7 rule lines and 2 notes.

After: four steps, header "Step n of 4 · title".
| Step | Shows | Moved or removed |
| --- | --- | --- |
| 1 Name and dates | name field, Start and End buttons, one muted line. Primary `Next`. Quiet link `Use the standard setup` (jumps to Review, or to the first step with a problem) | RULES_NOTE moved to the review; time zone line moved to "All the rules" |
| 2 Competitions | question, three presets (All, Clubs, National teams), count | single chips behind `Choose one by one`; Select all / Clear replaced by presets. Default: every competition is already chosen |
| 3 Rules | "Standard rules" card with 4 short sentences; `Change the rules` and `Prizes (optional)` closed | balance, bet types, staking, odds limit, prizes behind the two rows |
| 4 Review | tournament name, 3 lines, one note, `All the rules` closed, primary `Create tournament` | full 7 sentences, the "nobody can change them" line, time zone, virtual-money line behind `All the rules` |

Taps after typing a name: **2** with the standard setup link (link, Create tournament); **4** through all steps (Next, Next, Review, Create tournament). The owner asked for 3; the link makes it 2 and the plain path stays 4 because Review is a step of its own (decision below). System Back and the header arrow go one step back; Back on step 1 closes. The server's field errors (`INVALID_REQUEST`) jump to the step that shows that field. No rule, request body or limit changed.

### Join (`JoinScreen`)
Before: intro, field, then a card with creator line, 7 rule sentences, a start-balance line.
After: intro (hidden once a code was found), field, card with name, "Created by · n members" and one line "You start with ...". Rules behind `See the rules`. One primary button (Find / Join / Open).

### Terms (`TermsScreen`)
Before: heading, a 4-sentence statement, "The terms in short" and 5 bullets, two boxes, line for under-18s, Continue, Sign out.
After: heading, 2 short sentences, `Read the terms` (statement and 5 bullets inside), two boxes, Continue, Sign out. The full C1 text is still one tap away and unchanged; the two boxes and Continue are unchanged.

### Tournament cards (Tournaments tab, `ServerTournaments.kt`)
Before: name, "Invite-only · ends d MMM · you created it", balance, "Invite code" label, code, Copy, Share, help line, New code, Stop this code, "Settled bets (creator tools)".
After: name, "n members · Open", the code. `Details`: ends date, your balance, Copy code, Share link, help line, New code, Stop this code, creator tools. Two equal buttons Create / Join became one primary `Create a tournament` and a link `Join with a code`.
Members: the plain `tournaments` read has no member count, so the card shows the count only when the server row carries `member_count` (parser ready, query unchanged). Until backend exposes it the card shows just the status.
This-phone tournaments (v1.3): card shows name, balance, `Active`; goal, bar, percent, rules, Edit and Make active are under `Details`. The home block lost its single-row standing and the "Placeholder" paragraph; rules sit under `Rules`. "All tournaments" lists only when there are two or more.

### Match card (`MatchesScreen`)
Before: competition + kickoff, 2 team rows (one with an "Odds n h old" tag), Shared forecast, My model, gap line with "What does this mean?".
After: kickoff, 2 team rows with badges, Shared forecast row, My model row. Competition, odds-age tag, gap line and "rough" sub-label moved to match detail (`About these numbers`, header). The three link buttons under the list became one `More` row.

### Match detail (`MatchDetailServer`)
Before: teams, forecast card with odds sentence, all markets as 8 rows each with a raw "67% / 33%", a separate My model card with learned-from, limited, "You cannot bet", gap.
After, in order: teams, **headline card** (Shared forecast, My model, "Bets are priced from the shared forecast."), heading `Bet on this match`, collapsible sections Match result (open), Double chance, Goals, Both teams to score (title shows `· n chosen`), then `About these numbers` (odds age, learned-from, limited, gap, you cannot bet). The "67% / 33%" under each market was dropped from the screen (still in the TalkBack sentence).

### Account (`AccountScreen`)
Two paragraphs became one sentence; "Profile: Name (avatar 3)" became the display name. Sign out stays the only action when signed in.

## Badges (item 4)
`BadgeUrls` hosts untouched. `TeamBadge` now always occupies one fixed square (`size` dp): the crest and the initials circle fill exactly the same slot, so rows do not jump when an image loads or fails. Initials: first letters of the first two words ("Man City" MC, "Real Madrid" RM), up to three letters of a one-word name ("Arsenal" ARS), `?` when there is no letter; text is slightly smaller for three letters so it never touches the circle. Pure function `badgeLetters` is unit tested.

## Themes (item 2)
Tokens and `ThemeContrastTest` kept. Added Ember (warm charcoal, amber), Cocoa (dark chocolate, gold), Terracotta (dark clay brown, coral), Sand (warm cream, terracotta accent and deep-blue My model); Sunrise (existing) is grouped as Warm, so Warm has five. Midnight softened: background `0A0D14` (was `070B16`), accent `7FA3D6` (was `5B9DFF`), lower saturation and card `11151F`. Every theme passes the contrast test (body text, muted, both accents on bg, card, inner and nav at 4.5:1; button text on accent at 4.5:1; badge initials 4.5:1; accent versus My model colour differ by luminance, not hue alone). Picker: grouped Dark / Light / Warm / Automatic ("Follow phone"), each row has a five-block swatch preview and a name. A saved id that is unknown (older or newer build) falls back to Pitch (`AppThemes.fromName`, tested).
| Theme | Group | bg | accent |
| --- | --- | --- | --- |
| Pitch | Dark | 0B100D | 22C55E |
| Midnight | Dark | 0A0D14 | 7FA3D6 |
| Graphite | Dark | 111214 | FFFFFF |
| Daylight | Light | F4F8F5 | 136B34 |
| Ember | Warm | 17120F | F2A33A |
| Cocoa | Warm | 1B1410 | D2A844 |
| Terracotta | Warm | 1F1411 | F08A6C |
| Sand | Warm | F7F0E4 | A8452A |
| Sunrise | Warm | FFF8F0 | B33A08 |

## Navigation (item 3)
The bottom bar was already drawn on Settings, but its tab tap used `popUpTo(start) { saveState }` + `restoreState`, which could restore a stack that still held Settings, so a tap seemed to do nothing. Now `TabNav.planFor(current, tab)` (pure, in `ui/nav/TabNav.kt`): from Settings, Account, Profile, Create and Join a tap pops the screen and opens the tab fresh (Matches pops to the start screen); on the tab itself it does nothing; other tab switches keep each tab's own state as before. `TabNav.selectedTab` lights the Tournaments tab on Create and Join and no tab on Settings, Account and Profile. System Back is unchanged (pops one screen). `TabNavTest` covers every combination.

## Not changed
v1.3 scan code, My model (on-device numbers are never sent anywhere), `BadgeUrls`, image hosts, Room, server calls, request bodies, rules and limits.


> Update 18 Nov: Ember, Terracotta and Sunrise were removed; see the "Brand, profile and themes" section of HANDOFF.md for the replacements.
