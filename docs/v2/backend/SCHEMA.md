# Bet Analyst v2 — database schema explained (draft, phase 0)

The schema is `backend/supabase/migrations/0001_init.sql`: 28 tables, 2 views, 31 access
policies, in one Postgres schema. It is a draft; nothing is deployed. Requirement ids refer to
`docs/v2/PRD.md`.

## 1. The tables

| Group | Tables | Serves |
| --- | --- | --- |
| Configuration | `app_config` (one row: margin, leg limit, default odds cap, void delay, Claude cap) | B1, B5, B6, T5 |
| Accounts | `profiles` (name, avatar), `profile_settings` (age and terms timestamps, sharing and copy switches), `admins`, `blocks` | A1–A4, S4 |
| Football data | `competitions`, `teams` (with `image_url`, M6), `fixtures`, `odds_snapshots` | M1, M6 |
| Predictions | `forecasts` (scoreline table, per-market probabilities, closing odds), `match_analyses`, `api_spend_log` | M2, M3, M5 |
| Tournaments | `tournaments`, `tournament_competitions`, `tournament_prizes`, `invites`, `tournament_members`, `trophies` | T1, T2, T6 |
| Bets | `bets`, `bet_legs`, `settlements`, `corrections`, `ledger_entries` | B1–B6, T3–T7 |
| Sharing | `shares`, `reports` | S1–S4, A4 |
| Assistant | `assistant_settings`, `assistant_profiles` | P1, P2, P5 |
| Operations | `job_runs` | Settlement success measure |

Choices worth knowing:

- **A profile is two tables.** Postgres access rules work on whole rows. Other people must read a
  user's name and avatar but must not read their switches or confirmation dates, so the public
  part (`profiles`) and the private part (`profile_settings`) are separate rows.
- **Every creator-set rule in T2 is data.** Name, dates, starting balance, allowed markets,
  staking rule (type, minimum share, threshold) and odds cap are columns of `tournaments`;
  competitions and prize titles are child tables. A trigger refuses any later change to them.
- **One `bets` table for tournament and practice bets.** A practice bet is a bet with no
  tournament: it has no ledger entries and no balance, is settled by the same job, is private
  unless shared, and is left out of the lifetime record.
- **Prizes are titles.** `tournament_prizes` holds a title per final rank; closing a tournament
  writes `trophies` rows. No balance is credited.
- **Legs record how they were priced.** Each leg stores its pricing source (bookmaker or model),
  margin, probability and odds at placement, and points at the forecast or odds snapshot used.
  Legs in the same match share a `price_group`; the group's joint price is kept in
  `bets.pricing_detail`. This is what lets settlement re-price a bet after a leg is voided (T5)
  without guessing what the price was.
- **Odds snapshots are stored per change, not per fetch.** One row per fixture and bookmaker each
  time prices change, with all markets in one JSON value. A fetch that finds the same prices only
  updates `last_seen_at`. This is a deliberate saving for the 500 MB free database.
- **Forecasts are write-once.** A trigger refuses a forecast inserted after kickoff (database
  clock) and refuses any later change except attaching closing odds once.
- **Money is exact.** Balances and stakes are `numeric(14,2)`; odds `numeric(12,4)`;
  probabilities are double precision so builder prices can match the reference to 1e-6.

## 2. Who can read and write what

The app connects as the database role `authenticated`. Server functions and jobs connect as
`service_role`, which is not subject to the policies. The migration first revokes every privilege
from the client roles, then grants a short list, then adds the policies. A client therefore needs
both a grant and a policy to touch anything.

