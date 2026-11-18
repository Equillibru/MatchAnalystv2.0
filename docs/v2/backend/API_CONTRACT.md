# Bet Analyst v2 — API contract (draft)

Status: draft for review by the Mobile, Model and QA agents. Migrations 0001 to 0005 are deployed; 0006 is new.

**Changed on 18 Nov, migration 0006**: terms are now **enforced** (`app_config.terms_enforced = true`), and `competitions.display_order` exists (section 2). No function changed.

**Changed on 18 Nov, migration 0005** (details in sections 2, 4.2 to 4.4 and 4.10, which now match the SQL)

- New RPC `list_my_tournaments()` (section 4.2a): the caller's tournaments as flat Tournament objects with `member_count`, `my_role`, `joined_at`, `my_final_rank`.
- New columns, readable by every signed-in user like their tables: `competitions.api_football_league_id` (equal to `api_football_id`), `competitions.kind`
  (`league` | `club_cup` | `national`). `teams.api_football_id` and `fixtures.api_football_id` already existed. `odds_snapshots.source` already existed and
  allows `api_football` (primary), `the_odds_api` (fallback) and `derived` (the `market` row).
- Scoreline grid `tail_mass` limit is 0.02 (was 0.005); every grid valid before is still valid.
- Corrections to this contract: `create_tournament` returns the flat object plus `replayed` (no `{tournament, server_time}` wrapper); `join_tournament` returns
  `{tournament_id, already_member, joined_at, balance}`; `correct_bet` returns `{bet_id, correction_id, balance_change, new_status, already_corrected}`;
  `create_invite` takes `revoke_others`; error codes `NOT_CORRECTABLE` and `TOO_MANY_INVITES` exist; `RATE_LIMITED`, `BET_NOT_SETTLED`, `NO_CHANGE`, `resettle` do not.


**Changed on 17 Nov, migrations 0003 and 0004** (RPC signatures, all `POST /rest/v1/rpc/<name>`, signed-in users only; each returns JSON)

| Function | Parameters (JSON keys) | Returns |
| --- | --- | --- |
| `accept_terms` | `p_age_confirmed` bool, `p_terms_version` text | `{age_confirmed_at, terms_accepted_at, terms_version, server_time}`; errors `AGE_NOT_CONFIRMED`, `TERMS_VERSION_MISMATCH` |
| `list_my_tournaments` (0005) | none | array of the flat Tournament object plus `my_role`, `joined_at`, `my_final_rank`; see 4.2a |
| `create_tournament` | `p_client_request_id` uuid, `p_name`, `p_starts_at`, `p_ends_at`, `p_competition_ids` int[], `p_starting_balance`, `p_allowed_markets` text[], optional `p_staking_rule` (`{"type":"none"}` or `{"type":"min_share_until_threshold","min_stake_share":0.5,"stake_threshold":2000}`), `p_odds_cap` (500), `p_prizes` (`[{"final_rank":1,"title":"..."}]`) | the flat Tournament object (`id, creator_id, name, starts_at, ends_at, status, starting_balance, allowed_markets, competition_ids, staking_rule, odds_cap, prizes, member_count, created_at, closed_at`) plus `replayed`; errors `INVALID_REQUEST` (detail `field`), `TOO_MANY_TOURNAMENTS` |
| `create_invite` | `p_tournament_id`, optional `p_expires_at`, `p_max_uses` (1-100), `p_revoke_others` (true = "New code") | `{invite: {id, code, link, expires_at, max_uses, use_count, created_at}, server_time}`; errors `NOT_FOUND`, `NOT_CREATOR`, `TOURNAMENT_CLOSED`, `TOURNAMENT_ENDED`, `INVALID_REQUEST`, `TOO_MANY_INVITES` |
| `revoke_invite` | `p_invite_id` | `{revoked_at}` |
| `get_invite` | `p_tournament_id` (any member) | `{invite: {...} | null}`, the newest usable code |
| `preview_invite` | `p_code` | `{tournament_id, already_member, tournament: {name, starts_at, ends_at, status, starting_balance, allowed_markets, competitions: [{id, name}], staking_rule, odds_cap, prizes, member_count}, creator_display_name, creator_avatar_id, server_time}`; wrong, revoked, expired code, deleted creator and a block all give `INVITE_NOT_FOUND` |
| `correct_bet` | `p_bet_id`, `p_action` (only `void_bet`), `p_reason` (3-280 characters) | `{bet_id, correction_id, balance_change, new_status, already_corrected}` (a repeat has no `new_status`); creator only, tournament open, bet won or lost, else `NOT_CORRECTABLE` |
| `join_tournament` (unchanged signature) | `p_code` | now also `TERMS_REQUIRED` when enforced, and a block gives `INVITE_NOT_FOUND` |

- Terms (0006): `app_config.terms_enforced` is **on** (and its default is on). `place_bet`, `join_tournament`, `create_tournament` and `create_invite` answer `TERMS_REQUIRED` until `accept_terms(true, <current terms_version>)` has succeeded. `accept_terms`, `preview_invite`, `get_invite`, `list_my_tournaments` and all table reads work without acceptance. **What the app must do on `TERMS_REQUIRED`**: show the terms screen (age 18+ and terms, version from `app_config.terms_version`), call `accept_terms`, then repeat the original call once (it is safe to retry: `place_bet` and `create_tournament` use `client_request_id`). Also call `accept_terms` after every sign-in where `profile_settings.terms_version` differs from `app_config.terms_version` (a new terms version asks everyone again). Accounts created before 0003 are asked once as well. Emergency switch: `update public.app_config set terms_enforced = false`.
- Goals lines (0004): `total_goals` accepts only the lines 0.5, 1.5, 2.5, 3.5, 4.5 (else `INVALID_REQUEST`, detail `leg_no`). Odds that would overflow are limited, not an error.
- 0004 also hides `idempotency_key`, `settlement_id` and `correction_id` of `ledger_entries` from clients.
- Not built: re-settle (only `void_bet`), rate limit on codes and on `create_invite` (needs an edge layer), leaving a tournament, `list_feed`, share and copy.

**Changed on 17 Nov, round 3** (implemented in the migration and tested locally)

- `price_builder`, `place_bet`, `join_tournament` are database functions callable by signed-in users
  (`POST /rest/v1/rpc/<name>`; `place_bet(p_client_request_id, p_tournament_id, p_legs, p_stake, p_expected_odds,
  p_copied_from_bet_id)`, `price_builder(p_legs, p_tournament_id)`, `join_tournament(p_code)`), returning JSON. Legs are
  `{fixture_id, market, selection, line, team_side}`. Errors are exceptions: message = the code of sections 4.4 to 4.6, detail =
  the JSON `details`. A mapping to HTTP statuses is for the edge layer.
- New error `ODDS_STALE` (409): the fixture has no market odds row seen within `freshness_hours` (D4, D5). It applies to every leg on
  that fixture, builders included (stricter than the Model design, which closed single bets only). `MARKET_UNAVAILABLE` also covers count
  markets (no grid for them in the pilot).
