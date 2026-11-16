# Pilot data plan (phase 1, round 2)

Model and Data agent, 16 Nov 2026. Branch `v2/p1-model-pilot-plan`. Scope: what the three free sources can supply
for the 22 PRD competitions, a monthly request budget, and what the owner must check with one live run.

Evidence tags: **[code]** = v1.3 source, file and line; **[notes]** = `NOTES_DATA.md` (a lead, not a fact);
**[docs 16 Nov]** = provider page fetched on 16 Nov 2026 (URL given); **[seed]** = shipped model seed;
**[unverified]** = needs a live call. No provider key was used and no provider API was called.

## 0. Sources fetched on 16 Nov 2026

| Page | What it settled |
| --- | --- |
| https://the-odds-api.com/liveapi/guides/v4/ | Cost per call: odds = 1 credit per market per region; scores = 1 credit, 2 when `daysFrom` is set; per-event odds = 1 credit per unique market returned per region; **sports and events endpoints are free**. Regions are `us, us2, uk, au, eu`; "every group of 10 bookmakers counts as one region" (when `bookmakers` is used). The page does **not** state the free monthly credits, the rate limit, which markets are "featured", whether `btts` or `double_chance` exist, or whether soccer scores include extra time. |
| https://the-odds-api.com/sports-odds-data/sports-apis.html | 68 soccer keys. Present: `soccer_epl`, `soccer_efl_champ`, `soccer_spain_la_liga`, `soccer_italy_serie_a`, `soccer_germany_bundesliga`, `soccer_france_ligue_one`, `soccer_portugal_primeira_liga`, `soccer_netherlands_eredivisie`, `soccer_belgium_first_div`, `soccer_turkey_super_league`, `soccer_greece_super_league`, `soccer_denmark_superliga`, `soccer_sweden_allsvenskan`, `soccer_norway_eliteserien`, the three UEFA club keys, `soccer_uefa_nations_league`, `soccer_fifa_world_cup_qualifiers_europe`, `soccer_africa_cup_of_nations`. **Absent: Romania, and any Africa Cup of Nations qualifiers key.** The page says nothing about the free credit allowance. |
| https://www.football-data.org/pricing | Free plan: 10 calls a minute, 12 competitions, fixtures and tables; "scores are included but delayed" (delay not stated). Odds are **not** included (a EUR 15 add-on). |
| https://www.football-data.org/coverage | Free competitions: Champions League, Primeira Liga, Premier League, Eredivisie, Bundesliga, Ligue 1, Serie A, La Liga, **Championship**, Brazil Serie A, World Cup, European Championship. Codes are not listed on the page. |

The 500 credits a month are therefore still a v1.3 figure ([code] `OddsApiClient.kt:521` `MONTHLY_CREDITS = 500`), not a number
the provider's pages confirmed to me. API-Football: the free plan is 100 requests a day and refuses the current season
([notes] NOTES_DATA "Contract gaps" 3, and the error text quoted in `ApiFootballClient.kt:615`, "try from 2022 to 2024").
I did not re-check that on the provider's site (the documentation page is not fetchable, see NOTES_DATA).

## 1. The 22 competitions

Source roles in the pilot:

- **Fixtures**: football-data.org (FD) where it covers the competition (one call per competition returns fixtures and, once played, scores);
  otherwise The Odds API `/events` (free, no credits, **only matches that already have odds posted**, [notes] "Coverage horizon").
- **Odds**: The Odds API only (`h2h` and `totals`, region `eu`). FD free has no odds; API-Football free cannot see the current season.
- **Final scores for settlement**: FD where it covers the competition (free); otherwise The Odds API `/scores?daysFrom=3` (2 credits per call, one call serves a whole sport).
- **API-Football**: not used for fixtures, odds or results in the pilot (current season refused). Possible use: history for 2022 to 2024 to
  back-fill ratings (section 5), unverified.
- Odds-API keys in the table are from the 16 Nov page above. v1.3 only knows 15 of the 22 (`Competitions.kt:22-57`);
  Championship, Denmark, Sweden, Norway, World Cup qualifiers and the Africa Cup have **no entry in v1.3** (rows marked "new").
- FD codes in the table (PL, PD, SA, BL1, FL1, PPL, DED, CL) are from `Competitions.kt`; ELC is [unverified] (from memory; the coverage page lists the Championship without codes).