| Rule to enforce | How it is enforced |
| --- | --- |
| A user reads and edits only their own profile settings | `profile_settings`: select and update policies on `user_id = auth.uid()`; the update grant covers only the two switches, so the age and terms timestamps can only be set by the server. `profiles`: update policy on own row, grant covers only name and avatar. |
| Balances and ledger rows cannot be written by clients (T3) | `ledger_entries` has a select grant only and a select policy only. There is no stored balance to edit. A trigger also refuses UPDATE and TRUNCATE on the ledger for every role, server included, and refuses DELETE except during account deletion. `bets`, `bet_legs`, `settlements`, `tournaments`, `tournament_members` likewise have no client write grant or policy. |
| A tournament bet is invisible to other members until kickoff by server time (S2); the owner always sees it | `bets`, `bet_legs` and `settlements` are read through one function, `private.can_see_bet`. Owner: always. Fellow member: only when a leg's fixture has `kickoff_at <= now()` on the database clock. The current fixture kickoff is used, so a postponed match stays hidden. |
| Non-members see nothing of a tournament | Policies on `tournaments`, `tournament_competitions`, `tournament_prizes`, `tournament_members` and `corrections` all test membership. `invites` are visible to the creator only. `get_leaderboard` returns no rows to a non-member. |
| Blocked users do not see each other's shared bets (A4) | The feed branch of `can_see_bet` and the `shares` policy both require that neither user has blocked the other. A user can see whom they blocked, never who blocked them. |
| Sharing switch (S4) | A feed share only grants access while the sharer's `sharing_enabled` is true; switching it off also marks the user's shares revoked. The tournament-member branch does not look at the switch, so members always see each other's tournament bets from kickoff. |
| Same probabilities for everyone (M5) | Forecast rows have no user dimension and one read policy for all; the `shadow` forecast is excluded from client reads. |

Reasoning behind the less obvious choices:

- **Other members' ledger rows are hidden, their balance is not.** A `stake` row appears the
  moment a bet is placed; showing it would reveal that a hidden bet exists and its size. So a
  member reads only their own rows, and the leaderboard function returns balances only.
  A falling balance still tells others that a bet was placed, which a leaderboard cannot avoid.
- **A block does not hide tournament bets.** Inside a tournament both people joined, bets and the
  leaderboard stay visible from kickoff, otherwise the leaderboard could not be checked. Blocks
  act on the feed and on links. This should be confirmed.
- **"Kickoff" for a bet with several matches is the first kickoff.** From then the whole bet is
  visible, including legs of later matches, which another member could still back. The stricter
  alternative (reveal each leg at its own kickoff, or the bet at its last kickoff) is a small
  change to one function. This should be confirmed.
- **Link shares are not readable from the table.** Tokens are resolved by a server function, so
  they cannot be listed or guessed through the data API.
- **Helper functions run with the owner's rights.** The policy on `bets` needs to read
  `bet_legs`, and the policy on `bet_legs` needs to read `bets`; done directly, Postgres reports
  infinite recursion. The helpers in the `private` schema break the loop. That schema is not
  exposed through the HTTP API.

## 3. How balances are derived

There is no balance column anywhere. A member's balance in a tournament is

```sql
select sum(amount) from ledger_entries where tournament_id = $1 and user_id = $2;
```

| Entry type | Sign | Written when | Idempotency key |
| --- | --- | --- | --- |
| `starting_balance` | + | Creating or joining a tournament | `start:<tournament id>:<user id>` |
| `stake` | − | Placing a tournament bet | `stake:<bet id>` |
| `payout` | + | Settling a won bet (stake × final odds) or a void bet (stake back) | `payout:<settlement id>` |
| `reversal` | ± | A creator's correction: new payout − old payout | `reversal:<correction id>` |
| `import_adjustment` | ± | One-time v1.3 import only (section 5) | `import:<…>` |

The view `my_balances` gives the caller their own balances; `get_leaderboard` gives all members'
balances to members. `place_bet` locks the member's `tournament_members` row before it sums the
ledger, so two simultaneous bets from the same user cannot both pass the balance check.
Practice bets never appear in the ledger. Check constraints tie the sign of the amount to the
entry type.

## 4. How settlement stays idempotent

The settle job can be run twice, overlap with itself, or crash halfway without paying twice:

1. Each bet is settled in its own transaction that begins by locking the bet row and re-reading
   its status. If it is no longer `pending`, the transaction does nothing.
2. The transaction inserts `settlements (bet_id, version = 1)`. `unique (bet_id, version)` makes a
   second insert fail, which rolls the whole transaction back.
3. The payout ledger entry carries `idempotency_key = 'payout:<settlement id>'`, and the key is
   unique, so even a faulty retry cannot credit twice.
