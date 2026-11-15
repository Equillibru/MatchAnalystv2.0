# Bet Analyst v2 — API contract (draft, phase 0)

Status: draft for review by the Mobile, Model and QA agents. Nothing here is deployed.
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
  "status": "pending",              // pending | won | lost | void | cashed_out (cashed_out: imported v1.3 history only)
  "settled_odds": null, "payout": null, "placed_at": time, "settled_at": null,
  "copied_from_bet_id": null, "legs": [BetLeg] }
```

## 2. Table reads

The app may `select` from these; row-level security decides the rows. Embedding
(`select=*,home:teams!home_team_id(*)`) is how a fixture gets its two `Team` objects with `image_url`.

| Table or view | What the caller gets | Req. |
| --- | --- | --- |
| `competitions`, `teams`, `fixtures` | All rows | M1, M6 |
| `odds_snapshots` | All rows; `prices`, `bookmaker`, `source`, `fetched_at`, `last_seen_at` | M1, M2 |
| `current_forecasts` (view) | Latest forecast per fixture and kind (`model`, `market`, `blend`); never `shadow` | M2, M5 |
| `match_analyses` | All rows | M3 |
| `app_config` | The single row of limits | B1, B5, B6 |
| `profiles` | Own row; name and avatar of people the caller shares a tournament with | A2 |
| `profile_settings`, `assistant_settings`, `assistant_profiles` | Own row only | A1, S4, P1, P5 |
| `tournaments`, `tournament_competitions`, `tournament_prizes`, `tournament_members` | Only for tournaments the caller is in | T1, T2 |
| `invites` | Only as creator of the tournament | T1 |
| `bets`, `bet_legs`, `settlements` | Own; fellow members' tournament bets from kickoff; feed-shared bets | S2 |
| `corrections` | For tournaments the caller is in | T7 |
| `ledger_entries`, `my_balances` (view) | Own rows only | T3 |
| `trophies` | Own, and those of people the caller shares a tournament with | T6 |
| `shares` | Own; visible feed shares | S1 |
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
`forecasts.scoreline_table` is `{ "max_goals": 10, "p": [[…],[…]] }` where `p[h][a]` is the
probability of home `h`, away `a` goals, the last index meaning "that many or more", all cells
summing to 1. **This shape is a proposal to be agreed with the Model agent, who produces it.**

One read is a database function, called as `POST /rest/v1/rpc/get_leaderboard`:

```jsonc
// request
{ "p_tournament_id": uuid }
// response: array, empty if the caller is not a member (T6)
[{ "rank": 1, "user_id": uuid, "display_name": "Alice", "avatar_id": 4, "balance": 1250.00,
   "settled_bets": 12, "won_bets": 7, "hit_rate": 0.5833, // number | null when no settled bets
   "staked": 900.00, "returned": 1150.00, "return_pct": 0.2778 }] // number | null
```

Balance is stakes-deducted: a pending bet's stake has already left the balance. Voided bets are
not counted in `settled_bets`, `hit_rate` or `return_pct`.

## 3. Direct writes

| Table | Operation | Columns the app may set | Req. |
| --- | --- | --- | --- |
| `profiles` | update own row | `display_name` (2–24 characters), `avatar_id` (1–64) | A2 |
| `profile_settings` | update own row | `sharing_enabled`, `copying_enabled` | S4 |
| `assistant_settings` | update own row | `risk_appetite` (`cautious`/`balanced`/`bold`), `favourite_competition_ids` (int[]), `favourite_team_ids` (int[]), `preferred_markets` (Market[]), `stake_style` (`flat`/`proportional`/`confidence`), `note` (≤ 500 characters) | P1 |
| `assistant_profiles` | delete own row | — (this is "reset what the assistant learned") | P5 |
| `blocks` | insert / delete own rows | `blocker_id` (must be the caller), `blocked_id` | A4 |

Setting `sharing_enabled` to false withdraws the user's existing feed posts and links at once
(S4). It does not hide tournament bets from fellow members: those are always visible from kickoff.
A block hides each side's shared bets from the other; it does not hide tournament bets or
leaderboard rows inside a tournament both are in.

## 4. Server functions

All are `POST /functions/v1/<name>`. "Errors" lists the codes beyond section 1.

### 4.1 `accept_terms` (A1)

```jsonc
// request
{ "age_confirmed": true, "terms_version": "1" }
// response 200
{ "age_confirmed_at": time, "terms_accepted_at": time, "terms_version": "1", "server_time": time }
```
Errors: `400 AGE_NOT_CONFIRMED` (`age_confirmed` is not `true`), `409 TERMS_VERSION_MISMATCH`
(`details.current_version`). Until this succeeds every other function returns `TERMS_REQUIRED`.

### 4.2 `create_tournament` (T1, T2)

```jsonc
// request
{ "client_request_id": uuid,
  "name": "Winter Cup",                       // 3–40 characters
  "starts_at": time, "ends_at": time,         // ends_at > starts_at, ends_at in the future, at most 366 days apart
  "competition_ids": [3, 7],                  // 1..22, all active
  "starting_balance": 1000.00,                // > 0, ≤ 1,000,000
  "allowed_markets": ["match_result", "btts"],// at least one
  "staking_rule": { "type": "none" },
  //             or { "type": "min_share_until_threshold", "min_stake_share": 0.5, "stake_threshold": 2000.00 }
  //             meaning: while balance < stake_threshold, each stake must be ≥ min_stake_share × balance
  "odds_cap": 500,                            // > 1, ≤ 10000; default 500 when omitted (B6)
  "prizes": [ { "final_rank": 1, "title": "Golden Boot" } ] } // 0..20 entries, title 1–40 characters, no balance value
