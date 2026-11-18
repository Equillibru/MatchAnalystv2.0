# Matches tab: more games on the first page (17 Nov 2026)

Branch `v2/p1-mobile-dense`. Owner request: the declutter round made each match card clean but tall, so only a few matches fit per screen. Goal: roughly 6 to 8 matches visible on a 6.8-inch phone (Galaxy S22 Ultra) without scrolling, still readable.

## Rows per screen (estimate, not measured on a device)

Assumptions: S22 Ultra at its default FHD+ setting is about 412 x 883 dp. Status bar about 28 dp, bottom tab bar about 80 dp, gesture area about 16 dp, so the app area for the screen is about 755 dp. Default font size. Line heights are the usual 1.2 x text size.

| | Before (card) | After (compact row) |
| --- | --- | --- |
| Header + filters | title block 72 + chip row 52 + list padding 8 = 132 dp | one bar 56 dp + sticky day header 36 dp = 92 dp |
| One match | padding 32 + kickoff 16 + 2 team rows 2 x 28 + Shared forecast 55 + My model 55 + 4 gaps x 12 = 262 dp, plus 14 dp between cards = 276 dp | 64 dp row (8 padding + 2 x 20 dp badge/name lines + 4 gap + 12 slack) + 1 dp divider = 65 dp |
| Space for matches | 755 - 132 = 623 dp | 755 - 92 = 663 dp |
| Matches visible | 623 / 276 = **2.3** | 663 / 65 = **10.2**; minus one more day header (36 dp) when the day changes on screen = **about 9** |

On a 360 x 780 dp phone (app area about 656 dp): before 524 / 276 = **1.9**; after (656 - 92) / 65 = **8.7**, about **8**. At 130% font scale or more the forecast moves under the teams (row about 100 dp): about 5 to 6 rows on the S22 Ultra. At 200% rows grow and text wraps to two lines; nothing is clipped.

The goal was 6 to 8; the design gives 8 to 9 on the S22 Ultra at default text, so rows were kept at 64 dp (not squeezed to 48) to stay uncrowded.

## Ideas evaluated and the choice

| Idea | Decision | Why |
| --- | --- | --- |
| One compact row per match with a one-line forecast summary | **Done** | The big win: 276 dp became 65 dp. Two short team lines (not one line `Home v Away`) because long names such as "Wolverhampton Wanderers" would otherwise be cut on a 412 dp screen; the time sits on the left, the summary on the right |
| Summary content: the favourite and its percentage plus a tiny three-segment bar | **Done** | `Home 52%` plus the same stacked bar as the big forecast, 5 dp high. Same green as Shared forecast, so the colour meaning does not change. Tie: Home, then Draw, then Away |
| Full two forecast rows in an expandable row | **Done** | Tapping the forecast summary (48 dp or more, announced as a button, Expanded / Collapsed) opens the competition, the full Shared forecast, My model and `Open match`. One row open at a time. Tapping the rest of the row opens match detail directly |
| My model vs Shared forecast distinction kept | **Done** | The summary is the Shared forecast only. My model (blue) is in the expanded row and in match detail, unchanged. No Add button anywhere |
| Sticky day headers instead of a line per card | **Done** | `Today`, `Tomorrow`, `Sat 21 Nov` with a match count; the day is not repeated in each row, only `15:00` |
| Competition header per group | **Not done** | A header for each competition costs one 28 dp line per league per day (about half a row each) and mixes the time order. The competition is in the expanded row and in match detail. The filter button already narrows by day. Can be added later if the owner wants it |
| Hide chips behind one compact filter button | **Done** | The chip row became one pill (`Today`) with a four-item menu in the same bar as the title and the account circle. Saves 52 dp. Comfortable keeps the chips |
| Collapsing top bar that hides on scroll | **Not done** | The bar is already only 56 dp; hiding it would take the filter out of reach while scrolling and needs scroll-connection code that cannot be tried here. The tournament line scrolls away with the list instead. The `More` row is the last item of the list, so it never takes space on the first screen |
| `Compact / Comfortable` setting, default Compact | **Done** | Settings > Match list. Applies at once, stored on this phone only (SharedPreferences `ui_density`). Comfortable is exactly the old card list and chips, so the owner can compare |
| Smaller padding but 48 dp targets | **Done** | Row 64 dp minimum, forecast toggle 64 dp, filter pill and menu items 48 dp, `Open match` 48 dp |

## Layout, accessibility and fonts