- A single-leg group is priced at the odds in the derived `bookmaker = 'market'` row (margin 0) when that row has the selection; the
  `prices` of that row are therefore **odds**, same shape as any bookmaker row. Every other group is `max(1.01, (1/p) x (1 - margin))`
  with `app_config.model_margin`, the only margin (it is not in `model_params`).
- `settle_fixture(fixture_id)`, `settle_bets()`, `close_tournament(id)`, `close_due_tournaments()`: service role only.
- Review F-11: clients cannot read `bet_legs.id` or `ledger_entries.id` (column grants); name the columns, address a leg as
  `(bet_id, leg_no)`. `select *` on those two tables is refused.
- Not in the database functions: the 10-wrong-codes-per-hour limit of `join_tournament`, `preview_invite`, `create_tournament`, `create_invite`.

**Changed on 16 Nov, round 2** (QA F-1..F-14, Model CR-1..CR-9)

- `forecasts.scoreline_table` is now `{ "max_goals": 10, "unit": 1e-9, "n": [[11 integers] x 11], "tail_mass": … }`:
  `n[h][a]` = exactly h home, a away goals (0 to 10), no overflow cell, the 121 integers sum to 1,000,000,000.
  The database refuses any other shape. `market_probabilities` for `model`, `blend`, `shadow` rows must carry
  `match_result`, `double_chance`, `btts`, `total_goals` lines 0.5..4.5 and match the grid within 1e-9. `market` rows have
  no grid. Forecast rows carry `lambda_home`, `lambda_away`, `rho`, `blend_weight`, `basis`, `odds_snapshot_id`, `params_version`.
- A `blend` row exists whenever a grid exists (`basis`: `blend`, `model_only`, `market_only`); bets reference it.
- `odds_snapshots` has a derived series `bookmaker = 'market'` (`source = 'derived'`, `basis` pinnacle or median).
  `public.odds_are_fresh(fixture_id)` is false when that row was last seen more than `freshness_hours` ago
  (default 36): `place_bet` must refuse single bets then (D4, D5). It reads `last_seen_at`, not `fetched_at` (see HANDOFF).
- `cancel_bet` error `TOURNAMENT_CLOSED`; a repeated call returns `refunded: null`.
- Jobs: `job_fetch_odds` follows PILOT_DATA_PLAN 2.2 (governed, about 3 calls per sport per match week, not 30 minutes);
  `job_fetch_results` runs hourly and exits unless a kickoff is within 4 hours.
- The `on_device` forecast kind (v1.3 on-device model, kept by the owner) is allowed, optional, never written by the server.

**Changed on 16 Nov** (owner decisions of 15 Nov; review findings B-1, B-2, B-3)

- Sign-in is Google only (A1). No function or job sends email.
- New: `cancel_bet` (4.14). A bet can be cancelled by its owner until its first leg kicks off.
  Bet status gains `cancelled`; the ledger gains `stake_refund`.
- Tournament bets are revealed **leg by leg**. New object `BetSummary` and new read
  `get_visible_bets` (section 2); `list_feed`, `get_shared_bet` and `copy_bet` follow the same rule.
- Before a bet's first kickoff other members get **only a count**: `open_bets` in `get_leaderboard`.
- `get_leaderboard` `balance` no longer includes the stakes of open bets, for any viewer; new
  fields `open_bets` and `is_deleted`; ties ordered by return, then name.
- One definition of "kicked off" (section 1, Time), including postponed fixtures.
- `delete_account` keeps tournament bets and ledger rows and shows the user as "Deleted user".
- Implemented in the migration and tested locally: `get_leaderboard`, `get_visible_bets`,
  `cancel_bet`, the erasure behind `delete_account`. Everything else is still text only.
Requirement ids refer to `docs/v2/PRD.md`. Table and column names refer to
`backend/supabase/migrations/0001_init.sql`.

## 1. Conventions

**Three ways the app talks to the backend**

| Kind | How | Used for |
| --- | --- | --- |
| Table reads | Supabase data API (`GET /rest/v1/<table>`), filtered by row-level security | Fixtures, odds, forecasts, own bets, tournaments, feed rows |
| Direct writes | Supabase data API, only on the five tables in section 3 | Own profile, switches, assistant settings, blocks |
| Server functions | `POST /functions/v1/<name>` with a JSON body | Everything that touches money, bets, tournaments, shares, reports |

Every request carries the signed-in user's access token (`Authorization: Bearer <jwt>`) and the
project's publishable key (`apikey`). The publishable key is not a secret; no provider key and no
service key is ever in the app. Requests without a signed-in user are refused everywhere.

**Types used below**

| Name | JSON | Notes |
| --- | --- | --- |
| `uuid` | string | Lower-case, hyphenated |
| `int` | number | Whole number |
| `money` | number | At most 2 decimals; virtual currency of the tournament |
| `odds` | number | Decimal odds, at most 4 decimals, always ≥ 1 |
| `prob` | number | 0..1, full double precision (the builder gate compares to 1e-6) |
| `time` | string | ISO-8601 UTC, e.g. `2026-11-21T15:00:00Z` |
| `Market` | string | `match_result`, `double_chance`, `total_goals`, `btts`, `goalkeeper_saves`, `offsides` |
| `T \| null` | | The field is always present; `null` when there is no value |

**Selections per market**

| Market | `selection` | `line` | `team_side` |
| --- | --- | --- | --- |
| `match_result` | `1`, `X`, `2` | null | null |
| `double_chance` | `1X`, `12`, `X2` | null | null |
| `total_goals` | `over`, `under` | required, e.g. `2.5` | null |
| `btts` | `yes`, `no` | null | null |
| `goalkeeper_saves`, `offsides` | `over`, `under` | required | `home`, `away`, or null for the match total |

All results are the 90-minute result (including stoppage time, excluding extra time and penalties).

**Errors.** A failed call returns a non-2xx status and this body. `code` is stable and is what the
app switches on; `message` is plain English fit to show to a user.

```json
{ "error": { "code": "FIXTURE_STARTED", "message": "Arsenal v Chelsea has already kicked off.", "details": { "leg_no": 2 } } }
```

Errors any function may return:

| Status | `code` | Meaning |
| --- | --- | --- |
| 400 | `INVALID_REQUEST` | Body fails validation; `details.field` names the field |
| 401 | `NOT_SIGNED_IN` | Missing or expired token |
| 403 | `TERMS_REQUIRED` | User has not confirmed age and terms (A1); call `accept_terms` first |
| 404 | `NOT_FOUND` | The object does not exist **or the caller may not see it** (the two are never distinguished) |
| 429 | `RATE_LIMITED` | Too many calls; `details.retry_after_seconds` |
| 500 | `INTERNAL` | Unexpected; safe to retry calls that carry a `client_request_id` |

**Time.** Kickoff locks and visibility are decided by the database clock only. The phone's clock
is never trusted. Every function response includes `server_time: time`.

**"Kicked off".** One definition is used for placing, cancelling, revealing and the leaderboard
(`private.leg_started` in the migration). A leg has kicked off when any of these holds:

- its fixture's `status` is `scheduled` and the fixture's current `kickoff_at` ≤ the database clock;
- its fixture's `status` is `live`, `finished` or `abandoned`;
- the leg already has a result (`won`, `lost` or `void`).

