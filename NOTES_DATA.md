# NOTES_DATA — data layer (Agent DATA)

## Files
- `data/Entities.kt`: Room entities (tournaments, bets, scan_requests, suggestion_sets, schedules, settled_selections, learned_params, api_cache, api_usage) and the shared `DataJson` codec.
- `data/Daos.kt`: suspend DAOs, with Flow for the observable lists.
- `data/AppDatabase.kt`: `AppDatabase.get(context)` (singleton, "betanalyst.db", fallbackToDestructiveMigration, v1) and `AppDatabase.peek()`.
- `data/Mappers.kt`: entity <-> model mapping. Nested types are stored as JSON strings: rules, legs, competitions, flags, and the whole SuggestionSet body.
- `data/RoomTrackerRepository.kt`, `data/RoomScanRepository.kt`, `data/EncryptedSettingsStore.kt`
- `data/FakeFootballGateway.kt`: demo gateway. Teams are fictional and every competition ends in " (demo)".
- `data/remote/CompositeFootballGateway.kt`: the gateway. It also defines `MatchStatistics` / `SideStatistics` and the extra `matchStatistics(fixture)` call.
- `data/remote/ApiFootballClient.kt`, `FootballDataOrgClient.kt`, `OddsApiClient.kt`: one client per provider.
- `data/remote/Dtos.kt`: provider DTOs (all fields nullable).
- `data/remote/Http.kt`: OkHttp on `Dispatchers.IO`, plus `ApiStore` (cache and counters).
- `data/remote/JsonUtil.kt`, `TeamNames.kt`, `Competitions.kt`

## Endpoints used, and how far each was checked
Web check (2026-11-09): the API-Football documentation page (api-football.com/documentation-v3) could not be fetched; the site returned a client error. The API-Football facts below come from the official "beginner's guide" article plus long-standing knowledge of the v3 response shapes. Because of that, the parsing is defensive: nullable DTOs, items decoded one at a time, and the `errors` envelope checked first.

### API-Football v3
- **Base, auth and headers (verified):** base `https://v3.football.api-sports.io/`, header `x-apisports-key`, 100 requests/day on the free plan. The daily-remaining header `x-ratelimit-requests-remaining` is read.
- **Envelope (verified):** `{get, parameters, errors, results, paging, response}`. `errors` can be `[]` or an object; any non-empty `errors` is turned into `DataResult.Err`.
- **Fixtures:**
  - `GET fixtures?league=&season=&from=YYYY-MM-DD&to=YYYY-MM-DD`
  - `GET fixtures?id=`
  - `GET fixtures?team=&last=10`
  - Verified: the params exist and `season` goes with `league`.
- **Odds:** `GET odds?fixture=`. Pre-match odds are updated every 3 h and history is kept for 7 days (verified). Not verified (from known samples), and matched case-insensitively with punctuation stripped:
  - Bet names: "Match Winner" (Home/Draw/Away), "Double Chance" (Home/Draw, Home/Away, Draw/Away), "Goals Over/Under" ("Over 2.5"), "Both Teams Score" (Yes/No), "Corners Over Under", "Cards Over/Under".
  - `odd` is a string.
- **Team statistics:** `GET teams/statistics?league=&season=&team=`. Required params verified. `response` is an object. Fields used: `fixtures.played.total`, `goals.for/against.average.total` (string), and the per-minute buckets of `cards.yellow`.
- **Injuries:** `GET injuries?fixture=`. Verified: `player.type` is "Missing Fixture" or "Questionable", plus `player.reason`. Updated every 4 h.
- **Head-to-head:** `GET fixtures/headtohead?h2h=A-B&last=10` (verified).
- **Coaches:** `GET coachs?team=` (`career[].team.id/start/end`). Not verified; optional call.
- **Top scorers:** `GET players/topscorers?league=&season=`. Not verified; optional call. One call per league per day gives the players' goals, assists, shots on target and minutes.
- **Lineups:** `GET fixtures/lineups?fixture=`. Only requested within 75 minutes of kickoff; optional call.
- **Match statistics:** `GET fixtures/statistics?fixture=` (used for settling). Types read: "Shots on Goal", "Corner Kicks", "Yellow Cards", "Red Cards", "Fouls", "Goalkeeper Saves".
- **League ids:** taken from CONTRACT.md (2, 3, 848, 5, 39, 140, 135, 78, 61, 94, 88). These match the well-known ids; they were not re-checked online.
- **Status codes:** NS/TBD map to SCHEDULED; 1H/HT/2H/ET/BT/P/LIVE/INT/SUSP to LIVE; FT/AET/PEN/AWD/WO to FINISHED; PST to POSTPONED; CANC/ABD to CANCELLED.
- **Goals:** settlement uses `score.fulltime` (the 90-minute score). It falls back to `goals` if that is missing.