- Badges: same fixed square (`TeamBadge`), 20 dp here (28 dp in Comfortable); initials fallback unchanged; no new image host.
- Rows use `heightIn(min = 64.dp)`, never a fixed height. From font scale 1.3 (or a screen under 340 dp wide) the forecast cell moves under the teams and team names may wrap to two lines (`MatchRowText.stackedForecast`).
- TalkBack: the match part of a row reads as one button: `Arsenal v Chelsea, kickoff 15:00, Shared forecast: home win, 52 percent`. Next stop is the forecast button (`Show forecasts` with state Collapsed or Expanded), then, when open, the competition, both forecasts (each reads its three numbers) and `Open match`. Day headers are headings, so the heading rotor jumps day to day.
- Contrast: no new colours or tokens. Text uses `text` and `muted` on `bg` / `card` as before, the favourite uses the accent on `bg`; all pairs are already covered by `ThemeContrastTest`.

## Code

| File | What |
| --- | --- |
| `v2/MatchDensity.kt` | pure: `MatchDensity` (default Compact, unknown name falls back), `StringKv` + `MatchDensityPref`, `MatchRowText` (time, `byDay`, `dayLabel`, `favourite`, `favouriteText`, `spoken`, `stackedForecast`) |
| `ui/redesign/CompactMatchRow.kt` | `CompactMatchRow`, `DayHeader`, `CompactTopBar`, `MatchDensityStore` |
| `ui/redesign/MatchesScreen.kt` | picks Compact or Comfortable; sticky headers |
| `ui/settings/DensitySection.kt` | the Settings choice |
| `ui/redesign/Rd.kt` | `StackedBar` got an optional `barHeight` |
| `test/.../v2/MatchDensityTest.kt` | 9 tests: default and fallback, persistence through a fake store, grouping by local day (time zones, sort, unreadable dates last), day labels, favourite and ties, spoken sentence, large-text rule, wording |

## Not changed

v1.3 scan code, My model (numbers stay on the phone and are never sent), server calls, image hosts, themes and tokens, match detail.

## Fix 17 Nov (evening): rows showed only the forecast

Owner screenshot on the S22 Ultra: each row showed only `Home 58% ▾` and a bar across the full width; no time, teams or badges.

**Root cause.** In the row, the left part (time and teams) used `weight(1f)` and the forecast cell was a plain child. A Row measures unweighted children first, giving them all the remaining width. The cell held `StackedBar`, which is `fillMaxWidth()`, so the cell took the whole row and the weighted team column was left with 0 dp. The cell had only a minimum width (`widthIn(min = 96.dp)`), not a fixed one. Not a colour problem. The first CI build compiled fine because nothing in the unit tests measures layout.

**Fix.**
- The forecast cell is now `width(104.dp)` (`MatchRowText.FORECAST_CELL_DP`) and contains no bar, so it cannot grow. The team column takes the rest (at least 100 dp on a 360 dp phone: 360 - 24 - 16 - 44 - 10 - 104 = 162 dp), names ellipsize to one line (two at large text).
- The summary names the favourite: `Arsenal` over `52%` (or `Draw`), not `Home 58%`. The unlabelled bar is gone from the row; the three percentages and both forecasts, labelled `Shared forecast` and `My model`, are in the opened row. TalkBack: `Arsenal v Chelsea, kickoff 15:00, Shared forecast: Arsenal to win, 52 percent`.
- The `Tournament: Europe` line is gone from the list. The active tournament now shows as `Active tournament: Europe` at the top of the filter menu.

**Tests.** `rowAlwaysCarriesTimeAndBothTeams` (the row text builder always has time, home and away, with or without a forecast, for home, draw and away favourites), `teamColumnKeepsRoomOnNarrowPhones` (width rule at 320 to 450 dp). Limitation: a screenshot test (Paparazzi or Robolectric) would need new dependencies and layout rendering that CI does not have; the app has none today, and I did not add them. So the layout itself is still checked only by reading and on the phone.

## Opened row made compact (17 Nov, owner feedback)

Owner screenshot: the opened row (competition line, `Shared forecast same for everyone` with info icon, a full-width bar, three labelled percentages, the sentence `My model does not cover this competition.` and a full-width `Open match` pill, all on a rounded card) used far too much of the screen.

