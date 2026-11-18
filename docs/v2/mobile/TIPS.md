# Tips of the day (18 Nov 2026)

Owner request: at the top of the Matches screen, a collapsible `Tips of the day` section with the AI model's picks.

## The rule (owner)

A pick qualifies only if the **bookmaker quote stored for it is at least 1.35**. Allowed pick types: match winner (`1`, `2`) or double
chance (`1X`, `X2`, `12`). A draw alone (`X`) is not a pick. Nothing is invented: an outcome with no stored quote, or no probability from
the chosen source, is skipped.

For each match of the tips day that has not started: take every allowed outcome with a stored quote >= 1.35, keep the one with the
**highest model probability**; rank the matches by that probability, highest first; show the top **5**.

## Decisions on points the request left open

| Question | Decision |
| --- | --- |
| Is 1.35 inclusive? | Yes. The quote is compared as shown, rounded to two decimals (`1.349` shows `1.35` and counts; `1.344` does not) |
| Per-match tie (same whole percent) | Higher quote, then the order 1, 2, 1X, X2, 12 |
| Ranking tie between matches | Same whole percent: earlier kickoff, then higher quote, then lower fixture id. Ranking uses the whole percent printed on the card, so the order always agrees with what a person reads |
| Which day | The Filter day: Tomorrow = tomorrow, Weekend = the first Saturday or Sunday with a match left; Today and All leagues = today when a match is still to be played today, otherwise the next day with a match. The section heading names the day (`Tips of the day · Today`, `· Sat 21 Nov`) |
| Started matches | Excluded: kickoff must be strictly after now. The list re-checks every minute while the screen is open |
| Source | `Source: Auto` (default): My model where it covers the match, else Shared (per match; the card says `My model` or `Shared`). The chip cycles Auto, My model, Shared; the last two force one source (a match it has no numbers for is not tipped). Saved on this phone (`ui_tips`). Chosen as a three-way chip because "My model where it covers, else Shared" and "force one source" are three different behaviours |
| Shared double chance | The server's `double_chance` numbers only; never derived on the phone (same rule as Sort). If the server has none, 1X, X2, 12 cannot be tipped from Shared. My model sums its own numbers (as in Sort) |
| No tips | Card `No tips today` (or `tomorrow`, or `for Sat 21 Nov`) with one reason from what the phone holds: `No matches left to play.`, `No bookmaker quotes are stored for these matches yet.`, `No outcome has a quote of 1.35 or more.`, `My model has no numbers for these matches. Try Source: Auto.` |
| Info icon | Dialog `How tips are chosen`: the rule in plain words, Auto source, "estimates and often wrong", "not betting advice", "all money in this app is virtual" |
| Tapping a card | Opens match detail; the tapped outcome's tile is outlined (`TipFocus`) and its market section is opened |

## Card (220 dp wide, about 68 dp tall, scrolls sideways)

Line 1: kickoff, both badges (16 dp), names (muted, wraps to two lines at large text). Line 2: the pick (`Arsenal to win`, `1X · Home or draw`).
Line 3: `62%  ·  1.45  ·  My model` (probability, quote, source; blue for My model, green for Shared, as everywhere). No network call:
`TipsLogic.select` runs on the matches already loaded. My model numbers never leave the phone.

## Space (layout arithmetic, S22 Ultra about 412 x 883 dp, app area about 755 dp, 65 dp rows, not measured)

Section = 4 + header 44 + cards 68 + 4 = **120 dp open (1.8 rows)**; collapsed = 4 + 44 + 4 = **52 dp (0.8 row)**. The header is the 44 dp
touch target (fold arrow, source chip, info icon); at large text the chip and icon wrap under the title. The owner asked for "about 1 to 1.5
rows collapsed": collapsed is 0.8 row, open is 1.8 rows. Decision for the owner: if open should also be at most 1.5 rows, cards can drop
line 1 to the kickoff only (about 56 dp).

## Code and tests

`v2/Tips.kt` (pure: `TipsLogic`, `TipsText`, `TipsPref`, `TipFocus`), `ui/redesign/TipsSection.kt` (`TipsSection`, `TipsStore`), wiring in
`MatchesScreen.kt`, highlight in `MatchDetailServer.kt`. Tests: `TipsTest` (threshold exactly 1.35, each pick type, draw alone, missing
quotes, highest probability, per-match and ranking tie-breaks, top 5, Auto and forced sources, Shared double chance, none qualify with each
reason, started matches excluded, next day, Tomorrow and Weekend, persistence, wording and banned words).