A **postponed or cancelled fixture has not kicked off**, whatever its old time says. A leg on it
stays hidden and does not lock the bet until the match gets a new time and that time passes, or
until settlement voids the leg (48-hour rule, section 5); a voided leg counts as kicked off.
A bet is **open** while none of its legs has kicked off, and **locked** from then on.
Known gap: if a match is postponed but the feed still shows it as `scheduled` at the old time,
its legs are treated as kicked off until the feed catches up (review B-6).

**Shared objects**

```jsonc
// Team — M6: image_url is returned wherever a team appears
{ "id": 12, "name": "Arsenal", "short_name": "ARS", "image_url": "https://…/42.png" } // image_url: string | null → show placeholder

// Fixture
{ "id": 9001, "competition_id": 3, "competition_name": "Premier League", "competition_image_url": null,
  "stage": "Regular Season - 12", "kickoff_at": "2026-11-21T15:00:00Z",
  "status": "scheduled",            // scheduled | live | finished | postponed | cancelled | abandoned
  "home": Team, "away": Team, "home_goals": null, "away_goals": null }

// LegInput — what the app sends
{ "fixture_id": 9001, "market": "total_goals", "selection": "over", "line": 2.5, "team_side": null }

// PricedLeg
{ "leg_no": 1, "fixture": Fixture, "market": "total_goals", "selection": "over", "line": 2.5, "team_side": null,
  "price_group": 1,                 // legs of one fixture share a group and are priced together (B3)
  "pricing_source": "bookmaker",    // bookmaker | model
  "probability": 0.5312,            // model probability of this leg alone (B2)
  "bookmaker_odds": 1.85,           // odds | null (latest snapshot)
  "bookmaker_implied_probability": 0.5405, // prob | null
  "odds_fetched_at": "2026-11-20T09:00:00Z", // time | null
  "below_break_even": true }        // M4: probability < 1 / odds used for this leg

// PriceGroup
{ "price_group": 1, "fixture_id": 9001, "pricing_source": "bookmaker", "leg_nos": [1],
  "probability": 0.5312, "odds": 1.85, "margin_applied": 0 }

// Price
{ "legs": [PricedLeg], "groups": [PriceGroup],
  "combined_probability": 0.2101,   // B2
  "uncapped_odds": 4.6250, "odds": 4.6250, "odds_capped": false, "odds_cap": 500, // B6
  "below_break_even": false }

// BetLeg = PricedLeg at placement plus:
{ "…": "…", "odds_at_placement": 1.85, "margin_applied": 0,
  "result": "pending",              // pending | won | lost | void
  "void_reason": null }             // "no_result_48h" | "fixture_cancelled" | "correction" | null

// Bet
{ "id": uuid, "user_id": uuid, "tournament_id": uuid | null,  // null = practice bet
  "is_practice": false, "description": "Arsenal v Chelsea — Over 2.5",
  "stake": 100.00,                  // money | null (practice bets may have no stake)
  "odds_at_placement": 4.6250, "uncapped_odds": 4.6250, "odds_capped": false,
  "combined_probability": 0.2101,
  "status": "pending",              // pending | won | lost | void | cancelled | cashed_out (cashed_out: imported v1.3 history only)
  "settled_odds": null, "payout": null, "placed_at": time, "settled_at": null,
  "cancelled_at": null,             // time when status is cancelled (T4)
  "copied_from_bet_id": null, "legs": [BetLeg] }

// BetSummary — what another person gets of a tournament bet while some of its legs are still hidden (S2)
{ "bet_id": uuid, "user_id": uuid, "tournament_id": uuid,
  "visibility": "partial",          // "partial" | "full"
  "status": "pending",              // pending | lost (a partly hidden bet cannot be won or void)
  "stake": 250.00,
  "legs_total": 2, "legs_hidden": 1,
  "odds_at_placement": null,        // null while visibility is "partial"
  "payout": null, "placed_at": null,// null while visibility is "partial"
  "legs": [BetLeg] }                // only the legs that have kicked off

// User as shown to others. A deleted account (A3) keeps its user_id inside tournaments and is always:
{ "user_id": uuid, "display_name": "Deleted user", "avatar_id": 1, "is_deleted": true }
```

**What others see of a tournament bet (S2, decisions of 15 Nov).** The owner always sees the whole bet.

| Moment | Fellow members (and feed readers, if shared) see |
| --- | --- |
| Before the first leg kicks off | Nothing of the bet. Only `open_bets`, a count per member, in the leaderboard. No legs, no stake, no odds, no time of placement, no feed item |
| From the first kickoff until the last | The legs that have kicked off, each with its own selection, odds and result; the stake; the status; how many legs are still hidden (`BetSummary`). The stake leaves the leaderboard balance at the same moment |
| Once every leg has kicked off | The whole `Bet`, with combined odds, description and settlements |
| Cancelled bet | Nothing, ever |

Why the middle row does not give away hidden legs: the stake is one number chosen by the bettor
and says nothing about a selection; the count of hidden legs names no match. The combined odds,
combined probability, description, pricing detail, payout and settlement are withheld because
each of them would: combined odds divided by the visible legs' odds is the price of the hidden
ones, and with public odds that narrows down the selections. Placement time is withheld because
it hints at which odds were taken. A bet that loses on an early leg shows as `lost` with the
later legs still hidden until their own kickoffs.

## 2. Table reads

The app may `select` from these; row-level security decides the rows. Embedding
(`select=*,home:teams!home_team_id(*)`) is how a fixture gets its two `Team` objects with `image_url`.

| Table or view | What the caller gets | Req. |
| --- | --- | --- |
| `competitions`, `teams`, `fixtures` | All rows. `competitions.api_football_league_id` (= `api_football_id`), `competitions.kind`, `competitions.display_order` (0006: ascending sort position for the Matches list, -3/-2/-1 for Champions/Europa/Conference League, 1-11 for the top leagues, 20 for the rest; null = 20; the app decides when to show the European cups first), `teams.api_football_id`, `fixtures.api_football_id` are readable (0005) | M1, M6 |
| `odds_snapshots` | All rows; `prices`, `bookmaker`, `source` (`api_football` primary, `the_odds_api` fallback, `derived` for the `market` row), `fetched_at`, `last_seen_at` | M1, M2 |
| `current_forecasts` (view) | Latest forecast per fixture and kind (`model`, `market`, `blend`); never `shadow` | M2, M5 |
| `match_analyses` | All rows | M3 |
| `app_config` | The single row of limits | B1, B5, B6 |
| `profiles` | Own row; name and avatar of people the caller shares a tournament with. A deleted member's row has `display_name` "Deleted user", `avatar_id` 1 and `deleted_at` set | A2, A3 |
| `profile_settings`, `assistant_settings`, `assistant_profiles` | Own row only | A1, S4, P1, P5 |
| `tournaments`, `tournament_competitions`, `tournament_prizes`, `tournament_members` | Only for tournaments the caller is in | T1, T2 |
| `invites` | Only as creator of the tournament | T1 |
| `bets`, `settlements` | Own; fellow members' tournament bets once **every** leg has kicked off; feed-shared bets under the same rule (a shared practice bet at once). Never someone else's cancelled bet | S2, T4 |
| `bet_legs` | Own; each leg of a fellow member's (or feed-shared) tournament bet from **its own** kickoff | S2 |
| `corrections` | For tournaments the caller is in | T7 |
| `ledger_entries`, `my_balances` (view) | Own rows only | T3 |
| `trophies` | Own, and those of people the caller shares a tournament with | T6 |
| `shares` | Own; feed shares of bets at least partly visible to the caller (a tournament bet: from its first kickoff) | S1, S2 |
| `blocks` | Rows the caller created | A4 |
| `reports` | Rows the caller created | A4 |