// response 201
{ "tournament": Tournament, "server_time": time }

// Tournament
{ "id": uuid, "creator_id": uuid | null, "name": "Winter Cup", "starts_at": time, "ends_at": time,
  "status": "open",                           // open | closed
  "starting_balance": 1000.00, "allowed_markets": [Market], "competition_ids": [int],
  "staking_rule": { … as above … }, "odds_cap": 500,
  "prizes": [ { "final_rank": 1, "title": "Golden Boot" } ],
  "member_count": 1, "created_at": time, "closed_at": null }
```
Effects: one transaction creates the tournament, its competitions and prizes, the creator's
membership and the creator's `starting_balance` ledger entry. Rules cannot be changed afterwards
(there is no update function, and a database trigger refuses changes).
Errors: `400 INVALID_REQUEST`, `409 TOO_MANY_TOURNAMENTS` (a user may have 5 open tournaments they
created). A repeated `client_request_id` returns the original tournament with 200.

### 4.3 `create_invite` (T1)

```jsonc
// request
{ "tournament_id": uuid, "expires_at": time | null, "max_uses": int | null }
// response 201
{ "invite": { "id": uuid, "code": "K7QW3MPA", "link": "betanalyst://join/K7QW3MPA",
              "expires_at": null, "max_uses": null, "use_count": 0, "created_at": time }, "server_time": time }
```
Codes are 8 characters from `A–Z` and `2–9` without `I`, `O`, `0`, `1`. The link scheme is a
placeholder for the Mobile agent to settle. Errors: `403 NOT_CREATOR`, `409 TOURNAMENT_CLOSED`.
`revoke_invite { "invite_id": uuid }` → `{ "revoked_at": time }`, same errors.

### 4.4 `preview_invite` and `join_tournament` (T1)

```jsonc
// preview_invite request            // lets the join screen show the rules before joining
{ "code": "K7QW3MPA" }
// response 200
{ "tournament": Tournament, "creator_display_name": "Alice" | null, "already_member": false, "server_time": time }

// join_tournament request
{ "code": "K7QW3MPA" }
// response 200
{ "tournament": Tournament, "balance": 1000.00, "joined_at": time, "server_time": time }
```
Effects of join: membership row plus a `starting_balance` ledger entry, in one transaction.
Joining twice returns the existing membership with 200 and does not credit again.
Errors (both): `404 INVITE_NOT_FOUND` (wrong, revoked or expired code — never distinguished),
`409 INVITE_USED_UP`, `409 TOURNAMENT_CLOSED`, `409 TOURNAMENT_ENDED` (now ≥ `ends_at`),
`409 TOURNAMENT_FULL` (100 members), `429 RATE_LIMITED` (10 wrong codes per hour per user).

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
3. **Kickoff lock**: every leg's `kickoff_at > now()` on the database clock → else `409 FIXTURE_STARTED`.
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
A practice bet skips checks 2, 6 and 7 and writes no ledger entry. A placed bet cannot be edited
or cancelled (see open questions in `HANDOFF.md`).

### 4.7 `share_bet`, `unshare_bet`, `get_shared_bet` (S1, S2, S4)

```jsonc
// share_bet request
{ "bet_id": uuid, "audience": "feed" }      // "feed" | "link"
// response 201 (200 if it already existed)
{ "share": { "id": uuid, "bet_id": uuid, "audience": "feed", "link": null, "created_at": time,
             "visible_from": time | null },  // for a tournament bet before kickoff: the first kickoff (S2)
  "server_time": time }
// for audience "link": "link": "betanalyst://bet/<token>"

// unshare_bet request → { "revoked_at": time }
{ "share_id": uuid }

// get_shared_bet request (opening a link; the opener must be signed in)
{ "token": "…" }
// response 200
{ "sharer": { "user_id": uuid, "display_name": "Alice", "avatar_id": 4 }, "bet": Bet, "can_copy": true, "server_time": time }
```
Errors: `share_bet` — `403 NOT_OWNER`, `409 SHARING_DISABLED` (the caller's switch is off).
`get_shared_bet` — `404 NOT_FOUND` for an unknown or revoked token, when the sharer has turned
sharing off, when either side has blocked the other, **and** for a tournament bet whose first leg
has not kicked off.

### 4.8 `list_feed` (S1, S2)

```jsonc
// request
{ "tournament_id": uuid | null,   // only shares by members of this tournament; null = everyone the caller shares a tournament with
  "before": time | null,          // paging: items shared before this time
  "limit": 20 }                   // 1..50, default 20
