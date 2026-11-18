# Matches grouped by competition (18 Nov 2026)

Owner request: inside each day, matches sit under compact competition headers, in a fixed default order. Default **on**.

## Order inside a day

| # | Competition | `display_order` |
| --- | --- | --- |
| 1 | UEFA Champions League | -3 |
| 2 | UEFA Europa League | -2 |
| 3 | UEFA Conference League | -1 |
| 4 | LaLiga | 1 |
| 5 | Premier League | 2 |
| 6 | Serie A | 3 |
| 7 | Bundesliga | 4 |
| 8 | Ligue 1 | 5 |
| 9 | Primeira Liga | 6 |
| 10 | Eredivisie | 7 |
| 11 | Belgian Pro League (Jupiler) | 8 |
| 12 | Turkish Super Lig | 9 |
| 13 | Greek Super League | 10 |
| 14 | Romanian SuperLiga | 11 |
| 15 | every other competition | 20, then **A to Z by name** |

European cups are first **only on days they are played**: a header exists only for a competition that has a match that day, and the
negative numbers put the cups above everything else (`CompetitionOrderTest.europeanCupsAreFirstOnlyOnDaysTheyArePlayed`). Inside a
competition: kickoff, then fixture id. "Others" are alphabetical (decision: easier to find than by kickoff, and stable between refreshes).

## Server number and fallback

The app reads `competitions.display_order` (smallint, ascending; Backend migration 0006) as part of the fixtures select
(`SupabaseApi.FIXTURE_SELECT_ORDERED`). **Before the migration is deployed** that column does not exist and PostgREST answers 400; the app then repeats the read without it
(and remembers, per process), so the Matches list never breaks. The same numbers are built in (`CompetitionOrder`), matched by
football-data code (`PD`, `PL`, `SA`, `BL1`, `FL1`, `PPL`, `DED`, `CL`), Odds API sport key, or normalised name (case, accents and spaces ignored; a few aliases such as `Jupiler Pro League`, `Süper Lig`). A server number, when present, wins for that competition.

## What the list looks like

Compact density only (Comfortable cards keep their flat list, as before: they have no day headers either).

- Sticky day header (unchanged) > competition header (scrolls with the content, not sticky: simplest that keeps the day header
  readable) > rows. Competition header: small flag (Unicode emoji, **no image and no new host**), name, number of matches; 28 dp
  tall plus 8 dp spacing, so **one extra competition on screen costs about 36 dp (0.55 row)**.
- Filter sheet: switch `Group by competition` (default on). Off = kickoff order within the day, as before. Saved on this phone (`ui_group`).
- With a forecast sort active the list stays flat with its sticky ranking line, and the competition is shown in the opened row (its first line, unchanged).
- The compact row is untouched: time, both teams with badges, forecast cell (regression tests `rowAlwaysCarriesTimeAndBothTeams` and friends still apply).

## Code and tests

`v2/CompetitionOrder.kt` (pure: `CompetitionOrder.orderOf/builtIn/group/byDayAndCompetition/flag`, `GroupPref`, `GroupText`),
`ui/redesign/CompactMatchRow.kt` (`CompetitionHeader`, `MatchGroupStore`), `MatchesScreen.kt`, `SortFilterSheet.kt` (switch).
`CompetitionOrderTest`: owner list order, fallback by code, key, alias and accent, server number wins, missing number falls back,
European-cup days vs ordinary days, others A to Z, kickoff order inside, blank names, counts, undated last, parser with and without
`display_order`, preference default and persistence, wording.