`odds_snapshots.prices` shape (keys absent when the bookmaker has no price):

```json
{ "match_result": { "1": 2.10, "X": 3.40, "2": 3.60 },
  "double_chance": { "1X": 1.30, "12": 1.33, "X2": 1.75 },
  "total_goals": { "2.5": { "over": 1.85, "under": 1.95 } },
  "btts": { "yes": 1.70, "no": 2.05 } }
```

`forecasts.market_probabilities` uses the same keys with probabilities instead of odds.
`forecasts.scoreline_table` is `{ "max_goals": 10, "unit": 1e-9, "n": [[…] x 11], "tail_mass": 1.1e-6 }` where
`n[h][a]` is the probability, in units of 1e-9, of exactly `h` home and `a` away goals (0 to 10, no overflow
cell); the integers sum to exactly 1,000,000,000 (agreed with the Model agent, CR-1). Pricing a builder: sum the
cells that satisfy every leg of a fixture, divide by 1e9, multiply across fixtures; zero is a contradiction.
The database function `private.grid_markets(grid)` returns the market probabilities a grid implies.

Two reads are database functions.

`POST /rest/v1/rpc/get_leaderboard`:

```jsonc
// request
{ "p_tournament_id": uuid }
// response: array, empty if the caller is not a member (T6). The same rows for every member.
[{ "rank": 1, "user_id": uuid, "display_name": "Alice", "avatar_id": 4, "is_deleted": false,
   "balance": 1250.00,          // locked balance, see below
   "open_bets": 2,              // how many bets this member has that no one else can see yet (S2)
   "settled_bets": 12, "won_bets": 7, "hit_rate": 0.5833, // number | null when no settled bets
   "staked": 900.00, "returned": 1150.00, "return_pct": 0.2778 }] // number | null
```

`balance` is the **locked balance**: the ledger sum leaving out the stake (and any refund) of
every bet that is still open, that is, none of whose legs has kicked off. A stake comes off this
number at the bet's first kickoff, the moment the bet can no longer be cancelled and its stake
becomes visible anyway. So the leaderboard cannot be used to read or work out a hidden stake.
The rule is the same for every viewer, the member's own row included: one board, one ranking.
A member's own **spendable** balance, with their open stakes deducted, is `my_balances`; the
difference between the two is "in open bets". `open_bets` is the only thing ever shown about
hidden bets. Voided and cancelled bets are not counted in `settled_bets`, `hit_rate` or
`return_pct`. Ties in `rank` are listed by `return_pct` (highest first, none last), then name.

`POST /rest/v1/rpc/get_visible_bets` — "list tournament bets":

```jsonc
// request: both optional. p_tournament_id narrows to one tournament; p_bet_ids to given bets (the feed uses this)
{ "p_tournament_id": uuid | null, "p_bet_ids": [uuid] | null }
// response: one row per bet the caller may see in full or in part, newest first; own bets included
[{ "bet_id": uuid, "user_id": uuid, "tournament_id": uuid | null, "visibility": "partial", // "partial" | "full"
   "status": "pending", "stake": 250.00, "legs_total": 2, "legs_hidden": 1,
   "odds_at_placement": null, "payout": null, "placed_at": null }]   // filled when visibility is "full"
```
A bet none of whose legs has kicked off is not in the list (for anyone but its owner), and
neither is someone else's cancelled bet. The app builds a `BetSummary` from a row plus the legs it
can read in `bet_legs`; for a `full` row it may read `bets` directly. To show a member's bets in
a tournament: this list, and above it "n open bets, hidden until kickoff" from `open_bets`.

## 3. Direct writes

| Table | Operation | Columns the app may set | Req. |
| --- | --- | --- | --- |
| `profiles` | update own row | `display_name` (2–24 characters), `avatar_id` (1–64) | A2 |
| `profile_settings` | update own row | `sharing_enabled`, `copying_enabled` | S4 |
| `assistant_settings` | update own row | `risk_appetite` (`cautious`/`balanced`/`bold`), `favourite_competition_ids` (int[]), `favourite_team_ids` (int[]), `preferred_markets` (Market[]), `stake_style` (`flat`/`proportional`/`confidence`), `note` (≤ 500 characters) | P1 |
| `assistant_profiles` | delete own row | — (this is "reset what the assistant learned") | P5 |
| `blocks` | insert / delete own rows | `blocker_id` (must be the caller), `blocked_id` | A4 |

Setting `sharing_enabled` to false withdraws the user's existing feed posts and links at once
(S4). It does not hide tournament bets from fellow members: those are always revealed leg by leg from kickoff.
A block hides each side's shared bets from the other; it does not hide tournament bets or
leaderboard rows inside a tournament both are in.

## 4. Server functions

**Correction (17 Nov): the functions below are database functions called as `POST /rest/v1/rpc/<name>`** with a JSON object of the
`p_` parameters listed in the changes at the top (not `/functions/v1`). Errors come back as a database error: message = the code, detail = the JSON `details`.
"Errors" lists the codes beyond section 1.

### 4.1 `accept_terms` (A1)

Sign-in itself is Google only (decision of 15 Nov) and is handled by Supabase Auth, not by a
function here. There is no email-link or password sign-in.

```jsonc
// request
{ "age_confirmed": true, "terms_version": "1" }
// response 200
{ "age_confirmed_at": time, "terms_accepted_at": time, "terms_version": "1", "server_time": time }
```
Errors: `400 AGE_NOT_CONFIRMED` (`age_confirmed` is not `true`), `409 TERMS_VERSION_MISMATCH`
(`details.current_version`). Until this succeeds `place_bet`, `join_tournament`, `create_tournament` and `create_invite` return `TERMS_REQUIRED` (enforced since 0006).

### 4.2 `create_tournament` (T1, T2) — as implemented in 0003

`POST /rest/v1/rpc/create_tournament`, parameters as in the table at the top of this file.

