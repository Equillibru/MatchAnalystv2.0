# Sorting and filtering the Matches list (17 Nov 2026)

Branch `v2/p1-mobile-sortfilter` (from origin/main 3ab5bbd). History: first version "Sort" menu, then one "Sort / filter" sheet, now (owner feedback on the S22 Ultra) **two separate buttons**. Owner: "There should be two buttons: sort and filter. Filter can have the current option, sort should allow users to arrange the matches by ascending/descending order", for example filter by My model, then sort descending by 1, X or 2, and the same for 1X, X2, 12.

## What the user sees

Title row: `Matches`, **`Sort`**, **`Filter`**, account circle. Nothing under the title bar (the extra 48 dp line and the chip line are gone). Only below 360 dp wide or at font scale 1.15 and up do the two buttons wrap to a second row (`MatchSortLogic.buttonsOnSecondRow`).

| Button | Default | Active (grey turns green, short label) |
| --- | --- | --- |
| Sort | `Sort` | `Sort: 1 ↓` (highest first), `Sort: X2 ↑` (lowest first), `Sort: O2.5 ↓`, `U2.5`, `BTTS` |
| Filter | `Filter` | `Filter: My model` (that alone), otherwise `Filter: 2` (number of choices: My model source, covered switch, minimum chance) |

### Sort sheet (HOW to arrange)

- Header `Ranking by: My model` (or `Shared forecast`) with a one-tap button `Use Shared forecast` / `Use My model`. It flips the same source setting as Filter, so the owner flow works in two steps and the source can be changed without leaving Sort.
- `Rank by`: `Kickoff time` (default, no number) · `1 · Home win` · `X · Draw` · `2 · Away win` · `1X · Home or draw` · `X2 · Draw or away` · `12 · Home or away` · `Over 2.5 goals` · `Under 2.5 goals` · `Both teams to score`. ("Strongest favourite" was removed; old saved value keeps the other choices and ranks by kickoff.)
- `Order` (only with an outcome): `Highest first` (descending, default) · `Lowest first` (ascending).
- Main button `Show 12 matches` (count is live, closes the sheet), `Reset` (kickoff time, highest first; the Filter choices stay).

### Filter sheet (WHAT to show)

- `When`: `Today` · `Tomorrow` · `Weekend` · `All leagues` (as before, moved here from the title-bar menu; the line `Active tournament: ...` is kept).
- `Forecast source`: `Shared forecast` · `My model`, with the note `Shared is the same for everyone. My model is calculated on this phone.`
- Switch `Only matches My model covers` (`Hides matches My model has no number for.`). With it on, matches without a My model forecast are excluded, never invented.
- `Minimum chance: 1 · Home win` with `Any` · `40%` · `50%` · `60%` · `70%`, shown only when Sort ranks an outcome (otherwise `To set a minimum chance, first choose what to rank by in Sort.`). Uses the chosen source. A match without that number is left out.
- `Reset` (Shared, switch off, no minimum, day back to its default; the Sort choice stays), `Show N matches`.

### List

With an outcome ranked the list is flat (no day headers) under one sticky line `1 · Home win, My model  ·  12 matches` with `Kickoff order` (removes the outcome). Each row keeps the 104 dp right cell, tiny label over the percentage (`1` over `62%`, `X`, `2`, `1X`, `X2`, `12`, `Over 2.5`, `Under 2.5`, `Both score`; green Shared, blue My model), and date plus time (`Sat 21 Nov` over `15:00`) on the left, both team names always visible. Sorted by kickoff: day headers as before. Tapping the cell still opens the strip with both forecasts and the odds.

## Rules

| Question | Decision |
| --- | --- |
| Numbers compared | Whole percentages as displayed, for ordering and for the minimum |
| Ties | Earlier kickoff, then match id; unreadable dates last |
| Missing number | Goes last (kickoff order) when no minimum; left out with a minimum; left out when `Only matches My model covers` is on and My model has no forecast. Cell text `My model n/a` (`loading`, `catching up`) or `No number`. Never converted from the other forecast |
| Source of numbers | Shared: server `match_result`, `double_chance`, `total_goals.2.5`, `btts.yes`; Shared double chance and under are not derived on the phone. My model: `MlProbs` (1X, X2, 12 are sums, Under is the complement) |
| Order of work | Day filter, covered switch, minimum, then order |
| Persistence | Phone only (`ui_sort`, key `match_sort`): `SOURCE:MARKET:ORDER:MIN:COVERED`, unchanged format, so earlier saves (including first-version `KICKOFF` / `SHARED:HOME`) load. Unknown or damaged value falls back to the default (an odd percentage or order falls back for that field only); `FAVOURITE` becomes kickoff ranking with the other fields kept. Sort and Filter parts live in the one value; each Reset clears only its part |
| Privacy and network | Re-ordering and narrowing of the loaded list only. My model numbers never leave the phone; no tap makes a request |
| Empty | `No match fits these choices. Tap Reset to see all matches.`; while My model works: `My model is still getting ready on this phone. Matches will appear when it is done.` |
| Comfortable cards | Same two buttons in the chip row; card time reads `Sat 21 Nov, 15:00` while ranked |

## Layout

- Pills: 48 dp tall, 13 sp, one line, horizontal padding 12 dp. At 360 dp: 320 - title 88 - avatar 44 - gaps 18 = about 170 dp for both pills; the longest active labels (`Sort: O2.5 ↓`, `Filter: My model`) can exceed that, in which case the title ellipsizes before anything is cut. Not measured on a device.
- Forecast cell 104 dp fixed; team column at 360 dp is 142 dp in the flat list (test: `teamColumnKeepsRoomOnNarrowPhones`, `flatRowTextStillHasDateTimeAndBothTeams`).
- Sheet chips wrap and are at least 48 dp tall, the sheet scrolls: 200% font wraps, not clips.

## Code

`v2/MatchSort.kt` (pure: `SortSource`, `SortMarket`, `SortOrder`, `MinPercent`, `MatchSort`, `MatchSortPref`, `MatchSortLogic.apply/valueFor/sortLabel/filterLabel/rankingBy/flipSource/resetSort/resetFilter/...`), `ui/redesign/SortFilterSheet.kt` (`SortSheet`, `FilterSheet`), `ui/redesign/CompactMatchRow.kt` (`CompactTopBar`, `SortFilterButtons`, `TopButton`, `SortedHeader`, `MatchSortStore`, right cell), `ui/redesign/MatchesScreen.kt` (wiring). Tests: `MatchSortTest` (every market ascending and descending for both sources, owner flow, ties and missing numbers, minimum, covered switch, persistence and migration, button and sheet wording, resets, banned words, row always has time and teams).


## Filter sheet: Group by competition (18 Nov)

The Filter sheet gains one switch, `Group by competition` (default on), under `Only matches My model covers`. On, with the list sorted by kickoff time, each day shows
competition headers in the owner's order (`GROUPING.md`). It does nothing while a forecast sort ranks the list (the list is flat, and the
competition is in the opened row, as before); the sheet says so. Stored separately on this phone (`ui_group`), so the five-field Sort value
and its tests are unchanged, and `Reset` in the Filter sheet does not touch it. `Show N matches` counts are unaffected (grouping does not hide matches).
The Tips section above the list is independent of Sort and Filter except that it follows the chosen day (`TIPS.md`).