### football-data.org v4 (verified on docs.football-data.org)
- **Auth:** header `X-Auth-Token`.
- **Match fields:** `id, utcDate, status, stage, homeTeam{id,name}, score.fullTime/regularTime{home,away}, competition{name,code}`.
- **Statuses:** SCHEDULED, TIMED, IN_PLAY, PAUSED, FINISHED, SUSPENDED, POSTPONED, CANCELLED, AWARDED.
- **Endpoints used:**
  - `competitions/{code}/matches?dateFrom&dateTo`
  - `matches/{id}`
  - `matches/{id}/head2head?limit=10`
  - `teams/{id}/matches?status=FINISHED&dateFrom&dateTo&limit=60`
  - The `limit` param on the teams endpoint, and the exact path of the competition sub-resource, are not confirmed by the docs page that was fetched. They are standard v4 usage.
- **Coverage:** the free tier is assumed to cover CL, PL, PD, SA, BL1, FL1, PPL and DED. It does not cover UEL, UECL or UNL. A 403 becomes a readable Err.
- **Rate limit:** the header `X-Requests-Available-Minute` is stored.

### The Odds API v4 (verified on the-odds-api.com/liveapi/guides/v4)
- **Request:** `GET /v4/sports/{sport}/odds?regions=eu&markets=h2h,totals&oddsFormat=decimal&dateFormat=iso&apiKey=`
- **Cost:** markets × regions, so 2 credits per call. Responses with no events cost nothing.
- **Headers:** `x-requests-remaining`, `x-requests-used`, `x-requests-last`.
- **Shape:** `[{id, sport_key, commence_time, home_team, away_team, bookmakers[{key,title,markets[{key, outcomes[{name, price, point}]}]}]}]`
- **Sport keys:** taken from CONTRACT.md. The public sports list fetched still showed an old "UEFA Euro 2020" entry, so the UEFA club and Nations League keys are unconfirmed. A wrong key gives a readable Err (HTTP 404/422) and the scan carries on without those odds.

## Quota and caching
- **Cache:** in the Room table `api_cache`.
  - Fixtures, form and injuries: 6 h.
  - Odds: 30 min. API-Football odds are cached in trimmed form as a `MarketOdds` JSON, and "no odds" is cached too. Odds API events are cached re-encoded per sport.
  - Team statistics, head-to-head, coaches and top scorers: 24 h.
  - Results: 10 min.
  - Rows over about 900 KB are not cached (Android CursorWindow limit).
- **Counters:** in the `api_usage` table.
  - API-Football: `af:day:<UTC day>`, limit 100. The server's remaining count wins when it is lower. Optional calls (coach, top scorers, lineups) are skipped when 25 or fewer requests are left.
  - football-data.org: `fd:min:<epoch minute>`, limit 10. When the minute is full it waits once for the next minute (at most about 61 s).
  - The Odds API: `odds:used:<yyyy-MM>`, limit 500 credits. The server headers override the local count.
  - Over the limit, the call returns `DataResult.Err` with a readable message.
- **Cost per fixture:** a fresh `matchInput` for an API-Football fixture costs about 9 requests at most: odds 1, form 2, statistics 2, injuries 1, head-to-head 1, coaches 2, plus top scorers once per league per day. Team-level data is cached for 6–24 h, so repeat scans are much cheaper. With 100 requests/day, plan for about 8–10 new fixtures per day.