| # | Competition | Fixtures | Pre-match odds (markets) | Final score | Seed ratings | Verdict |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | England, Premier League | FD `PL` [code `Competitions.kt:31`; FD free list, docs 16 Nov] | Odds API `soccer_epl` [code :31; docs 16 Nov]: h2h, totals | FD (delayed, amount unverified) | `E0` [seed] | **IN** |
| 2 | France, Ligue 1 | FD `FL1` [code :39] | `soccer_france_ligue_one` [code :39; docs]: h2h, totals | FD | `F1` [seed] | **IN** |
| 3 | Germany, Bundesliga | FD `BL1` [code :37] | `soccer_germany_bundesliga` [code :37; docs] | FD | `D1` [seed] | **IN** |
| 4 | Italy, Serie A | FD `SA` [code :35] | `soccer_italy_serie_a` [code :35; docs] | FD | `I1` [seed] | **IN** |
| 5 | Spain, La Liga | FD `PD` [code :33] | `soccer_spain_la_liga` [code :33; docs] | FD | `SP1` [seed] | **IN** |
| 6 | Portugal, Primeira Liga | FD `PPL` [code :41] | `soccer_portugal_primeira_liga` [code :41; docs] | FD | `P1` [seed] | **IN** |
| 7 | Belgium, Pro League | Odds API `/events` (FD does not cover it [notes]; FD free list, docs 16 Nov) | `soccer_belgium_first_div` [code :45; docs] | Odds API scores, 2 credits a call | `B1` [seed] | **IN with limits**: only matches with posted odds are listed; results cost credits; no crest source |
| 8 | Netherlands, Eredivisie | FD `DED` [code :43] | `soccer_netherlands_eredivisie` [code :43; docs] | FD | `N1` [seed] | **IN** |
| 9 | Romania, SuperLiga | **None**: not on FD free, not on the Odds API list (docs 16 Nov; [code] `Competitions.kt:48-50` `oddsSport = null`), API-Football refuses the season | **None** | **None** | `RO1` [seed], training data ends 2024-12 [notes in MODEL_REVIEW] | **OUT** |
| 10 | Turkey, Super Lig | Odds API `/events` | `soccer_turkey_super_league` [code :51; docs] | Odds API scores | `T1` [seed] | **IN with limits** (same limits as Belgium) |
| 11 | Greece, Super League | Odds API `/events` | `soccer_greece_super_league` [code :54; docs] | Odds API scores | `G1` [seed]; history gap 2022-07 to 2024-11 [MODEL_REVIEW] | **IN with limits** (as Belgium, plus weak ratings) |
| 12 | Denmark, Superliga | Odds API `/events` (new) | `soccer_denmark_superliga` [docs 16 Nov] | Odds API scores | `DEN` [seed] | **IN with limits** (as Belgium) |
| 13 | Sweden, Allsvenskan | Odds API `/events` (new) | `soccer_sweden_allsvenskan` [docs] | Odds API scores | `SWE` [seed] | **IN with limits**: season-dependent (spring to autumn); few or no fixtures in winter, [unverified] for Nov |
| 14 | Norway, Eliteserien | Odds API `/events` (new) | `soccer_norway_eliteserien` [docs] | Odds API scores | `NOR` [seed] | **IN with limits**: as Sweden |
| 15 | England, Championship | FD `ELC` [unverified code; competition is on the FD free list, docs 16 Nov] | `soccer_efl_champ` [docs 16 Nov] (new) | FD | **None** (no code or pool in the seed [MODEL_REVIEW a]) | **IN with limits**: no model until ratings exist; shown market-only (design doc 3.4) |
| 16 | Champions League | FD `CL` [code :23; FD free list] | `soccer_uefa_champs_league` [code :23; docs] | FD (`regularTime` is used when a match goes to extra time: `FootballDataOrgClient.kt:211-216`) | `UCL` [seed] | **IN** |
| 17 | Europa League | Odds API `/events` (FD does not cover it [notes]) | `soccer_uefa_europa_league` [code :25; docs] | Odds API scores | `UEL` [seed] | **IN with limits**: knockout rounds could settle on a score that includes extra time ([notes] "Extra time", unverified) |
| 18 | Conference League | Odds API `/events` | `soccer_uefa_europa_conference_league` [code :27; docs] | Odds API scores | `UECL` [seed] | **IN with limits**: as Europa League |
| 19 | Nations League | Odds API `/events`; matches only appear once odds are posted | `soccer_uefa_nations_league` [code :29; docs] | Odds API scores | `INT_NL` [seed] | **IN with limits**: extra-time risk in finals; two-leg playoffs |
| 20 | World Cup qualifiers | Odds API `/events`, **Europe only** | `soccer_fifa_world_cup_qualifiers_europe` [docs 16 Nov] (new) | Odds API scores | `INT_Q` [seed]; mapping must be added | **IN with limits, dormant**: no European qualifying matches are expected in Nov 2026 [unverified: needs a live /events call]; other confederations are OUT (no key) |
| 21 | Africa Cup of Nations (finals) | None until the tournament is listed | `soccer_africa_cup_of_nations` [docs 16 Nov] exists | Odds API scores | No code or alias; would fall to `UNK`, could map to `INT_T` [MODEL_REVIEW a] | **OUT** for the pilot (no fixtures expected in the pilot window, [unverified]); revisit when the key lists events |
| 22 | Africa Cup of Nations qualifiers | None | No Odds API key (not in the 16 Nov list) | None | None | **OUT** |

