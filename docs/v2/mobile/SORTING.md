# Sorting the Matches list by forecast (17 Nov 2026)

Branch `v2/p1-mobile-sort`. Owner request: sort the matches by forecast percentage, for the Shared forecast and for My model.

## What the user sees

- A `Sort` pill next to the filter pill (second line of the bar at large text or on a narrow screen, see Layout). Menu: `Kickoff time (default)`; then under the caption `Shared forecast` and under `My model` four choices each: `Strongest favourite`, `Home win`, `Draw`, `Away win`. The chosen entry has a tick.
- Active sort: the pill turns green and reads `Sort: Shared` or `Sort: My model`.
- The list becomes flat (no day headers). One sticky line stays on top: `Strongest favourite, My model  ·  12 matches` and the button `Kickoff order` (one tap back; the menu's first entry does the same).
- Each row keeps the date and time: `Sat 21 Nov` over `15:00`. The right-hand cell shows the number that was ranked: the team name (or `Draw`) over its percentage, green for Shared, blue for My model. Tapping it still opens the strip with both forecasts.
- A match without a My model number goes to the end of the list. Its cell reads `My model n/a` (or `My model loading` / `My model catching up` while the phone is working). Nothing is ever estimated.

## Decisions and reasons

| Question | Decision | Why |
| --- | --- | --- |
| What does "sort by forecast" rank? | The **strongest favourite**: the largest of home, draw, away, descending | One idea a non-technical user gets at once: "matches where someone is clearly ahead come first". It matches the number the row already prints on the right |
| Can the user pick an outcome? | Yes: `Home win`, `Draw`, `Away win` as extra menu entries, same wording as match detail | "Where is the home side strongest?" is a natural question and costs no extra screen: the menu has 9 entries in two labelled groups. Not offered: Over 2.5 and Both teams to score. The row does not show those numbers, so a sorted list would be unexplained; they can be added later with the cell showing the ranked number |
| Compare exact decimals or displayed percentages? | Whole percentages as displayed | Two rows that both read `50%` must not be ordered by a hidden 50.4 vs 49.6, which looks like a bug |
| Ties | Earlier kickoff first, then match id | Predictable and stable. Same tie order as the row summary for the favourite (Home, Draw, Away) |
| Missing numbers | Always at the end, in kickoff order; never invented, never converted from the other forecast | A Shared number must not stand in for My model |
| Shared sort, match with no forecast | End of the list, cell `No forecast` | Same rule |
| Day headers | Replaced by one sorted-by line with the way back | A day header over a score-ordered list would repeat and mislead |
| Filter | Sort works inside the current filter (the filter is applied first, then the sort) | As asked |
| Persistence | Remembered on this phone (SharedPreferences `ui_sort`, key `match_sort`, values `KICKOFF` or `SHARED:HOME`); unknown or damaged value falls back to Kickoff | Same pattern as Compact / Comfortable |
| Privacy and network | Pure re-ordering of the list already loaded. My model numbers are read from the on-phone results and never leave the phone. Changing the sort triggers no request and no refresh | Constraint from the owner |
| Comfortable cards | Same sort and pill (in the chip row); the card time reads `Sat 21 Nov, 15:00` while a sort is on | Setting should not change what sort does |

## Layout

- Bar at default text, 412 dp, default sort: title, `Sort`, filter pill, avatar in one row. With a forecast sort on, `Sort: My model` is long, so the pill moves to a second row under the title (rule `MatchSortLogic.sortOnSecondLine`: font scale 1.15 or more, width under 360 dp, or sort active and width under 440 dp). The jump is 48 dp and only while sorted.
- The forecast cell stays 104 dp wide. The flat list's left column is 68 dp (44 dp in kickoff order): team column at 360 dp = 360 - 24 - 16 - 68 - 10 - 104 = 138 dp, above the 100 dp minimum (tested).

## Code

`v2/MatchSort.kt` (pure: `MatchSort`, `MatchSortPref`, `MatchSortLogic.sort`, `value`, wording), `ui/redesign/CompactMatchRow.kt` (`SortPill`, `SortedHeader`, `MatchSortStore`), `ui/redesign/MatchesScreen.kt` (wiring). Tests: `MatchSortTest`.