## Assumptions
- **Season:** European rule (July–December gives that year, January–June the year before), applied to both the club competitions and the Nations League. `matchInput` uses the season the provider returned for the fixture, stored in `providerIds["afSeason"]`.
- **Provider ids:** `Fixture.providerIds` keys are `af, afLeague, afSeason, afHome, afAway` and `fd, fdHome, fdAway, fdCode`. Team ids look like "af:33" or "fd:65". `Fixture.competition` is always the canonical name from `DEFAULT_COMPETITIONS`.
- **Provider order:** API-Football is tried first for each competition. football-data.org is used only when API-Football fails or has no key. The Odds API fills in match result and totals when API-Football has no odds or is missing those markets. Odds API events are matched by normalised team names (accents stripped, aliases such as Türkiye→Turkey, club suffixes dropped) and kickoff within 2 hours; reversed home/away is handled.
- **Coach change:** `coachChangedAt` is set only when the current coach (career entry with no end date) was appointed within 60 days. If the coach data could not be fetched, the team news says so in its notes.
- **Team stats:** `TeamStats` from API-Football has goalsFor/goalsAgainst/yellowCards per match for this competition and season. Shots on target, corners, fouls, fouls won and saves stay null, with a warning. They are not in the free-tier team statistics, and getting them per match would use up the quota.
- **Players:** `players` lists only league top scorers from the two teams; `expectedStarter` is set only when lineups are already out.
- **Balance rule (`currentBalance`):** the latest bet by placedAt (then id) that has a `balanceAfter` is the anchor. Settled bets placed after it are added to it. Without an anchor, the start is `startBalance`.
  - Pending bets do not change the balance, following the contract wording.
  - Net result per status: WON is `returnAmount ?: stake*odds` minus stake. LOST is minus stake. VOID and CASHED_OUT are `returnAmount ?: stake` minus stake.
- **Deleting a tournament** also deletes its bets. Suggestions and scan requests are kept.
- **Learned params:** saved as one JSON row (id 1).
- **Settings store:** `EncryptedSettingsStore.usingFallback` is true when plain SharedPreferences had to be used.

## Contract gaps / requests to PM
1. **No Context for the gateway.** `CompositeFootballGateway(settings)` has no Context, so it cannot open Room or prefs by itself. Workaround: `AppDatabase.peek()` returns the instance AppContainer already opened, because AppContainer creates the db before the gateway. If none is open, the gateway uses in-memory maps. Suggestion: `CompositeFootballGateway(settings, db)`.
2. **No match statistics in the interface.** `FootballDataGateway` has no way to get match statistics, so legs on corners, cards, shots on target, fouls and saves cannot be settled. Workaround: a public extra `CompositeFootballGateway.matchStatistics(fixture): DataResult<MatchStatistics>`. AI/work can call it through `(football as? CompositeFootballGateway)?.matchStatistics(f)`. It works for API-Football fixtures only.
3. **API-Football free-plan seasons.** This is now confirmed by the coordinator: the free plan returns `errors.plan` for 2025/26 and later. It is handled by the free-tier fallback described below.
4. **Demo gateway not wired.** `FakeFootballGateway` is not in AppContainer. The UI can create it directly, for example `FakeFootballGateway().fixtures(...)`, for a preview when `fixtures()` returns `Err` with `missingKey`. It must never be mixed into real scans.
5. **Pending stakes not deducted.** The `currentBalance` contract wording means pending stakes are not deducted. If the UI wants "available balance", it should subtract pending stakes itself.
6. **No season field on `Fixture`.** The season is kept in `providerIds["afSeason"]`.

## Free-tier fallback (added after the confirmation that the API-Football free plan blocks 2025/26 and later)

### How it works
- **Fixture order per competition in `fixtures()`:**
  1. API-Football.
  2. football-data.org, for the competitions it covers.
  3. The Odds API events for the competition's sport key. This is the same `/v4/sports/{sport}/odds?regions=eu&markets=h2h,totals` call that supplies prices, so one request (2 credits, cached 30 min) gives both the fixtures and the odds.
