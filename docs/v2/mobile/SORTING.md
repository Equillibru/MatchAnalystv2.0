# Sorting and filtering the Matches list by forecast (17 Nov 2026)

Branch `v2/p1-mobile-odds` (first version `v2/p1-mobile-sort`). Owner requests: sort the matches by forecast percentage for the Shared forecast and for My model (first version); then "I can't filter by all options, my model being one of them": every forecast market usable for sorting **and** filtering, for both forecasts, plus a "My model covers this match" filter and a minimum-chance filter (this version).

## What the user sees

One control, **`Sort / filter`**, opens one bottom sheet. Nothing else about sorting is on the screen.

| Sheet section | Choices | Notes |
| --- | --- | --- |
| Source | `Shared forecast` · `My model` | Which forecast the market numbers come from |
| Market | `Kickoff time` (no number ranked, the default) · `Strongest favourite` · `Home win` · `Draw` · `Away win` · `Home or draw (1X)` · `Draw or away (X2)` · `Home or away (12)` · `Over 2.5 goals` · `Under 2.5 goals` · `Both teams to score` | Chips that wrap. 2.5 is the only goal line the app offers (the match detail has only Over 2.5, and My model computes only the 2.5 line), so no other lines are listed |
| Order (only with a market) | `High to low` (default) · `Low to high` | |
| Minimum chance (only with a market) | `Any` · `40%` · `50%` · `60%` · `70%` | "At least this chance", for the chosen market and source |
| Switch | `Only matches My model covers` | Keeps only matches that have a My model forecast, whatever the source |
| Bottom | `Reset` (top right) and the main button `Show 12 matches` | The count is live: it is what the choices leave inside the day filter. Every tap applies at once and is saved; the button only closes the sheet |

Under the title bar, one compact line: the `Sort / filter` button (grey; green with the number of choices when something is chosen), the active choices as removable chips (`My model: Over 2.5 goals`, `Low to high` only when reversed, `At least 60%`, `My model covers it`; tap a chip to remove just that choice), and one `Reset`. On a phone the button sits on this line, because its label is long (rule `MatchSortLogic.sortOnSecondLine`: true below 440 dp, at font scale 1.15 or more, or when something is active). Wider than 440 dp with nothing chosen it stays in the title row and the line is absent.

With a market chosen the list becomes flat (no day headers) with one sticky line `Over 2.5 goals, My model, at least 60%  ·  12 matches` and the button `Kickoff order` (removes the market, keeps the switch). Each row keeps `Sat 21 Nov` over `15:00`; the right cell shows a tiny label over the percentage: `Over 2.5` over `61%`, `Arsenal` over `58%`, `Home or draw` over `80%`, `Both score` over `55%`. Green for Shared, blue for My model. Tapping the cell still opens the strip with both forecasts and the odds. With only the switch on, the list stays day by day and rows look as before.

## Rules

| Question | Decision | Why |
| --- | --- | --- |
| Compare exact decimals or displayed percentages? | Whole percentages as displayed, for ordering **and** for the minimum | A match showing `50%` must pass "at least 50%" and two rows showing `50%` must not be ordered by a hidden 50.4 vs 49.6 |
| Ties | Earlier kickoff first, then match id; unreadable dates last | Predictable and stable. Strongest favourite keeps the order Home, Draw, Away on equal numbers |
| Missing number (no My model forecast, or a Shared row without that market) | Goes last in kickoff order when the minimum is `Any`; **left out** when a minimum is set; left out when the switch is on and My model has no forecast. Cell text `My model n/a` (`loading`, `catching up` while the phone works) or `No number` | A number that does not exist cannot be at least 50%. Never invented, never converted from the other forecast |
| Where do the markets come from? | Shared: the server forecast's own `double_chance`, `total_goals.2.5` (`over`, `under`), `btts.yes`, `match_result`. My model: `MlProbs` (home, draw, away, over 2.5, both score; double chance and under are exact sums and complements of the same model) | Shared double chance and under are **not** derived from 1X2 on the phone: if the server row lacks them they are missing |
| Only covered, no market | Still a filter, list stays in kickoff order by day | Lets the user see just the matches My model has an opinion on |
| Minimum without a market | Not available (the section is hidden; saved value cleared) | Needs a market and a source to mean anything |
| Removing the market chip | Also drops order and minimum (they mean nothing without it); the switch stays | One tap undoes what was added last |
| Filter order | Day filter first, then the switch, then the minimum, then the order | The sheet's count equals the list |
| Persistence | Phone only (`ui_sort`, key `match_sort`): `SOURCE:MARKET:ORDER:MIN:COVERED`, e.g. `MY_MODEL:OVER25:LOW_FIRST:60:1`; default `SHARED:NONE:HIGH_FIRST:0:0`. First-version values (`KICKOFF`, `SHARED:HOME`) still load; unknown or damaged value falls back to the default (an odd percentage or order falls back for that field only) | Same seam as Compact / Comfortable |
| Privacy and network | Pure re-ordering and narrowing of the list already loaded. My model numbers are read from the on-phone results and never leave the phone; no request is made by any tap | Constraint from the owner |
| My model still loading, switch on | The empty list says `My model is still getting ready on this phone. Matches will appear when it is done.`; once ready the list fills | Honest, not "nothing fits" |
| Nothing fits | `No match fits these choices. Tap Reset to see all matches.` | |
| Comfortable cards | Same sheet and chips (pill in the chip row, active line below); card time reads `Sat 21 Nov, 15:00` while a market is ranked | The setting should not change what sort does |

## Layout

- Title row: title, day filter, avatar. Second line (48 dp) on phones: the `Sort / filter` button and chips (scroll sideways when many) and `Reset`. This costs one 48 dp line on a typical phone; before this change the default list had none. The line is the owner's "one compact line under the title bar".
- The forecast cell stays 104 dp wide (fixed); its small label is one line, ellipsised: the longest (`Home or draw`, `Draw or away`, `Home or away`) fit. The flat list's left column is 64 dp (44 dp in kickoff order): team column at 360 dp = 360 - 24 - 16 - 64 - 10 - 104 = 142 dp, above the 100 dp minimum (tested).
- Sheet chips grow with the text and are 48 dp or more tall, so at 200% font scale they wrap and are not clipped; the sheet scrolls.

## Code

`v2/MatchSort.kt` (pure: `SortSource`, `SortMarket`, `SortOrder`, `MinPercent`, `MatchSort`, `MatchSortPref`, `MatchSortLogic.apply/value/activeChips/remove/describe/...`), `ui/redesign/SortFilterSheet.kt` (the sheet), `ui/redesign/CompactMatchRow.kt` (`SortFilterPill`, `SortFilterLine`, `SortedHeader`, `MatchSortStore`, the right cell), `ui/redesign/MatchesScreen.kt` (wiring). Tests: `MatchSortTest` (comparators, minimum, covered switch, missing numbers, chips and Reset, persistence, wording).