**Height, before** (default font, My model not covering the match, as in the screenshot): outer padding 4 + 4, card padding 14 + 14, competition line 16, `Shared forecast` block 54 (title 17 + gap 6 + bar 8 + gap 6 + percentages 17), My model sentence 16, `Open match` pill 48, three gaps of 10 = 30: **about 200 dp**, which is about 3 compact rows (65 dp). With a My model forecast it is 54 dp bigger: about 238 dp.

**Height, after:** padding 2 + 4, competition caption row 28 (info icon 32 dp inside it), column labels 14, `Shared` line 22, `My model` line 22 (the `Open match ›` text button sits to the right of these three lines, 48 dp tall, so it adds nothing): **about 92 dp**, one row and a half, and the same height whether or not My model has numbers. About 108 dp less (54 percent) for the common case. All estimates from layout arithmetic, not measured.

What changed: the card (rounded 14 dp, 14 dp padding) is now a square-cornered tinted band (`card` colour, same 1 dp divider below); the bar is gone (three numbers carry the information); `Home / Draw / Away` are printed once as column labels; the sub-label `same for everyone` and the `Open match` pill were dropped (info icon opens the help sheet; `Open match ›` is a text button); My model without numbers is a short muted `n/a` (full C27 sentence kept for TalkBack, detail and help). Open and close are animated lightly (150 ms expand plus fade, 120 ms shrink); one row is open at a time. At font scale 1.3 or more the `Open match ›` button moves under the three lines, labels may wrap, and no height is fixed (`heightIn(min)`), so 200% text grows instead of clipping.

Sorting, the Sort pill and the flat list are in `SORTING.md`. Code: `v2/ExpandedStrip.kt` (strip wording, My model states), `ui/redesign/CompactMatchRow.kt` (`ExpandedStripView`). Tests: `MatchSortTest` (strip text for all My model states, spoken sentence).


## Odds line and the Sort / filter line (17 Nov, branch `v2/p1-mobile-odds`)

- The opened strip gains one line, `Odds  1.85  3.60  4.20`, in the same Home / Draw / Away columns, plus a small age line (`2 h ago`): about 22 dp + 14 dp, so the opened row is about 128 dp (was about 92 dp) when there is a quote; `Odds  No quote yet` (22 dp) when not. Estimates from layout arithmetic. See `ODDS_FINDING.md`.
- The `Sort / filter` control and its chips sit on one 48 dp line under the title bar on phones. See `SORTING.md`.


## Two small buttons in the title row (17 Nov, branch `v2/p1-mobile-sortfilter`)

The single `Sort / filter` button had been moved to its own 48 dp line under the title (and a chip line appeared when something was active). Now `Sort` and `Filter` sit in the title row next to the account circle; the old day-filter pill moved into the Filter sheet; no chip line. Details: `SORTING.md`.

Estimate (layout arithmetic, S22 Ultra about 412 x 883 dp, app area about 755 dp, default font, 65 dp rows, not measured):

| | Before (previous build) | After |
| --- | --- | --- |
| Top of screen | title bar 56 + Sort / filter line 48 + sticky day header 36 = 140 dp | title bar 56 + sticky day header 36 = 92 dp |
| Matches visible | (755 - 140) / 65 = 9.5, about 9 | (755 - 92) / 65 = 10.2, about 10 (the +48 dp is the extra row) |
| 360 x 780 dp (app area about 656) | (656 - 140) / 65 = 7.9, about 7 | (656 - 92) / 65 = 8.7, about 8 |

At font scale 1.15 and above, or under 360 dp, the two buttons wrap to a second row (48 dp), so the old cost returns only there. While an outcome is ranked the flat list has one 44 dp sticky line instead of day headers (unchanged).


## Tips and competition headers (18 Nov, branch `v2/p1-mobile-tips`)

Two additions above and inside the list. Estimates by layout arithmetic (S22 Ultra, app area about 755 dp, 65 dp rows), not measured on a device:

| State | Fixed top (title 56 + sections) | Rows visible |
| --- | --- | --- |
| Before (day header 36) | 92 dp | 10.2 |
| Grouped (day header + one competition header 36) | 128 dp | 9.6 |
| Grouped + Tips collapsed (52 dp) | 180 dp | 8.8 |
| Grouped + Tips open (120 dp) | 248 dp | 7.8 |

Tips scroll away with the list (first list item, not sticky). Competition header: 28 dp plus 8 dp spacing, scrolls with the content; the day header stays sticky. `Group by competition` off gives the earlier density. Details: `TIPS.md`, `GROUPING.md`.