- **Fixtures from The Odds API:**
  - id `"odds:<eventId>"`, competition = the canonical `DEFAULT_COMPETITIONS` name.
  - Teams: `Team("odds:<normalised-name-with-dashes>", providerName)`.
  - Kickoff comes from `commence_time`.
  - `providerIds = {"odds": eventId, "oddsSport": sportKey}`.
  - Status is SCHEDULED, or LIVE when the kickoff has already passed.
- **De-duplication:** Odds API fixtures are dropped when a fixture from another provider has both team names similar (score ≥ 0.5 with the existing normaliser, either orientation) and a kickoff within 2 hours.
- **Plan-error detection** (`ApiFootballClient`):
  - A response counts as a plan error when `errors` has a `plan` key, or the error text mentions "free plan" or "plan"+"access".
  - The refused request type is then remembered: by `season:<year>` when the call has a season, otherwise by `path:<path>:<param names>`. It is kept in memory for the session and in `api_usage` for 24 h.
  - Later calls of that kind return `Err` immediately and spend no quota.
  - Other API-Football calls are unaffected, for example odds or injuries by fixture id.
- **Pro keys:** nothing changes, because no plan error is ever recorded.
- **`matchInput()` for Odds API fixtures:**
  - `MarketOdds` comes from the cached events response, found by event id: h2h becomes `matchResult`, totals become the `totals` map. Nothing else is derived (no double chance, BTTS, corners or cards).
  - Form, stats and news stay empty, with the warning "Odds-only analysis: no form, stats or team news on free data for <competition>".
  - Optional form: football-data.org form and head-to-head are added only when the competition is covered by football-data.org, that key is set, and exactly one football-data.org fixture lies within 2 h with both team names scoring ≥ 0.85 in the same orientation. This uses the 6 h fixtures cache.
  - The Nations League, Europa League and Conference League are never covered by football-data.org, so they always stay odds-only.
- **`result()` for Odds API fixtures:**
  - Calls `GET /v4/sports/{sport}/scores?daysFrom=3&dateFormat=iso&eventIds=<id>`.
  - Nothing is requested before kickoff + 105 min; the fixture is returned unchanged with a note.
  - `completed=true` with both scores gives FINISHED with goals. Scores without `completed` give LIVE. An event missing from the response gives `Err`.
  - Team names are matched to the event's own `home_team`/`away_team` strings first, then by similarity (≥ 0.85).
  - Finished results are cached 7 days and unfinished ones 30 min. The cache prune window was raised from 3 to 8 days for this.
- **`quotas()`:** the API-Football line adds "FREE-PLAN MODE: the plan refuses current-season data (…)" once a plan error has been seen this session, or a block for the current season is stored.

### Verified (the-odds-api.com/liveapi/guides/v4, 2026-11-09)
- **Params:** the scores endpoint takes `daysFrom` as an integer from 1 to 3 (without it, only live and upcoming games are returned), `dateFormat=iso|unix` and `eventIds` (comma-separated).
- **Cost:** 2 credits with `daysFrom`, 1 without.
- **Response:** `[{id, sport_key, sport_title, commence_time, completed, home_team, away_team, scores:[{name, score(string)}] | null, last_update}]`. The `id` is the same as the event id in the odds response.
- The odds endpoint also accepts `eventIds` (not used: a per-sport call serves all fixtures at once).

### Not verified / caveats
- **Extra time:** whether The Odds API's soccer `score` includes extra time is not documented on the page. Knock-out ties (Nations League finals, European knock-out rounds) could therefore settle on the score after extra time; 90-minute markets may be off for those.
- **Postponed and cancelled matches:** The Odds API does not report them as such. They show up as `Err` ("no score…"), and once more than 3 days have passed the score can no longer be fetched. Settlement should run within 3 days of kickoff.
- **Settling side markets:** settling corners, cards, shots on target and similar is impossible for Odds API fixtures; `matchStatistics()` returns `Err`. Only match result and total-goals legs can be settled.
- **Sport keys:** the UEFA keys (`soccer_uefa_europa_league`, `soccer_uefa_europa_conference_league`, `soccer_uefa_nations_league`) are still unconfirmed against a live `/v4/sports` list. A wrong key gives a readable 404/422 `Err`. Out-of-season sports return an empty list, which costs nothing.
- **Credit budget:**
  - Each competition scanned on the fallback costs 2 credits per 30 min (shared with odds for API-Football and football-data.org fixtures).
  - Each settled odds-only fixture costs 2 more credits.
  - 500 credits/month is roughly 120 competition refreshes plus 60 settlements, so schedules should not refresh too often.

