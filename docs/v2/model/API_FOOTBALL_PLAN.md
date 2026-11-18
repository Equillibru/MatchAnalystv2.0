# API-Football as primary source: plan, decisions, what is confirmed

Model and Data agent, branch `v2/p1-model-apifootball`, 18 Nov 2026. Nothing here was run live by me: there is no network outside GitHub runs and the key exists only in the GitHub `production` environment.

## 0. Confirmed versus assumed

**Confirmed by the 18 Nov live coverage check (237 requests; facts given by the PM from the report):**
- League ids: PL 39, Ligue 1 61, Bundesliga 78, Serie A 135, LaLiga 140, Primeira 94, Belgium 144, Eredivisie 88, Romania 283, Turkey 203, Greece 197, Denmark 119, Sweden 113, Norway 103, Championship 40, UCL 2, UEL 3, UECL 848, Nations League 5, WC qualifiers Europe 32, AFCON 6, AFCON qualifiers 36.
- `/fixtures` carries `teams.home.logo` and `teams.away.logo` for clubs and national teams.
- Pre-match odds with Match Winner, Double Chance, Goals Over/Under and Both Teams Score from up to 10 bookmakers: PL, Ligue 1, Bundesliga, Serie A, LaLiga, Belgium, Eredivisie, Romania, Turkey, Greece, Denmark, Sweden, Norway, Championship, UCL. **None** for Primeira, Europa League, Conference League.
- Injuries and lineups exist for most top leagues.

**Assumed (API documentation or memory; not seen in a response by me). The code treats each as optional and the apif-audit prints what the real responses hold:**
- Logo host `media.api-sports.io`, path `/football/teams/{id}.png` (png). The coverage report records the logo field but I was not given the host string. The apif-audit prints host and extension counts and does one HEAD per host.
- `/odds` response shape: `response[].fixture.id`, `response[].bookmakers[].{id,name,bets[]}`, `bets[].name`, `bets[].values[].{value,odd}` with odd as a string; values `Home/Draw/Away`, `Home/Draw`, `Home/Away`, `Draw/Away`, `Over 2.5`, `Under 2.5`, `Yes`, `No`. Bet names matched exactly (`Match Winner`, `Double Chance`, `Goals Over/Under`, `Both Teams Score`; the first-half variants are ignored). The Pinnacle entry is found by the bookmaker name `Pinnacle` (not by id).
- `paging.current` / `paging.total` on `/odds`; `/odds?league&season&date` accepted; ten fixtures per page.
- `/fixtures` fields `fixture.{id,timestamp,date,status.short}`, `league.{id,season,round}`, `score.fulltime.{home,away}`; `score.fulltime` is the 90-minute score (so an AET match is read at 90 minutes, `goals` includes extra time and is not used). Status codes TBD NS 1H HT 2H ET BT P SUSP INT LIVE FT AET PEN PST CANC ABD AWD WO.
- `/fixtures?ids=a-b-c` (20 ids max), `/leagues?id=&current=true` (`seasons[].current`), error envelope `errors` as object (`token`, `plan`, `rateLimit`, `requests`).
- Response headers `x-ratelimit-requests-limit` / `-remaining` (daily). These two were already used by the coverage script.

## 1. Endpoints per need and the request math (limit 7,500 a day, runs at most 4 a day)

| Need | Endpoint | Requests |
| --- | --- | --- |
| Season of a league | `leagues?id=&current=true` (cached per run) | 22 per full run |
| Fixtures, teams, logos, last 3 days of results | `fixtures?league&season&from=today-3d&to=today+14d` | 1 per league, 22 per full run |
| Quotes | `odds?league&season&date` (+ `page`) for each date that has a scheduled fixture kicking off within 72 h, only for the 15 competitions with quotes | about 30 dates + 15 extra pages = 45 to 70 per full run |
| Results between full runs | `fixtures?ids=1-2-...` (20 per call) for fixtures kicked off 110 min or more ago and not finished | 2 to 6 per results run |
| Injuries, lineups (later phase, design only) | `injuries?fixture=` and `fixtures/lineups?fixture=` for fixtures kicking off within 24 h; or `injuries?league&season&date` | at most 1 to 2 per fixture, about 60 to 120 a day |