// response 200
{ "items": [ { "share_id": uuid, "shared_at": time,
               "sharer": { "user_id": uuid, "display_name": "Alice", "avatar_id": 4 },
               "bet": Bet, "can_copy": true } ],
  "next_before": time | null, "server_time": time }
```
The feed contains feed shares only. It never contains a tournament bet before kickoff, a share by
or to a blocked user, or a share by someone whose sharing is off. The caller's own shares are
included. `can_copy` is false when the sharer's copy switch is off or every leg has kicked off.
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
is off), `409 CONTRADICTORY_LEGS` cannot occur (the source bet was valid).
Known limit accepted by the owner: tournament bets appear at kickoff, so their copies usually have
dropped legs; copying mainly serves practice bets.

### 4.10 `correct_bet` (T7)

```jsonc
// request
{ "bet_id": uuid, "action": "void_bet", "reason": "Wrong score in the feed" } // action: void_bet | resettle; reason 3–280 characters
// response 200
{ "correction": { "id": int, "tournament_id": uuid, "bet_id": uuid, "actor_id": uuid, "action": "void_bet",
                  "reason": "…", "balance_change": -85.00, "created_at": time },
  "bet": Bet, "server_time": time }
```
`void_bet` re-settles the bet as void (stake returned). `resettle` re-runs automatic settlement
against the results now in the database (for a score the feed corrected later). Either way a new
`settlements` row with a higher version is added, one `reversal` ledger entry equal to
new payout − old payout is written for the bet's owner, and a `corrections` row is logged that
every member can read. Nothing is ever edited or deleted. A balance may go below zero as a result.
Errors: `403 NOT_CREATOR`, `409 BET_NOT_SETTLED`, `409 TOURNAMENT_CLOSED`,
`409 NO_CHANGE` (the correction would leave the payout as it is), `404 NOT_FOUND` (practice bet,
or not in the creator's tournament).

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
Errors: `404 NOT_FOUND` unless the caller is that user or shares a tournament with them.

### 4.13 `delete_account` (A3)

```jsonc
// request
{ "confirm": "DELETE" }
// response 200
{ "deleted": true, "server_time": time }
```
Deletes the sign-in account and, by cascade, the profile, settings, assistant data, blocks,
shares, trophies, memberships, bets, legs, settlements and ledger entries of the user. Reports
keep their text with the user ids removed. Tournaments the user created stay for the other
members with no creator (no further corrections are possible in them). The user disappears from
leaderboards. The access token stops working. Errors: `400 CONFIRMATION_REQUIRED`.

## 5. Scheduled jobs

Jobs are server functions with no user; they are started by the scheduler (see `FREE_TIER.md`
for which scheduler) with a secret header, and refuse any other caller. Each run writes a row in
`job_runs`. Every job is safe to run twice and safe to overlap with itself.

| Job | Proposed schedule | What it does |
| --- | --- | --- |
| `job_fetch_fixtures` | Daily, early morning UTC | For each active competition: upsert teams (name, `image_url`, M6), and fixtures for the next 14 days, keyed by the provider's fixture id. A changed kickoff time updates `kickoff_at`. |
| `job_fetch_odds` | Every 3 hours; every 30 minutes for fixtures inside 24 hours of kickoff | Fetch odds for upcoming fixtures. Insert an `odds_snapshots` row only when prices changed; otherwise move `last_seen_at`. The last snapshot seen before kickoff is marked `is_closing` and copied to the fixture's forecasts as closing odds. |
| `job_fetch_results` | Every 10 minutes | For fixtures past kickoff and not finished: update `status`, goals, `match_stats`. |
| `job_settle` | Every 10 minutes, after results | See below (T5). |
| `job_close_tournaments` | Hourly | See below (T6). |
| `job_export_ledger` | Nightly | Export `ledger_entries`, `bets`, `bet_legs`, `settlements`, `corrections`, `tournaments`, `tournament_members`, `trophies` to a dated file outside the database (see `FREE_TIER.md`, backups). |
| Model jobs (owned by the Model agent) | Daily / weekly, from this repository | Insert `forecasts` rows before kickoff; weekly retrain and scoring report. Writes with the service key held as a repository secret. |

Schedules are proposals; the phase 0 data check decides what the API-Football plan's request
allowance supports. Calls are logged in `api_spend_log`.

### `job_settle` (T5)

For every `pending` leg whose fixture is `finished` with goals present: set the leg `won` or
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
rank that has a prize title insert a `trophies` row for each member at that rank; set `status` =
`closed`, `closed_at` = now. **No balance is credited** — a prize is a title shown as a trophy.