## Round 3: new leagues, calendar, scan reliability (2026-11-09)

### New leagues: ids verified
| Competition | API-Football | football-data.org free | The Odds API sport key |
|---|---|---|---|
| Belgian Pro League | 144 | none | `soccer_belgium_first_div` ("Belgium First Div"), verified |
| Romanian SuperLiga | 283 | none | **not listed**; `oddsSport = null`, so `Competitions.noFreeOddsSource()` is true |
| Turkish Super Lig | 203 | none | `soccer_turkey_super_league`, verified |
| Greek Super League | 197 | none | `soccer_greece_super_league` ("Super League - Greece"), verified |
| Primeira Liga | 94 | PPL | `soccer_portugal_primeira_liga`, verified |
| Eredivisie | 88 | DED | `soccer_netherlands_eredivisie`, verified |

- **The Odds API keys:** checked on the-odds-api.com/sports-odds-data/sports-apis.html (2026-11-09). That check also verified the UEFA keys: `soccer_uefa_champs_league`, `soccer_uefa_europa_league`, `soccer_uefa_europa_conference_league` and `soccer_uefa_nations_league`.
- **API-Football ids:** match the expected values and long-standing knowledge. The docs page could not be fetched to re-check them.
- **football-data.org:** the free tier list (WC, CL, BL1, DED, BSA, PD, FL1, ELC, PPL, EC, SA, PL) has no Belgian, Romanian, Turkish or Greek league. This is from knowledge; the competition list could not be re-fetched.
- **Name resolution:** `Competitions.resolve()` now ignores accents and case ("Süper Lig", "Jupiler Pro League", "Liga I" all resolve).

### The Odds API: free endpoints now used (verified on the v4 docs, "does not count against the usage quota")
- **Sports list:** `GET /v4/sports?all=true` (`key, group, title, description, active, has_outrights`), cached 24 h.
  - Each configured sport key is checked against it. A key that isn't listed, or is inactive, now gives a **warning** instead of silently returning nothing.
  - Keyword discovery (`oddsKeywords`, e.g. "romania") picks up a key if The Odds API adds one later.
- **Events:** `GET /v4/sports/{sport}/events?dateFormat=iso` (`id, sport_key, commence_time, home_team, away_team`, no odds), cached 30 min.
  - The calendar and fixtures fallback list events from here for free.
  - The paid odds call (2 credits) is made only by `matchInput()`, or when the events listing fails.
- The local credit counter treats both as 0 credits. The server's `x-requests-used` / `x-requests-remaining` headers still correct the count if that ever changes.

### `fixtures()` behaviour (calendar and scans)
- **Range:** clipped to 14 days (`CompositeFootballGateway.MAX_RANGE_DAYS`), with a warning. A range that ends before it starts gives `Ok(empty)` with a warning.
- **Provider chain per competition:** API-Football → football-data.org → The Odds API events.
  - A provider that answers with **zero** fixtures does not stop the chain, so a wrong season or a plan quirk can't hide matches.
  - API-Football seasons refused by the plan are skipped with no request.
- **Failures:** each failing competition adds a warning prefixed with its name. The first warning lists "Failed competitions: …". The result is still `Ok` with whatever was found. `Err` comes back only when no competition could be served at all (message plus all warnings) or no key is set.
- **Order:** results are sorted by kickoff. The Odds API fixtures are de-duplicated against the other providers (names + kickoff ±2 h).
- **Coverage horizon:** The Odds API only lists matches with posted odds. When the range ends more than 12 h after the last listed event, a warning says "only lists matches with posted odds (here up to <date>)".
- **All warnings** go into `DataResult.Ok.warnings`.