Per day: 2 full runs (12:10, 15:10 CET) at about 110 to 140 each, 2 results runs (17:40, 19:40 CET) at about 5 each, so **about 250 a day, 3 percent of 7,500**. The guard stops at 6,500 used (it reads the provider's own `x-ratelimit-requests-*` counters and `api_spend_log`), which leaves room for the apif-audit (about 120 to 400), manual runs and the later injuries and lineups. Per-fixture `odds?fixture=` (one request per fixture, about 200 in 72 h, 800 a day) would also fit but is 3 times dearer for the same data; it stays the fallback if the paged `odds?league&date` answer proves incomplete.
Decision: `fixtures?live=all` is not used. `ids` is precise (only our unfinished fixtures), and the 4-a-day limit makes a live feed pointless.
Spend logging: one `api_spend_log` row per kind of request per run (`provider='api_football'`, `purpose` `af-leagues`, `af-fixtures`, `af-odds`, `af-results`, `requests` = count, `credits_remaining` = the provider's daily remaining). The apif-audit writes nothing, not even that, and the guard self-corrects from the response headers.

## 2. Source precedence and fallback matrix

`PRIMARY_SOURCE` (GitHub variable, Settings > Variables, repository or `production` environment; `legacy` when unset) decides who leads the scheduled `live` job. Legacy stays the default until the owner approves the flip after reading the apif-audit.

| Competition | Fixtures, teams, logos, results | Quotes (market row) | Fallback |
| --- | --- | --- | --- |
| PL, Ligue 1, Bundesliga, Serie A, LaLiga, Eredivisie, Championship (and Denmark, Sweden, Norway, Turkey, Greece, Belgium, Romania where they have a code or not) | API-Football | API-Football | football-data.org for fixtures and results where it has the code and API-Football failed; The Odds API for quotes only when the API-Football quote call failed |
| UCL | API-Football | API-Football | football-data.org (CL) / Odds API as above |
| Primeira Liga, Europa League, Conference League | API-Football | **The Odds API** (governor unchanged) | football-data.org (PPL) for Primeira fixtures |
| Nations League, WC qualifiers, AFCON, AFCON qualifiers | API-Football | The Odds API (quotes not confirmed for them) | The Odds API scores |

Rules in code: football-data.org runs in primary mode only for competitions whose API-Football fixtures call did not succeed (or for due results API-Football did not answer). The Odds API runs for every competition except those whose API-Football quote call succeeded this run; its governor and credit plan are unchanged. For a competition API-Football owns, Odds API events **attach to existing fixtures only** (never create a fixture or a team), so an event whose names do not match is logged (`unmatched event`) and gets no odds_api_id. Risk to read in the apif-audit: for Primeira, Europa and Conference League the audit lists how many Odds API events meet an API-Football fixture by name (free `/events` call), so the PM sees the gap before flipping. An alias goes into `oddsnames.py` (GROUPS).
Not built, on purpose: a per-fixture Odds API fallback for a competition API-Football covers but returned no quotes for. Such a fixture has no market row and is not bettable, as today when a bookmaker has no price.

## 3. Identity mapping (never merge two different clubs)

Columns (all exist after 0001/0005): `competitions.api_football_id` and its twin `api_football_league_id` (league id; the code reads the twin, then the confirmed constants in `apifootball.LEAGUE_IDS`, then the old column, and writes neither), `teams.api_football_id`, `fixtures.api_football_id` (unique each). `kind` on competitions (0005) is not used by the job yet; it still derives club or national from `seed.comp_kind`.

Match order for an API-Football fixture inside one competition (`apifjobs.Mapper`):
1. `fixtures.api_football_id` equal: same fixture. The kickoff may then move.
2. Else a database fixture of the same competition with no API-Football id, kickoff within 2 hours, and **both sides agree**: the team row already carries that API-Football team id, or the names are equal after `normalize` or sit in the same alias group of `oddsnames.py`. **No fuzzy step** (`identity.same_name(fuzzy=False)` plus `oddsnames.alias_match`): `Roma` and `Romania` normalise to different strings, so they cannot match; `AS Roma` and `Roma` normalise to the same string and do. The team row must also have the competition's kind (club or national): a national team row is never used in a club competition and the other way round.
3. Exactly one candidate: attach (fixture id, both team ids, a logo if the team has none). Several candidates: MANUAL, nothing attached. A team row bound to a different API-Football id: never re-bound, never matched.
4. No candidate: a fixture is created only if both teams resolve (by api id, or by one same-name row of the same kind with no api id) and no fixture of the same two teams exists within 36 hours (else MANUAL). **Teams are created only for competitions without a football-data.org code**; for the others football-data.org supplies the teams and an unresolved name is a MANUAL line with a suggested alias (`SUGGEST alias (check by eye)`, same competition, same kickoff, one side equal). The suggestion is never applied.
5. football-data.org's ingest, when it meets a fixture another source made (same two teams, 2 hours), now attaches its id to it instead of inserting a twin row.

**MANUAL log**: each undecided case is one `MANUAL:` line in the job log, counted as `af_manual` and the first 40 stored in `job_runs.detail.manual` (no new table). The apif-audit prints the same lines.

## 4. The 'market' odds row

Semantics unchanged: forecast `kind='market'` = de-vigged probabilities; odds row `bookmaker='market'` = payout odds, `source='derived'`, `basis` `pinnacle` or `median` (0001 check `(bookmaker='market') = (source='derived')`, unchanged by 0005). I considered writing `source='api_football'` as asked; the market row cannot carry it (the check forces `derived`), and the code stores **no per-bookmaker rows** from either source (table size on the free tier, nothing reads them). If per-bookmaker rows are wanted later, they are `source='api_football'`, `bookmaker=<lower-case name>`, and need no schema change.

Built by `markets.build_market_books` from the API-Football bookmakers, same rule as `build_market`, applied market by market: Pinnacle's own prices when Pinnacle priced the market completely, else at least 3 bookmakers (payout = per-outcome lower median, a price someone really offered; probability = median of the individually de-vigged probabilities, renormalised). `basis` describes the 1X2. Double chance probabilities are de-vigged to sum **2** (its three outcomes overlap), every value must be below 1 or the market is dropped. Goal lines only 0.5, 1.5, 2.5, 3.5, 4.5 (database constraint 0004); other lines (2.25, 5.5) and first-half bets are ignored. Odds must be above 1.

Keys (same as `API_CONTRACT.md` `odds_snapshots.prices` and `forecasts.market_probabilities`; this is a confirmation, the contract already defines them):
`match_result {"1","X","2"}`, `double_chance {"1X","12","X2"}`, `btts {"yes","no"}`, `total_goals {"0.5".."4.5": {"over","under"}}` (line key = decimal text, as `price_legs` reads `prices #>> {total_goals,<line::text>,<sel>}`). Keys are absent when no price. `place_bet` prices a single leg of these markets from the row (margin 0), so the app can show real quotes for double chance and BTTS as soon as the row has them. A market forecast row is stored only when it holds `match_result` or `total_goals` (database rule); the blend still uses only 1X2 and over 2.5, the extra keys are carried, not used.

## 5. Odds API governor

Unchanged code. It now sees only competitions API-Football cannot cover (Primeira, Europa, Conference, Nations League, qualifiers) plus any competition where the API-Football quote call failed. Credit use falls accordingly; nothing is raised.

## 6. Image hosts: what the app and the server must allow

Observed in responses: **not recorded in the report I was given.** Assumed `https://media.api-sports.io/football/teams/{id}.png` (club and national teams, png). The apif-audit prints the real hosts and extensions; read that before the app change.
- **App** (`BadgeUrls.ALLOWED_HOSTS`): add exactly `media.api-sports.io` (exact host, https only, port 443, no userinfo; extensions already allowed include png and svg; length at most 300; the 1 MB size cap and redirect check stay). If the audit shows another host (for example a flags host) add that exact host too. Do not allow `*.api-sports.io`.
- **Server** `jobs.safe_crest` (`CREST_HOSTS`): `media.api-sports.io` is already added (same rules: https, exact host, default port, no userinfo, at most 300 characters, no whitespace). Add any other host the audit reports. `crests.APP_HOSTS` (mirror of the app) gets the host in the same release as the app change.
- Until the app ships the host the server stores the logo only where `image_url` is empty or already unloadable, and never replaces a working football-data.org crest. After the app ships, run `apif-crests` with plan_only, then with `apif_overwrite`.

## 7. How the owner proceeds

1. Merge. Run workflow `Model job`, mode **apif-audit** (read-only). Read matched / unmatched, MANUAL lines, logo host, quote coverage per market and the Odds API name check.
2. Add aliases for the MANUAL suggestions. Re-run the audit until unmatched is small.
3. Run **apif-ingest** with step `fixtures` (binds ids, fills empty logos), then `odds` (writes market rows; while the flag is `legacy` the Odds API job writes the same series for covered competitions, so the two alternate until the flip: do `odds` close to the flip).
4. Set the variable `PRIMARY_SOURCE=api_football` to flip; set `legacy` (or delete it) to go back. Same job, no code change.

## 8. Decisions needed

1. Approve the flip rule (section 2) and the 6,500 guard.
2. Nations League and World Cup qualifiers quotes: not confirmed in the check; they stay on The Odds API. Worth one targeted check when a matchday is near.
3. Whether to store per-bookmaker rows (`source='api_football'`): off by default.
4. Whether a covered competition without API-Football quotes for a fixture should fall back to a paid Odds API call (off).