**Count: 8 IN** (rows 1-6, 8, 16), **11 IN with limits** (rows 7, 10-15, 17-20), **3 OUT** (rows 9, 21, 22).
Rows 13, 14 and 20 are IN but may have no matches on any given day; the plan counts them in the budget only when `/events` lists fixtures.

Cells that stay [unverified] for every row until a live call: that each Odds API key currently has `active: true`
and lists events; the exact FD competition codes; the FD score delay; the number of bookmakers returned in `eu`; which `totals` lines
exist (2.5 is the expectation, nothing else is assumed); team crests for any competition (FD team objects are expected to carry a
`crest` URL, [unverified]; the Odds API carries no images), so M6 shows a placeholder wherever FD does not cover the competition.

## 2. Request budget

### 2.1 What one call costs

| Provider | Call | Cost | Source |
| --- | --- | --- | --- |
| The Odds API | `/sports/{sport}/odds?regions=eu&markets=h2h,totals` | **2 credits** (2 markets x 1 region); one call returns every listed event of that sport | [code] `OddsApiClient.kt:22`, `:522`; docs 16 Nov (1 per market per region). Whether `eu` can count as more than one region when it returns more than 10 bookmakers is [unverified]: read `x-requests-last` on the first live call |
| The Odds API | `/sports/{sport}/scores?daysFrom=3` | **2 credits**, one call per sport | [code] `:524`; docs 16 Nov |
| The Odds API | `/sports`, `/sports/{sport}/events` | **0** | docs 16 Nov; [code] "treats both as 0 credits" |
| The Odds API | per-event extra markets `btts,double_chance` | up to 2 credits **per event** | [code] `:525`, `:363-365`; not on the docs page: [unverified] |
| football-data.org | any call | 10 a minute, no daily figure on the pricing page | docs 16 Nov; [code] `FootballDataOrgClient.kt:198` |
| API-Football | any call | 100 a day; current season refused | [notes] |

The extra markets are **not** in the plan: 10 matches in a league round would cost 20 credits per round, about 90 credits a month per league.

### 2.2 The monthly arithmetic (a November-like month)

Active odds sports in November: 7 FD leagues (rows 1-6, 8), Championship, Belgium, Turkey, Greece, Denmark, CL, EL, ECL, Nations League.
Sweden, Norway, Africa and qualifiers are dormant (their `/events` is free, so the job checks every day and starts spending
the day matches appear).

Rule: **3 odds calls per sport per match week**: opening, first kickoff of the week minus 36 h and minus 3 h, then 3 h before the first kickoff of a later kickoff day if the week
spans three or more days. A UEFA match week counts as one week.

| Item | Calls | Credits |
| --- | --- | --- |
| Odds, 7 FD leagues + Championship + Belgium, Turkey, Greece, Denmark = 12 leagues x 4.3 weeks x 3 calls | 155 | 310 |
| Odds, CL, EL, ECL, Nations League: 4 x 1 match week x 3 calls (November has one to two) | 12 | 24 |
| Scores for competitions FD does not cover: Belgium, Turkey, Greece, Denmark = 4 x 4.3 weeks x 2 calls (Saturday 23:30 UTC and Monday 08:00 UTC; the second covers Sunday and Monday games, the first Friday and Saturday ones, so nothing waits more than 48 h) | 34 | 69 |
| Scores, EL, ECL, Nations League: 3 x 1.5 weeks x 2 calls (Friday 06:00 UTC after Thursday games; Nations League after the match day) | 9 | 18 |
| **Total planned** | **210** | **421** |
| Reserve (failed runs, a second pass on late matches, one manual verification run) | | 79 |
| Monthly pool | | 500 |

That is 84% of the pool, with 16% spare. In spring, Sweden and Norway add about 2 x 4.3 x 3 + 2 x 4.3 x 2 = 43 calls (86 credits)
and the spare disappears; the governor below then drops the third call for the lowest tier.

The planner was implemented (`model/server/governor.py`) and run over a simulated month with 12 leagues (8 on football-data.org), 4 cups, a Monday night game in every league and 5 round-weekends:
it planned **440 credits** (about 220 calls), more than the 421 above because that simulation is deliberately pessimistic (scores calls for Monday games, a fifth weekend). Spare: 60 credits. This is a simulation on made-up calendars, not a live month.

### 2.3 Credit governor (so the month cannot run dry)

- Before each odds call the job reads the remaining credits (the response header `x-requests-remaining`, and its own count in
  `api_spend_log`). The daily allowance is `(remaining - 60) / days_left_in_month` credits; the 60 is the settlement reserve.