### UEFA Nations League 2026/27, 12–17 Nov 2026
- **API-Football:** league 5, season detection gives 2026 (July–December rule). The Pro plan returns the fixtures. On the free plan `errors.plan` is recorded and the chain moves on to The Odds API.
- **The Odds API:** `soccer_uefa_nations_league` is verified in the public list. Its live `active` flag is checked at runtime and a warning appears if it is inactive. Events come from the free `/events` endpoint.
- **Not tested live:** no keys here, so whether the 2026/27 edition is indeed season 2026 on API-Football is not confirmed (the 2024/25 edition was season 2024). If a Pro call returns zero fixtures, the chain still tries The Odds API.

### Reliability fixes
- **Never throws:** `fixtures`, `matchInput`, `result` and `matchStatistics` are wrapped. Exceptions, including `SerializationException`, become `DataResult.Err`. `quotas()` returns an "unavailable" entry instead of throwing. Cancellation is re-thrown.
- **OkHttp timeouts:** 20 s connect/read/write, 40 s per call, retry on connection failure.
- **Parsing:** a football-data.org response or cache entry that can't be read now becomes a per-competition `Err` instead of an empty list. All Odds API and API-Football parsing was already `runCatching` / per-item and falls back to the network when a cached copy can't be read.
- **`EncryptedSettingsStore`:** every read and write is guarded. A broken keystore reads as "not set" instead of crashing; creation already fell back to plain prefs.
- **Tournament upgrade:** a tournament whose `allowedCompetitions` equals the old 11-name default exactly is upgraded to the new `DEFAULT_COMPETITIONS` on read (`Mappers.kt`). The upgraded list is stored the next time the tournament is saved.

## Round 4: extra statistics for the builder optimiser (2026-11-10)

### API-Football
- **Daily limit:** read from the response header `x-ratelimit-requests-limit` (stored as `af:limit`). Before the first response it assumes the free 100. Pro plans therefore get their real limit, and the 40 % rule is relative to it.
- **`/predictions?fixture=`:** fills `MatchInput.providerPrediction` (source "API-Football").
  - `pHome/pDraw/pAway` come from `predictions.percent.home/draw/away` ("45%" becomes 0.45). `advice` (dropped when it reads "No predictions available") and `underOver` (e.g. "-2.5", passed through as text) also come from `predictions`.
  - Cached 6 h; optional call (skipped when 25 or fewer requests are left).
  - **Not verified:** the docs pages are not fetchable (api-football.com returns a client error); the shape is from long-standing knowledge. Every field is nullable and parsing never throws.
- **`/fixtures/statistics?fixture=`:** run for each team's last 5 finished fixtures, taken from the already-cached `fixtures?team=&last=10`.
  - Each fixture is cached 24 h.
  - Runs only while remaining > 40 % of the daily limit, checked before starting and before each request. Otherwise it is skipped with a warning.
  - Averages need at least 3 samples, else null.
  - **Mapping:**
    - "Shots on Goal" → shotsOnTargetFor (own) / shotsOnTargetAgainst (opponent).
    - "Corner Kicks" → cornersFor/Against.
    - "Yellow Cards" → yellowCards.
    - "Fouls" (own) → fouls.
    - **`foulsWon`** = the opponent's "Fouls" committed in the same match. This is an accounting identity, not an estimate, but AI/ENGINE should know where the number comes from.
    - "Goalkeeper Saves" → saves.
  - **Merging:** season values from `/teams/statistics` (goals, yellow cards) win where both exist. `matches` = season played, or the sample count when there are no season stats.
- **`/standings?league=&season=`:** `response[].league.standings` is a list of groups, each a list of `{rank, team{id,name}, points, group}`. Cached 12 h, optional. Group-aware: the group containing the home team is used, `groupSize` = that group's size, and the note gives the group name or says the teams are in different groups. The structure is from knowledge (not verifiable online); parsing is defensive.
- **Lineups:** `/fixtures/lineups` is still asked only within 75 minutes before kickoff; the cache is now 10 min, so lineups confirmed about an hour before kickoff are picked up. Top scorers in the starting XI get `expectedStarter = true`, those left out get `false`. Players outside the top-scorer list are not added (minutes, goals and shots on target would have to be invented).