4. Leg results are only ever moved from `pending` to a final value.

A correction (T7) never edits history. It adds a settlement with the next version, one `reversal`
ledger entry for the difference, and a `corrections` row readable by all members. Triggers refuse
UPDATE and DELETE on `settlements`, `corrections` and `ledger_entries`. The single exception is
account deletion (A3): the delete function sets a transaction-local flag that lets the cascade
remove that user's rows.

## 5. One-time import of the owner's v1.3 history

v1.3 keeps everything in a Room database on the phone (`app/schemas/…/1.json`). The import is a
server function fed by a JSON export from the app; it runs once for the owner's account.

| v1.3 Room entity | v2 destination | Notes |
| --- | --- | --- |
| `tournaments` (`TournamentEntity`) | `tournaments` with `is_import = true`, `status = 'closed'`; one `tournament_members` row (owner, creator) | `name`, `startBalance` → `starting_balance`; `createdAt` → `starts_at`; `ends_at` = time of the last bet (or import time). `goalBalance`, `active` and the whole `rulesJson` (`minSingleOdds`, `oneBetAtATime`, …) have no v2 column and are dropped (open point 1 below). v2 staking fields are set to `none`. `allowed_markets` = the distinct markets found in the bets that v2 knows, or `{match_result}` if none. |
| `bets` (`BetEntity`) | `bets` with `origin = 'v1_import'` | `placedAt` → `placed_at`; `description`; `odds` → `odds_at_placement`; `modelProbability` → `combined_probability`; `stake`; `status` PENDING/WON/LOST/VOID/CASHED_OUT → same word in lower case (`cashed_out` exists in v2 only for this); `returnAmount` → `payout`. `suggestionId`, `note`, `balanceAfter` and the untouched original row go into `bets.legacy`. `client_request_id` is derived from the v1 id so a repeated import changes nothing. |
| `bets.legsJson` (`BetLeg` list) | `bet_legs` | `fixtureId` (e.g. `af:678`) → `fixture_id` when the API-Football fixture exists in v2, otherwise `legacy_fixture_ref` with `fixture_id` null; `matchLabel` → `fixture_label`; `kickoff` → `kickoff_at_placement`; `odds`, `probability`, `result`. `pricing_source` = `bookmaker` when `odds` is present, else `model`; `margin_applied` = 0. Legs whose v1 market is not one of the six v2 markets (corners, cards, shots, player markets, team goals, fouls) cannot be stored as legs: the bet is imported with its totals and the original legs stay in `bets.legacy`. |
| derived | `settlements` (`trigger = 'import'`) for every non-pending bet | Keeps imported bets consistent with native ones. |
| derived | `ledger_entries` | `starting_balance`; `stake` per bet; `payout` per bet with a return. Where a bet carries a user-typed `balanceAfter` that differs from the computed balance, one `import_adjustment` entry makes the ledger agree with what the owner recorded. Pending v1 bets are imported as void (stake returned), because v2 cannot settle a leg it has no fixture for. |
| `settled_selections` (`SettledEntity`) | Not imported into the database | Per-phone learning is retired. The export file can be handed to the Model agent as extra evaluation data. |
| `learned_params` | Not imported | Replaced by the shared server model. |
| `scan_requests`, `suggestion_sets`, `schedules` | Not imported | Scans and schedules do not exist in v2. |
| `api_cache`, `api_usage` | Not imported | Phone-side provider cache and counters; the server has `api_spend_log`. |
| Encrypted settings (provider keys, Claude model, active tournament) | Not imported | Keys must not leave the phone or enter the backend from a client. |

Open points on the import (also in `HANDOFF.md`):

1. Whether v1 tournament rules and goal balance need to be kept at all. The table above assumes
   they are dropped; if they must be kept, add a `legacy jsonb` column to `tournaments`.
2. Whether imported tournaments count towards the lifetime record (A2). `is_import` lets
   `get_profile` include or exclude them; the draft contract does not decide.
3. v1.3 fixture ids from football-data.org (`fd:…`) cannot be matched to v2 fixtures; those legs
   keep only their label.
