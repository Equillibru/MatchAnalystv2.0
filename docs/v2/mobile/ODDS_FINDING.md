# Why match quotes show "-" (17 Nov 2026)

Branch `v2/p1-mobile-odds`. Owner on the phone: "The matches don't show any existing quotes when selected." Match detail, market `Match result`: the tiles read `-`; the opened compact row has no odds at all.

## Short answer

**The app reads the right rows in the right way. A tile reads `-` when the fixture has no stored `market` odds row, or when the read failed and the app hid the failure.** Both are now shown honestly (`No quote yet`, or `Odds could not be loaded`). Why the server has no row cannot be seen from the app code and the agent workspace cannot reach Supabase (proxy answers 403 to `kjzxurdwedzorxdmnivj.supabase.co`), so the server side is **read from code, never run**. The one query that decides it is below; Model/Backend (or the PM) should run the existing read-only `odds-audit` mode (Actions, "Model job", mode `odds-audit`, main only; added in `a822234`) or the SQL under "Needed from the server".

The leading server-side causes, most likely first (all from `model/server/*.py` and `docs/v2/model/PILOT_DATA_PLAN.md`):

1. **`ODDS_API_KEY` is not set as a repository secret.** `docs/v2/model/HANDOFF.md` says the key was "not yet added" and that a missing provider key skips the provider. `jobs.ingest_odds` then logs `The Odds API: no key, skipped` and writes nothing, so `odds_snapshots` has no `market` row for any fixture and **every** quote is missing. This matches "no match shows any quote".
2. **Odds are looked up late by design.** `governor.odds_due` only calls the provider for a sport when a match cluster starts within 48 hours, at three anchors per match week (PILOT_DATA_PLAN 2.2). A match further away has no row yet. The app lists the next 60 matches, so on "All leagues" most rows are legitimately without a quote.
3. **No row is written when the provider response is thin.** `markets.build_market` returns nothing when Pinnacle has no complete 1X2 and fewer than three other bookmakers do; `write_market` only runs for `scheduled` fixtures that carry an `odds_api_id`. A fixture created from football-data that never got matched to an Odds API event has no `odds_api_id`.
4. **Competitions without an Odds API key** (`odds_api_sport_key` empty: Romania, Africa Cup qualifiers) never get odds.
5. **Credits spent** (under 60 left only scores are fetched).