- Priority when the allowance is short: (1) a sport with a kickoff in the next 6 h that has no snapshot newer than 12 h;
  (2) scores calls needed for settlement; (3) the opening call; (4) the third call. Tier order inside a priority: CL, the big five, the rest.
- With under 60 credits left only scores calls run. At zero nothing runs and the app shows the last stored odds with their age; bets on fixtures whose stored odds are
  older than the freshness limit (design doc 4.3) are closed until the month resets.
- The Odds API resets monthly; the job treats the first day of the UTC month as the reset and trusts the response header over its own count.

### 2.4 football-data.org

At 10 calls a minute, one run over the 9 competitions it covers (PL, PD, SA, BL1, FL1, PPL, DED, CL, ELC) is 9 calls; the job spaces calls 7 s apart
(63 s a run). Daily fixtures run: 9 calls. Results runs: only competitions with a kickoff in the previous 4 h, once an hour:
about 3 calls x 12 runs = 36 calls on a busy day. About 1,200 calls a month, none of them a problem at 10 a minute. No daily cap is stated on the pricing page ([unverified]).

### 2.5 API-Football

Not scheduled. At most one manual run of the existing data check (100-request cap) to see whether 2022-2024 history can back-fill Championship and Africa Cup ratings.

### 2.6 What users get

- Odds are **not live**. For a league the first odds appear about 36 h before the first kickoff of a match week and are refreshed 3 h before it,
  and once more on a third kickoff day. Bets are priced from the stored odds, whose `fetched_at` is shown.
- Typical age at placement 8 to 15 h. Worst case about 33 h: for example a Premier League week with Saturday 12:30 and Monday 20:00 kickoffs, calls on Fri 00:30, Sat 09:30 and Sun 11:00;
  a bet on the Monday game placed on Sunday 10:59 uses odds from Saturday 09:30 (25 h), one placed on Monday 19:00 uses Sunday 11:00 (32 h).
  The first match of each kickoff day is priced from odds at most 3 h old at kickoff.
- Late news (injury, lineup) is not in the pilot's data at all, so stale odds are the only source of staleness in the market side.
- Settlement for FD competitions within about an hour of full time plus the FD delay (unverified); for the other competitions within 24 to 48 h of kickoff by design, which is inside the 48 h void rule only if the scheduled score calls run.
  A GitHub scheduled run can start late (design doc 2.3); a late scores call on a Friday game after the 3-day window cannot recover it and the leg would void.

## 3. Markets for single bets with bookmaker odds

From the bulk call (`h2h,totals`) every IN and IN-with-limits competition with listed events offers:

| Market | Bookmaker price | Where it comes from |
| --- | --- | --- |
| Match result 1 / X / 2 | Yes | `h2h` |
| Over/under goals | Yes, for each half line the bookmakers post. 2.5 is the only line the plan relies on; other lines are [unverified] | `totals` |
| Double chance | **No** | Not in the bulk call. Priced from the model grid less the 5% margin (PRD B5). Not derived from the 1X2 odds, because that would invent a bookmaker price |
| Both teams to score | **No** | Same: model price from the grid |

So the four first-release markets are all offered, but two of them are "model price" bets (PRD B5). That is the same for every competition; there is no per-competition difference except
competitions with no model (Championship now): there DC and BTTS come from a grid fitted to the market (design doc 3.4) and are labelled as such.
Over/under at lines other than the posted ones are also grid prices.

## 4. What cannot be known without live calls

The owner adds his three existing free keys as repository secrets (names in the design doc) and runs one manual workflow
(`pilot-probe`, to be written in the implementation round: about 40 requests, 6 to 10 Odds API credits). It should print:

1. The Odds API: free monthly credits and rate limit (response headers `x-requests-remaining`, `x-requests-used`, `x-requests-last`) after one `h2h,totals` call; cost of that call (2 or more).
2. `/v4/sports?all=true`: which of the 17 sport keys above are listed and `active` today; `/events` count per key (this shows what is in season).
3. One `h2h,totals` call for the Premier League: number and names of `eu` bookmakers (is Pinnacle there), which totals lines appear, whether `btts` or `double_chance` appear in the bulk call, event ids and team-name spellings.
4. One `/scores?daysFrom=3` call for a sport with matches in the last 3 days; whether a completed knockout match shows the 90-minute or the extra-time score (use a recent Europa League or Nations League tie if one exists).
5. football-data.org: the list of competitions the key can read (codes, in particular `ELC` and `CL`), one `competitions/PL/matches` call: score delay of a finished match, `crest` field on teams, and the rate headers.
6. API-Football: one call `fixtures?league=40&season=2023` (should work) and one for 2026 (should fail with a plan error); confirms whether 2022-2024 history is available.
7. Whether World Cup qualifiers, Sweden, Norway and the Africa Cup list any events now.