```jsonc
// request (p_ prefix on the wire: p_client_request_id, p_name, ...)
{ "client_request_id": uuid,
  "name": "Winter Cup",                       // 3–40 characters
  "starts_at": time, "ends_at": time,         // ends_at > starts_at, ends_at in the future, at most 366 days apart; start at most a day in the past
  "competition_ids": [3, 7],                  // 1..22 distinct, all active
  "starting_balance": 1000.00,                // > 0, ≤ 1,000,000, 2 decimals
  "allowed_markets": ["match_result", "btts"],// at least one valid market
  "staking_rule": { "type": "none" },         // default
  //             or { "type": "min_share_until_threshold", "min_stake_share": 0.5, "stake_threshold": 2000.00 }
  //             meaning: while balance < stake_threshold, each stake must be ≥ min_stake_share × balance
  "odds_cap": 500,                            // > 1, ≤ 10000; default 500 (B6)
  "prizes": [ { "final_rank": 1, "title": "Golden Boot" } ] } // 0..20 entries, title 1–40 characters, no balance value

// response: ONE FLAT Tournament object plus `replayed` (not wrapped in {tournament: ...}, no server_time)
{ "id": uuid, "creator_id": uuid | null, "name": "Winter Cup", "starts_at": time, "ends_at": time,
  "status": "open",                           // open | closed
  "starting_balance": 1000.00, "allowed_markets": [Market], "competition_ids": [int],
  "staking_rule": { "type": "none" } | { "type": "min_share_until_threshold", "min_stake_share": 0.5, "stake_threshold": 2000.00 },
  "odds_cap": 500,
  "prizes": [ { "final_rank": 1, "title": "Golden Boot" } ],
  "member_count": 1, "created_at": time, "closed_at": null,
  "replayed": false }                         // true when client_request_id was seen before: the original tournament is returned and nothing is written
```
Effects: one transaction creates the tournament, its competitions and prizes, the creator's membership and the creator's `starting_balance` ledger
entry. Rules cannot be changed afterwards (no update function; a trigger refuses changes). The same flat object (plus `my_role`, `joined_at`,
`my_final_rank`) is what `list_my_tournaments` returns per tournament (section 4.2a).
Errors: `INVALID_REQUEST` (`details.field` is one of `name`, `dates`, `competition_ids`, `starting_balance`, `allowed_markets`, `staking_rule`, `odds_cap`, `prizes`),
`TOO_MANY_TOURNAMENTS` (5 open tournaments created per user), `TERMS_REQUIRED` (enforced since 0006), `NOT_SIGNED_IN`.

### 4.2a `list_my_tournaments` (T1) — new in 0005

`POST /rest/v1/rpc/list_my_tournaments`, no parameters, signed-in users only (anon is refused, no session gives `NOT_SIGNED_IN`).

```jsonc
// response: a JSON array (one element per tournament the caller is a member of), newest first (created_at desc)
[ { …the flat Tournament object of 4.2 without `replayed`…,
    "member_count": 12,            // a count only; no other member is named
    "my_role": "creator" | "member",
    "joined_at": time,
    "my_final_rank": int | null } ]  // set when the tournament is closed
```
Only the caller's own tournaments are returned, so other tournaments' member counts do not leak. A tournament the caller left or was never in is not listed.
For a tournament's members use `get_leaderboard`; for one tournament's card the app can also read `tournaments` plus `tournament_members` directly (policies unchanged).

### 4.3 `create_invite`, `revoke_invite`, `get_invite` (T1) — as implemented in 0003

```jsonc
// create_invite request
{ "tournament_id": uuid, "expires_at": time | null, "max_uses": int | null /* 1-100 */, "revoke_others": false /* true = "New code" */ }
// response
{ "invite": { "id": uuid, "code": "K7QW3MPA", "link": "betanalyst://join/K7QW3MPA",
              "expires_at": null, "max_uses": null, "use_count": 0, "created_at": time }, "server_time": time }
```
Codes are 8 characters from `A–Z` and `2–9` without `I`, `O`, `0`, `1` (40 random bits). The link scheme is a placeholder for the Mobile agent to settle.
`revoke_others: true` revokes every other active code of the tournament first. At most 200 invites per tournament.
Errors: `NOT_FOUND` (unknown tournament or the caller is not a member), `NOT_CREATOR`, `TOURNAMENT_CLOSED`, `TOURNAMENT_ENDED`,
`INVALID_REQUEST` (`details.field` `expires_at` or `max_uses`), `TOO_MANY_INVITES` (200 reached), `TERMS_REQUIRED`.
`revoke_invite { "invite_id": uuid }` → `{ "revoked_at": time }` (a repeat keeps the first time); errors `NOT_FOUND`, `NOT_CREATOR`.
`get_invite { "tournament_id": uuid }` (any member) → `{ "invite": { same fields } | null, }` the newest usable code, without `server_time`; `NOT_FOUND` for a non-member.

### 4.4 `preview_invite` and `join_tournament` (T1) — as implemented in 0003

```jsonc
// preview_invite request            // lets the join screen show the rules before joining; writes nothing
{ "code": "K7QW3MPA" }               // case and spaces are ignored
// response
{ "tournament_id": uuid, "already_member": false,
  "tournament": { "name", "starts_at", "ends_at", "status", "starting_balance", "allowed_markets",
                  "competitions": [ { "id": int, "name": text } ],      // note: competitions, not competition_ids; no id and no creator_id inside
                  "staking_rule", "odds_cap", "prizes": [...], "member_count": int },
  "creator_display_name": "Alice", "creator_avatar_id": int, "server_time": time }

// join_tournament request
{ "code": "K7QW3MPA" }
// response
{ "tournament_id": uuid, "already_member": false, "joined_at": time, "balance": 1000.00 }   // no tournament object and no server_time: read the tournament afterwards
```
Effects of join: membership row plus a `starting_balance` ledger entry, in one transaction. Joining twice returns `already_member: true` with the original `joined_at`
and does not credit again.
Errors (both): `INVITE_NOT_FOUND` (wrong, revoked or expired code, a creator who deleted their account, or a block between the caller and the creator: never distinguished),
`INVITE_USED_UP`, `TOURNAMENT_CLOSED`, `TOURNAMENT_ENDED` (now ≥ `ends_at`), `TOURNAMENT_FULL` (100 members), `TERMS_REQUIRED`.
For a caller who is already a member, preview and join skip the closed, ended, used-up and full checks. There is no `RATE_LIMITED` in the database (a rolled-back
call cannot count attempts): limiting wrong codes is for an edge layer.

### 4.5 `price_builder` (B1–B6, P4)

```jsonc
// request
{ "legs": [LegInput],              // 1..20
  "tournament_id": uuid | null,    // null = practice pricing with the default cap
  "explain": false }               // true = add a written explanation (P4, counts against the Claude cap)
// response 200
{ "price": Price,
  "stake_limits": { "balance": 800.00, "min_stake": 400.00, "max_stake": 800.00 } | null, // null for practice
  "explanation": string | null,    // null when explain=false or the monthly cap is reached
  "explanation_unavailable_reason": null, // "monthly_cap_reached" | "provider_error" | null
  "server_time": time }
```

How a price is built (the reference implementation owned by the Model agent is the authority for
the arithmetic; this contract fixes the rules and the fields):

1. Validate every leg (errors below).
2. Group legs by fixture.
3. A group with **one** leg whose selection has a bookmaker price in the latest snapshot is priced
   `bookmaker`: `odds` = that price, `margin_applied` = 0.