Update 18 Nov: once the server builds the `market` row from API-Football (contract, Model and Data proposal), double chance and Both teams to score carry real quotes and their tiles show them; the text below describes the earlier state. Before that: they never had a stored quote: the job stores only `match_result` and `total_goals` (the provider's bulk call carries nothing else; PILOT_DATA_PLAN section 3). Those tiles will say `No quote yet` / `Not quoted for this market.` even when 1X2 quotes exist. That is data, not a bug.

## What was checked in the app (read path)

| Question | Answer | Where |
| --- | --- | --- |
| Table and filter | `GET /rest/v1/odds_snapshots?select=fixture_id,prices,fetched_at,last_seen_at&bookmaker=eq.market&fixture_id=in.(...)&order=fetched_at.desc`, 80 ids per call | `SupabaseApi.marketOdds` |
| Right row kind? | Yes. `odds_snapshots.bookmaker = 'market'` holds **payout odds** (`source = 'derived'`, `basis` pinnacle or median). The other thing called "market" is `forecasts.kind = 'market'` (de-vigged **probabilities**, no odds). The app never reads the forecast kind: `current_forecasts` is read with `kind=eq.blend` only. No confusion in the code | `SupabaseApi.upcoming`, SCHEMA/CONTRACT, `jobs.write_market` |
| Column names | `fixture_id`, `prices`, `fetched_at`, `last_seen_at`, `bookmaker` all exist in `0001_init.sql`; `prices` keys `match_result.{1,X,2}`, `total_goals.2.5.{over,under}` equal what `markets.build_market` writes and what `SupabaseParsers.parseOddsPrices` reads (new unit test parses the documented shape end to end) | `0001_init.sql` 187-200, `markets.py` |
| Read right | `grant select on public.odds_snapshots to authenticated` plus policy `odds_snapshots_read ... using (true)` (all signed-in users). No column grant is withheld on this table (the F-11 column grants are on `bet_legs` and `ledger_entries` only). The app sends the user's token and the publishable key | `0001_init.sql` 1936, 2003 |
| Freshness hiding | None. The app never dropped a row for age. The server's 36 hour rule (`odds_are_fresh`, on `last_seen_at`) only makes `place_bet` answer `ODDS_STALE` | `API_CONTRACT.md`, `0001_init.sql` 1164 |
| Newest row wins | Rows come newest first; the first per fixture is kept. A 1000-row server cap would only matter with hundreds of snapshots in one batch; with 80 ids and a handful of rows each it does not | `parseMarketOdds` |

## App-side defects found and fixed

| # | Defect | Effect | Fix |
| --- | --- | --- | --- |
| 1 | `upcomingFixtures` wrapped the odds read in `catch (e: Exception) { emptyMap() }` | Any failure (network blip on the second call, 4xx/5xx, bad JSON) looked exactly like "no odds": every tile `-`, no message | The failure is kept (`SupabaseApi.Upcoming.oddsError`, `ServerMatches.State.oddsError`); match detail then says `Odds could not be loaded just now. Tap Refresh matches on the Matches tab.` |
| 2 | A missing quote was printed as `-` | Unreadable, looks like a bug | `No quote yet` (tile) and a one-line reason |
| 3 | The opened compact row had no odds | Users could not see quotes without opening the match | New `Odds` line aligned under Home / Draw / Away, with age |
| 4 | Market tiles showed only the quote | No way to compare with the forecast | Small `Shared 61%` under the title |
| 5 | Bet-builder leg showed an empty cell until the server had priced it, and no preview of the combined price | Quote vanished exactly when the user looked at the bet | Leg shows the quote it was added at (small label `Quote`) until the server price arrives; `Quotes multiplied` preview for legs in different matches; `Combined odds` label when the server has priced two or more legs |

Not changed: the parser, the query, the key, RLS (all correct as read). Not fixed because it is a decision: Double chance and Both teams to score cannot be added to a bet while they have no quote (existing rule `if (r.odds != null)`), although the contract says the server can price them from the forecast. Owner or Backend should say whether such legs may be added (priced by the model, shown as `Model-priced` as COPY C6 already describes).

## What the user sees now

- Opened row: `Odds   1.85   3.60   4.20` under the same Home / Draw / Away columns and a small `2 h ago` under it. One missing price reads `n/a`; none reads `Odds  No quote yet`. TalkBack: `Odds: home 1.85, draw 3.60, away 4.20, 2 h ago`.
- Match detail, under `Bet on this match`: `Odds as of Fri 09:30 (2 h ago)` (older than 36 hours: `... They may have changed.`), or one reason line when there is no 1X2 quote: `Odds could not be loaded just now...`, `Odds are not available for this competition.`, `Odds are usually added about two days before kickoff.`, or `No bookmaker odds are stored for this match yet. They are looked up a few times a week.` The reason is chosen from facts the phone has (failed read, competition without an odds source, kickoff more than 48 hours away); it never guesses.
- Each market tile: title, `Shared 61%`, the quote in bold (or muted `No quote yet`); a market the provider does not quote adds `Not quoted for this market.`.
- Bet builder: each leg shows its quote; combined price as above. Nothing is estimated: a price of 1.00 or less, or none, counts as no quote.

What a quote is: Pinnacle's own decimal price when the response has a complete Pinnacle 1X2, otherwise the per-outcome **lower median** of at least three other bookmakers (`markets.COST_NOTE`). It is not an average and not de-vigged. The `basis` column says which; the app does not show it yet (offered below).

## Needed from the server (not done here; no server code or migration touched)

1. Find out which cause applies. Either run the Actions workflow "Model job" with mode `odds-audit` on main (database only, no credits), or run in the SQL editor:

```sql
-- 1. Is anything stored? (0 rows = causes 1 or 3)
select count(*) as rows, count(distinct fixture_id) as fixtures, max(last_seen_at) as newest
from public.odds_snapshots where bookmaker = 'market';

-- 2. Upcoming fixtures and whether each has a stored quote, with the reason columns
select f.id, f.kickoff_at, c.name, c.odds_api_sport_key,
       f.odds_api_id is not null as linked_to_odds_event,
       max(o.last_seen_at) as newest_quote,
       bool_or(o.prices ? 'match_result') as has_1x2
from public.fixtures f
join public.competitions c on c.id = f.competition_id
left join public.odds_snapshots o on o.fixture_id = f.id and o.bookmaker = 'market'
where f.kickoff_at >= now() and f.status = 'scheduled'
group by f.id, c.name, c.odds_api_sport_key
order by f.kickoff_at limit 60;

-- 3. Did the job ever call the provider? (empty = ODDS_API_KEY missing, cause 1)
select purpose, credits, credits_remaining, created_at
from public.api_spend_log where provider = 'the_odds_api' order by created_at desc limit 20;
```

2. If (3) is empty: add the repository secret `ODDS_API_KEY` (the name `.github/workflows/model-job.yml` reads), then run the Model job in `live` mode once. Nothing in the app changes.
3. If rows exist but the app still shows no quotes: ask the owner for a screenshot of match detail, row `About these numbers`: it prints `Odds read failed: Server said <status>: <text>`. Then run `select policyname, roles, cmd from pg_policies where tablename = 'odds_snapshots';` and `select grantee, privilege_type from information_schema.role_table_grants where table_name = 'odds_snapshots';` to confirm `authenticated` can select.
4. Optional, Model/Backend decision: begin looking up odds earlier than 48 hours (more credits per month: PILOT_DATA_PLAN section 2 budget) so that Saturday matches show a quote on Thursday; or add a short per-bookmaker display later. Not needed for this fix.

## Verified and not verified

- Ran: pure-logic tests (`OddsTextTest`, `MatchSortTest`, `MatchDensityTest`, `SupabaseParsersTest`, 53 tests) compiled and run on the JVM with `tools/jvm-check`'s Kotlin compiler. The Compose screens compile only in CI (Gradle).
- Read only: every server file named above, the contract and the pilot data plan.
- Not run: any call to Supabase (blocked from the workspace), the app on a phone.
