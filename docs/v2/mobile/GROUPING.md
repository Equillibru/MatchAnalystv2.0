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

## Round sections and folding (20 Nov, owner feedback on the S22 screenshot)

Owner: competition sections must fold, show a match count, and show **all matches of the current round** (each row with its own date and time), not only those of the selected day.

### What the list looks like now (compact, sorted by kickoff, Group by competition on)

No day headers any more in this mode (a section spans days). One section per competition **and round**, in the order of the table above (then name, then first kickoff). Header: flag, name
(`Bundesliga`, or `Bundesliga · Round 12` when the round is known), `7 matches`, chevron. Tap = fold or open (44 dp minimum, announced as a button with state). Rows: left column
`Sat 21 Nov` over `15:00`, then both teams and the forecast cell, unchanged. Ordered by kickoff, then id. With a forecast sort the list is still flat, as before. Group by competition off = day headers, as before.

The day filter picks the sections: a section appears when at least one of its matches is on the chosen day (Today, Tomorrow, Weekend, All leagues = every section). The other filters (My model covered switch) still hide matches inside a section.

Fold state: per competition (all its sections together), saved on this phone (`ui_fold`, key `collapsed_competitions`), default all open. Filter sheet, section `Competitions` (shown only while the list is grouped): `Collapse all` and `Expand all` (they act on the competitions in the list right now, other saved choices stay).

### How a round is identified (two modes, per competition)

| Mode | When | How |
| --- | --- | --- |
| COLUMN | every loaded match of the competition has a round key | `fixtures.round` if present, else `fixtures.stage` when it contains a number ("Regular Season - 12", written by the API-Football job from `league.round`). Same key = same round, any dates |
| WINDOW (fallback, a heuristic) | at least one match of the competition has no key (column absent and stage generic such as `REGULAR_SEASON`) | the competition's loaded matches in kickoff order are cut into windows: a new window when the gap to the previous kickoff is more than 40 hours, or the window would be longer than 96 hours (4 days). Friday to Monday is one window; the next midweek round is another. A guess: a rescheduled match far from its round sits in its own window |

**Current status (20 Nov):** the database has no `round` column (`docs/v2/backend/ROUND_REQUEST.md`), so the app asks for it, gets 400, and runs the fallback. Competitions whose fixtures all carry a numbered `stage` (API-Football created) already run in COLUMN mode through `stage`.
The request file says what Backend and Model have to add. The app limit of loaded fixtures is now 150 (was 60) so a round is not cut off after a few days. Only upcoming matches are loaded, so matches of the round already played are not listed.

### Code and tests

`v2/Rounds.kt` (`Rounds.sections/partition/keyOf/label`, `FoldPref`, `FoldText`), `v2/SupabaseApi.kt` (`OptionalColumns`, `fixtureSelect`, `round` parsed), `ui/redesign/CompactMatchRow.kt` (`CompetitionHeader`, `CompetitionFoldStore`, row `withDate`),
`MatchesScreen.kt`, `SortFilterSheet.kt`. `RoundsTest`: window mode (whole matchday on any day, midweek apart, 4-day cap), column mode, stage as key, mixed falls back, order, hidden matches, fold persistence and Collapse/Expand all, select retries (400 for round, for display_order, for both, other errors not swallowed), parser.