4. Every other group (two or more legs in one match, or a market with no bookmaker price) is
   priced `model`: `probability` = joint probability of all its legs read from the fixture's
   current scoreline table (B3); `odds` = `max(1.01, (1 / probability) × (1 − margin))` with
   `margin` = `app_config.model_margin` (default 0.05) (B5).
5. `combined_probability` = product of group probabilities. For a bookmaker-priced group the
   probability is still the model's, so the app can show the gap (M2).
6. `uncapped_odds` = product of group odds; `odds` = `min(uncapped_odds, odds_cap)` where the cap
   is the tournament's, or `app_config.default_odds_cap` for practice (B6). Rounded to 4 decimals.

| Status | `code` | When | `details` |
| --- | --- | --- | --- |
| 400 | `TOO_MANY_LEGS` | More than 20 legs (B1) | `max_legs` |
| 400 | `NO_LEGS` | Empty list | |
| 400 | `DUPLICATE_LEG` | The same leg twice | `leg_nos` |
| 409 | `CONTRADICTORY_LEGS` | Legs in one match that cannot all win, e.g. "Home win" with "X2", or "Under 1.5" with "Both teams to score" (B4). Message names both legs | `leg_nos`, `fixture_id` |
| 409 | `FIXTURE_STARTED` | A leg's fixture has kicked off by server time, or is not `scheduled` | `leg_no`, `fixture_id` |
| 409 | `MARKET_NOT_ALLOWED` | Market not in the tournament's `allowed_markets` | `leg_no` |
| 409 | `COMPETITION_NOT_ALLOWED` | Fixture's competition not in the tournament | `leg_no` |
| 409 | `FIXTURE_OUTSIDE_TOURNAMENT` | Kickoff before `starts_at` or after `ends_at` | `leg_no` |
| 409 | `MARKET_UNAVAILABLE` | No forecast for the fixture yet, or a count market in a competition without reliable statistics | `leg_no` |
| 404 | `NOT_FOUND` | Unknown fixture, or a tournament the caller is not in | |

A group is contradictory when its joint probability is exactly zero in the scoreline table. Legs
where one implies another ("Home win" with "1X") are accepted and priced correctly by the joint
model.

### 4.6 `place_bet` (T3, T4, B1–B6)

```jsonc
// request
{ "client_request_id": uuid,       // generated once per slip; makes retries safe
  "tournament_id": uuid | null,    // null = practice bet
  "legs": [LegInput],
  "stake": 100.00,                 // required for a tournament bet; optional (money | null) for practice
  "expected_odds": 4.6250,         // the `price.odds` the user saw
  "copied_from_bet_id": uuid | null }
// response 201
{ "bet": Bet, "balance": 700.00 | null, "server_time": time } // balance null for practice
```

The server re-prices the legs itself; nothing about price or probability is taken from the app.
Checks, in this order, inside one database transaction that first locks the member's row:

1. Everything `price_builder` checks (same error codes).
2. Tournament is `open` and `starts_at ≤ now < ends_at` → else `409 TOURNAMENT_NOT_OPEN`.
3. **Kickoff lock**: every leg's fixture is `scheduled` with `kickoff_at > now()` on the database
   clock (no leg has kicked off, and no leg is on a postponed or cancelled fixture) → else `409 FIXTURE_STARTED`.
4. **Odds snapshot**: if the server's `odds` ≠ `expected_odds` → `409 ODDS_CHANGED` with
   `details.price` = the new `Price`; nothing is placed and the app asks the user to confirm again.
5. Stake has at most 2 decimals and is > 0 → else `400 INVALID_STAKE`.
6. **Balance**: `stake ≤ balance` → else `409 INSUFFICIENT_BALANCE` (`details.balance`).
7. **Staking rule**: if the rule is `min_share_until_threshold` and `balance < stake_threshold`,
   then `stake ≥ round_up(min_stake_share × balance, 2)` → else `409 STAKE_BELOW_MINIMUM`
   (`details.min_stake`, `details.balance`).
8. Writes the bet, its legs (odds, probability, pricing source, margin, forecast and odds
   snapshot per leg) and one `stake` ledger entry of `−stake`.

A repeated `client_request_id` returns the original bet with **200** and writes nothing.
A practice bet skips checks 2, 6 and 7 and writes no ledger entry. A placed bet cannot be edited.
Its owner can cancel it until its first leg kicks off (`cancel_bet`, 4.14).

### 4.7 `share_bet`, `unshare_bet`, `get_shared_bet` (S1, S2, S4)