### football-data.org
- **`/competitions/{code}/standings`:** `standings[]{stage, type TOTAL|HOME|AWAY, group, table[]{position, team{id,name}, points, playedGames}}`. Only TOTAL tables are used. Cached 12 h. This is the fallback for API-Football fixtures (matched by name ≥ 0.85) and the source for football-data.org fixtures (matched by id). It covers the free-tier competitions only (CL, PL, PD, SA, BL1, FL1, PPL, DED); no Nations League.
- **Free stats fallback:** when no TeamStats are available, `goalsFor/goalsAgainst` per match are computed from the team's real recent results (friendlies excluded, at least 3 matches; source football-data.org or API-Football form). Everything else stays null, and a warning says "computed from the last N results (goals only…)". National teams have no football-data.org source (only the World Cup and Euros are covered), so Nations League fixtures in free mode remain odds-only.

### The Odds API markets (verified at the-odds-api.com/sports-odds-data/betting-markets.html and the v4 guide, 2026-11-10)
- **Bulk `/odds` endpoint ("featured" markets):** only `h2h`, `spreads`, `totals`, `outrights` (plus lay markets). For soccer we keep using `h2h,totals`.
- **`btts`, `draw_no_bet`, `h2h_3_way`, `alternate_totals`, `team_totals`, `alternate_team_totals`:** "additional" markets, available only on `GET /v4/sports/{sport}/events/{eventId}/odds`. That endpoint returns a single event object, and costs "[number of unique markets returned] x [number of regions]".
- **Coverage warning on that page:** "additional markets are currently limited to US sports and selected bookmakers". Soccer player props are limited to US bookmakers and EPL, Ligue 1, Bundesliga, Serie A, LaLiga and MLS, so they are not requested.
- **`double_chance`:** listed under "Other soccer betting markets" with no featured/additional label and no stated outcome format. It is requested together with `btts`, and outcome names are classified by tolerant rules ("1X", "Home/Draw", "<Home> or Draw", "Draw or <Away>", "<Home> or <Away>"). Anything else is ignored.
- **What is implemented:** one per-event request `markets=btts,double_chance&regions=eu` that fills only missing `MarketOdds.btts` (Yes→over, No→under) and `doubleChance` (1X, 12, X2).
  - Cost 0–2 credits; 2 are reserved before the call and the server's `x-requests-used` header corrects the count.
  - Cached 3 h.
  - Only for kickoffs within the next 72 h, only while more than 200 credits remain this month, and only when the existing odds lack BTTS or double chance. With an API-Football Pro key, its odds normally already include both, so no call is made.
  - Nothing is derived: if eu books don't price these markets, they stay null and a warning says so.
- **`quotas()`:** now shows credits left, credits used this month, and the cost of each call type.

### Quota cost per scan (fresh cache, per fixture unless noted)
- **Pro (API-Football):**
  - odds 1, form 2, team stats 2, recent fixture stats ≤ 10, injuries 1, coaches 2, head-to-head 1, predictions 1, lineups 0–1, plus once per league: standings 1 (12 h) and top scorers 1 (24 h). That is about 21 requests per new fixture.
  - A repeat scan the same day costs about 0–3 (odds every 30 min, injuries every 6 h).
  - The Odds API is usually 0 (fallback only).
- **Free (API-Football plan-blocked):**
  - API-Football: 0. Season-keyed requests are refused locally; fixtures come from elsewhere.
  - The Odds API: fixture list 0, odds 2 per competition per 30 min, BTTS/DC ≤ 2 per fixture within 72 h, result 2 per settled fixture.
  - Example: a Nations League scan with 8 fixtures is about 18 credits fresh and about 0 when repeated within 30 min / 3 h.
  - football-data.org (where covered): standings 1 per competition per 12 h, form 2 and head-to-head 1 per fixture (6–24 h cache), within the 10 requests/min limit.