```jsonc
// share_bet request
{ "bet_id": uuid, "audience": "feed" }      // "feed" | "link"
// response 201 (200 if it already existed)
{ "share": { "id": uuid, "bet_id": uuid, "audience": "feed", "link": null, "created_at": time,
             "visible_from": time | null },  // for a tournament bet before kickoff: the first kickoff (S2);
                                             // returned to the sharer only, who knows their own bet
  "server_time": time }
// for audience "link": "link": "betanalyst://bet/<token>"

// unshare_bet request → { "revoked_at": time }
{ "share_id": uuid }

// get_shared_bet request (opening a link; the opener must be signed in)
{ "token": "…" }
// response 200
{ "sharer": { "user_id": uuid, "display_name": "Alice", "avatar_id": 4 },
  "bet": Bet | BetSummary,   // BetSummary while some legs of a tournament bet are still hidden
  "can_copy": true, "server_time": time }
```
Errors: `share_bet` — `403 NOT_OWNER`, `409 SHARING_DISABLED` (the caller's switch is off).
`get_shared_bet` — `404 NOT_FOUND` for an unknown or revoked token, when the sharer has turned
sharing off, when either side has blocked the other, for a cancelled bet, **and** for a tournament
bet whose first leg has not kicked off. From the first kickoff a tournament bet is returned as a
`BetSummary` with its kicked-off legs only, and as a full `Bet` once every leg has kicked off.
Cancelling a bet revokes its shares.

### 4.8 `list_feed` (S1, S2)

```jsonc
// request
{ "tournament_id": uuid | null,   // only shares by members of this tournament; null = everyone the caller shares a tournament with
  "before": time | null,          // paging: items shared before this time
  "limit": 20 }                   // 1..50, default 20
// response 200
{ "items": [ { "share_id": uuid, "shared_at": time,
               "sharer": { "user_id": uuid, "display_name": "Alice", "avatar_id": 4 },
               "bet": Bet | BetSummary, "can_copy": true } ],
  "next_before": time | null, "server_time": time }
```
The feed contains feed shares only. It never contains a tournament bet before its first kickoff
(there is **no placeholder item**: the sharer's name with a kickoff time would point at the match),
a cancelled bet, a share by or to a blocked user, or a share by someone whose sharing is off.
A tournament bet enters the feed at its first kickoff as a `BetSummary` carrying only the legs
that have kicked off, gains each further leg at that leg's kickoff, and becomes a full `Bet` at
the last one. A shared practice bet is a full `Bet` from the start. The caller's own shares are
included, always in full. `can_copy` is false when the sharer's copy switch is off or every leg
has kicked off.
Errors: `404 NOT_FOUND` (tournament the caller is not in).

### 4.9 `copy_bet` (S3, S4)

```jsonc
// request — exactly one of the two
{ "bet_id": uuid | null, "token": string | null, "tournament_id": uuid | null } // tournament to price for; null = practice
// response 200, something to copy
{ "result": "ok",
  "legs": [LegInput],                         // ready to load into the builder
  "dropped": [ { "leg_no": 2, "fixture_label": "Lyon v Nice", "reason": "kicked_off" } ],
                                              // reason: kicked_off | fixture_not_open | market_not_allowed | competition_not_allowed
  "price": Price,                             // at current odds, never the original bet's odds
  "source_bet_id": uuid, "message": null, "server_time": time }
// response 200, nothing left
{ "result": "nothing_to_copy", "legs": [], "dropped": [ … every leg … ], "price": null,
  "source_bet_id": uuid, "message": "Every match in this bet has already kicked off, so there is nothing to copy.",
  "server_time": time }
```
Copy places nothing. The app loads `legs` into the builder; the user then calls `place_bet` with
`copied_from_bet_id` = `source_bet_id`. "Nothing to copy" is a normal 200 result, not an error.
Errors: `404 NOT_FOUND` (bet not visible to the caller), `409 COPY_DISABLED` (owner's copy switch
is off).
Copy works only from what the caller can see. Legs of a tournament bet that are still hidden are
neither copied nor listed in `dropped`; a bet with no visible leg is `404 NOT_FOUND`.
Known limit accepted by the owner: a tournament leg appears at its own kickoff, when it can no
longer be bet, so a copied tournament bet has nothing left to place; copying serves practice bets.

### 4.10 `correct_bet` (T7) — as implemented in 0003

```jsonc
// request
{ "bet_id": uuid, "action": "void_bet", "reason": "Wrong score in the feed" } // action: only void_bet; reason 3–280 characters after trimming
// response, first call
{ "bet_id": uuid, "correction_id": int, "balance_change": 85.00, "new_status": "void", "already_corrected": false }
// response, a repeat for a bet already voided by a correction: the first correction, nothing written
{ "bet_id": uuid, "correction_id": int, "balance_change": 85.00, "already_corrected": true }   // no new_status key on a repeat
```
`balance_change` is stake − old payout, the amount of the `reversal` ledger row for the bet's owner: a lost bet gives +stake, a won bet gives
stake − payout (negative). Either way the member ends with exactly the stake back. In one transaction: a new `settlements` row (version + 1, trigger `correction`,
outcome `void`, payout = stake), a `corrections` row that every member who may see the bet can read, the `reversal` ledger row, and the bet becomes `void`.
Nothing is ever edited or deleted. A balance may go below zero as a result. The creator may correct their own bet. `resettle` does not exist (only `void_bet`;
any other action is `INVALID_REQUEST`, `details.field = action`).
**If the creator has deleted their account** the tournament carries on, but nobody holds the creator role: no member can call `correct_bet` in it (`NOT_CREATOR` for
everyone). **Open question for the owner**: leave it so, or pass the creator role to the longest-standing remaining member.
Errors: `NOT_FOUND` (unknown bet, practice bet, or not a member of the bet's tournament), `NOT_CREATOR`, `NOT_CORRECTABLE` (`details.status`: the bet is
pending, void or cancelled; only won or lost bets can be corrected; this replaces the draft's `BET_NOT_SETTLED` and `NO_CHANGE`), `TOURNAMENT_CLOSED`
(checked after the repeat test, so a repeat on a closed tournament still answers with the first correction), `INVALID_REQUEST` (`details.field` `action` or `reason`).

### 4.11 `report_user` (A4)

```jsonc
// request — reported_user_id is required; share_id and tournament_id say what the report is about
{ "reported_user_id": uuid, "share_id": uuid | null, "tournament_id": uuid | null,
  "reason": "offensive_name",      // offensive_name | offensive_content | cheating | other
  "note": "…" | null,              // ≤ 500 characters
  "also_block": true }
// response 201
{ "report_id": int, "blocked": true, "server_time": time }
```
The server stores a snapshot of the reported name or bet with the report. Reports reach the admin
as rows in `reports`, read in the Supabase dashboard; a notification to the admin (for example a
daily email) is not designed yet. Errors: `400 CANNOT_REPORT_SELF`, `404 NOT_FOUND`,
`429 RATE_LIMITED` (20 reports per day). Blocking alone is a direct write (section 3).

### 4.12 `get_profile` (A2)

```jsonc
// request
{ "user_id": uuid }
// response 200
{ "user_id": uuid, "display_name": "Alice", "avatar_id": 4, "member_since": time,
  "record": { "bets": 40, "won": 22, "hit_rate": 0.55, // number | null
              "staked": 5200.00, "returned": 5750.00, "return_pct": 0.1058, // number | null
              "tournaments_played": 3, "tournaments_won": 1 },
  "trophies": [ { "tournament_id": uuid, "tournament_name": "Winter Cup", "final_rank": 1,
                  "title": "Golden Boot", "awarded_at": time } ],
  "blocked_by_me": false, "server_time": time }
```
The lifetime record counts settled (won or lost) **tournament** bets only. Practice bets and
voided bets are excluded. `tournaments_won` counts rank-1 finishes in closed tournaments.
Errors: `404 NOT_FOUND` unless the caller is that user or shares a tournament with them, and
always for a deleted user (their profile is gone; only the "Deleted user" label remains).

### 4.13 `delete_account` (A3)

```jsonc
// request
{ "confirm": "DELETE" }
// response 200
{ "deleted": true, "server_time": time }
```
Deletes the sign-in account (the user's Google sign-in link to this app). Deleting the
`auth.users` row runs `erase_user` in the database, in the same transaction (A3, decision of 15 Nov):

| Removed | Kept, anonymised |
| --- | --- |
| Display name and avatar, age and terms confirmation, sharing and copy switches | Tournament memberships with final rank and balance |
| Assistant settings and everything the assistant learned | Tournament bets, their legs and settlements |
| Practice bets with their legs and settlements | Every ledger row, unchanged |
| Feed shares and links | Corrections made by or to the user |
| Blocks in both directions | The tournaments the user created |
| Reports made by the user and reports about the user | |
| Trophies; admin flag | |

Kept rows still carry the old `user_id`, which now points at a placeholder profile shown
everywhere as "Deleted user" (`is_deleted: true`). No ledger, settlement or bet row is updated
or deleted for this; the ledger has no exception to append-only. A user who was never in a
tournament is removed entirely. The user's still-open tournament bets stay and settle normally.
Tournaments the user created carry on; see `correct_bet` (4.10) for who can correct. The access
token stops working. Errors: `400 CONFIRMATION_REQUIRED`.

Not verified: that a trigger on Supabase's real `auth.users` is permitted and fires on deletion
through the admin interface (tested on a local stand-in only). If it does not, the function must
call `erase_user` itself before deleting the sign-in account; it is safe to call twice.
For review by QA and the owner: the kept `user_id` is a random identifier with no sign-in record,
name or email left behind it, but it is the same identifier the user had while active.

### 4.14 `cancel_bet` (T4)

Implemented as a database function: `POST /rest/v1/rpc/cancel_bet`.

```jsonc
// request
{ "p_bet_id": uuid }
// response 200: one row
[{ "bet_id": uuid, "status": "cancelled",
   "refunded": 100.00,          // money | null for a practice bet
   "balance": 900.00,           // caller's spendable balance in that tournament afterwards | null for a practice bet
   "already_cancelled": false }]
```
Only the bet's owner, and only while the bet is **open**: `pending`, placed in the app, and no leg
kicked off by the database clock (section 1; a leg on a postponed fixture does not lock the bet).
In one transaction, under the same per-member lock as `place_bet`: the bet's `status` becomes
`cancelled` with `cancelled_at`; for a tournament bet one `stake_refund` ledger entry of `+stake`
is added, keyed `cancel:<bet id>` (the original `stake` entry is never changed or removed); the
bet's shares are revoked. Calling again returns `already_cancelled: true` and writes nothing.
A cancelled bet is never shown to anyone else, is ignored by settlement, the leaderboard
statistics and the lifetime record, and drops out of the owner's `open_bets` count.

Errors, raised by the database with these messages: `BET_LOCKED` (a leg has kicked off, or the bet
is settled or imported), `NOT_FOUND` (unknown bet or not the caller's; never distinguished),
`NOT_SIGNED_IN`. Which HTTP status the data API gives each of them was not checked; the app
should switch on the message until a wrapper maps them to the section 1 error body
(`409 BET_LOCKED`, `404 NOT_FOUND`).

## 5. Scheduled jobs

Jobs are server functions with no user; they are started by the scheduler (see `FREE_TIER.md`
for which scheduler) with a secret header, and refuse any other caller. Each run writes a row in
`job_runs`. Every job is safe to run twice and safe to overlap with itself.

| Job | Proposed schedule | What it does |
| --- | --- | --- |
| `job_fetch_fixtures` | Daily, early morning UTC | For each active competition: upsert teams (name, `image_url`, M6), and fixtures for the next 14 days, keyed by the provider's fixture id. A changed kickoff time updates `kickoff_at`. |
| `job_fetch_odds` | Every 3 hours, but spends credits only when the plan in `PILOT_DATA_PLAN` 2.2 says a call is due (CR-8; 30-minute odds would need about 20 times the free credits) | Fetch odds for upcoming fixtures. Insert an `odds_snapshots` row only when prices changed; otherwise move `last_seen_at`. The last snapshot seen before kickoff is marked `is_closing` and copied to the fixture's forecasts as closing odds. |
| `job_fetch_results` | Hourly; exits without calls unless a kickoff is within 4 hours (CR-8) | For fixtures past kickoff and not finished: update `status`, goals, `match_stats`. |
| `job_settle` | Hourly, after results (cadence follows results) | See below (T5). |
| `job_close_tournaments` | Hourly | See below (T6). |
| `job_export_ledger` | Nightly | Export `ledger_entries`, `bets`, `bet_legs`, `settlements`, `corrections`, `tournaments`, `tournament_members`, `trophies` to a dated file outside the database (see `FREE_TIER.md`, backups). |
| Model jobs (owned by the Model agent) | Daily / weekly, from this repository | Insert `forecasts` rows before kickoff; weekly retrain and scoring report. Writes with the service key held as a repository secret. |

Schedules are proposals; the phase 0 data check decides what the API-Football plan's request
allowance supports. Calls are logged in `api_spend_log`.

### `job_settle` (T5)

For every `pending` leg of a `pending` bet (cancelled bets are skipped) whose fixture is `finished` with goals present: set the leg `won` or
`lost` from the 90-minute score (count markets from `match_stats`; a missing statistic leaves the
leg pending).

A leg becomes `void` when:
- its fixture is `cancelled` or `abandoned` (`void_reason` = `fixture_cancelled`); or
- **48 hours** (`app_config.void_after_hours`) have passed since the leg's
  `kickoff_at_placement` and there is still no result (`void_reason` = `no_result_48h`). A match
  postponed past that window is therefore voided, not carried.

A bet is settled as soon as its outcome is certain:
- any leg `lost` → bet `lost`, payout 0;
- all legs `void` → bet `void`, payout = stake;
- every leg `won` or `void`, at least one `won` → bet `won`. If a leg was voided the bet is
  **re-priced without it**: a bookmaker-priced group whose leg is void counts as odds 1; a
  model-priced group is re-priced as the joint probability of its remaining legs from the *same*
  forecast and the *same* margin recorded at placement; `final_odds` = `min(product, odds_cap)`.
  Payout = stake × `final_odds`, rounded to 2 decimals.

Per bet, in one transaction: lock the bet row; if it is no longer `pending`, stop; insert
`settlements` (version 1); for a tournament bet with payout > 0 insert one `payout` ledger entry
keyed `payout:<settlement id>`; update the bet's `status`, `settled_odds`, `payout`, `settled_at`.
Practice bets are settled the same way with no ledger entry.

### `job_close_tournaments` (T6)

For each `open` tournament with `now ≥ ends_at` and no `pending` bets (the 48-hour rule
guarantees this within about 2 days of `ends_at`): rank members by balance, highest first, equal
balances sharing a rank; store `final_rank` and `final_balance` on each membership; for every
rank that has a prize title insert a `trophies` row for each member at that rank who has not
deleted their account (a deleted member keeps the rank, shown as "Deleted user"); set `status` =
`closed`, `closed_at` = now. **No balance is credited** — a prize is a title shown as a trophy.

## Proposal from Model and Data (18 Nov): the `market` odds row built from API-Football (for Backend to confirm, nothing to migrate)

Reasons and rules: `docs/v2/model/API_FOOTBALL_PLAN.md` section 4. The row semantics do not change (`bookmaker = 'market'`, `source = 'derived'`, `basis` pinnacle or median; `prices` are payout odds; the `kind = 'market'` forecast holds de-vigged probabilities). What changes is that, for the 15 competitions API-Football quotes, the row now usually holds all four markets:

```json
{ "match_result":   { "1": 2.60, "X": 3.70, "2": 2.60 },
  "double_chance":  { "1X": 1.50, "12": 1.30, "X2": 1.50 },
  "btts":           { "yes": 1.80, "no": 2.00 },
  "total_goals":    { "0.5": {"over": 1.07, "under": 8.5}, "1.5": {...}, "2.5": {"over": 1.85, "under": 2.02}, "3.5": {...}, "4.5": {...} } }
```

- Key names are exactly those already used by `price_legs`; line keys are the decimal text of the line (`"2.5"`), only 0.5, 1.5, 2.5, 3.5, 4.5. A key is absent when there is no price (the app must treat a missing market or line as "no bookmaker quote, model price").
- `match_result` and `total_goals` may come from Pinnacle while `double_chance` or `btts` come from the median of at least 3 bookmakers (the rule is applied market by market); `basis` describes the 1X2.
- Market forecast `market_probabilities` carry the same keys; `double_chance` values sum to 2, not 1 (overlapping outcomes). The blend reads only `match_result` and `total_goals["2.5"]`.
- Backend: nothing required. Optional: the app may show a real quote for double chance and BTTS whenever `prices` has the key.
