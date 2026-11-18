# Bet Analyst v2 — database schema explained (draft)

**Changed on 18 Nov, migration 0006** (additive; still 29 tables, 32 policies): `competitions.display_order` smallint, nullable (sort position of a competition in the
Matches list, ascending; -3 Champions League, -2 Europa League, -1 Conference League, 1 LaLiga, 2 Premier League, 3 Serie A, 4 Bundesliga, 5 Ligue 1, 6 Primeira Liga,
7 Eredivisie, 8 Belgian Pro League, 9 Turkish Super Lig, 10 Greek Super League, 11 Romanian SuperLiga, 20 everything else; null is read as 20). Readable by `authenticated`
through the existing table grant, written by the server only. `app_config.terms_enforced` is now `true` (the column default is `true` too).

**Changed on 18 Nov, migration 0005** (additive; still 29 tables, 32 policies): `competitions.api_football_league_id` (mirrors `api_football_id` by trigger, unique when set),
`competitions.kind` (league / club_cup / national, R2-9). `teams.api_football_id` and `fixtures.api_football_id` were already in 0001 (unique, nulls allowed);
`odds_snapshots.source` was too (`api_football`, `the_odds_api`, `derived`), the `market` composite row rules are unchanged and no unique key spans sources.
`private.grid_valid` allows `tail_mass` up to 0.02 (R2-7). `model_params` v2 (= newest version + `max_tail 0.02`) is inserted only if a version exists.
New RPC `list_my_tournaments()`.

**Changed on 17 Nov, round 3**: functions `price_builder`, `place_bet`, `join_tournament`, `settle_fixture`, `settle_bets`,
`close_tournament`, `close_due_tournaments` (see HANDOFF and API_CONTRACT); `model_params` has no margin key (the margin is
`app_config.model_margin`); `bet_legs.id` and `ledger_entries.id` are not readable by clients (F-11, column grants). Still 29 tables, 32 policies.

**Changed on 16 Nov, round 2** (QA review F-1..F-14; Model change requests CR-1..CR-9). Migration edited in place.

- F-1 a tournament bet is readable by members of that tournament only; a feed share carries practice bets.
- F-2 `fixtures.started_at` latch (trigger): a fixture seen as kicked off stays started; later moves of
  `kickoff_at` or a `postponed` flag do not hide legs or reopen cancel.
- F-3/F-5/F-10 `cancel_bet` refuses a closed or ended tournament (`TOURNAMENT_CLOSED`), tests kickoff
  against the real clock after taking the lock, reports `refunded = null` on a repeat.
- F-4/F-7 `erase_user` revokes invite codes of the user and of tournaments they created, clears
  `invites.created_by`, `api_spend_log.user_id`, resets `profiles.created_at`, deletes reports about their shares.
- F-6 corrections visible only for bets the reader may see. F-9 placeholder name compared with non-letters
  stripped. F-13 `stake_refund` only for a cancelled bet, once, at most the stake. F-14 deferred check: a bet has a leg.
- CR-1/2 grid `{max_goals:10, unit:1e-9, n:11x11 integers summing 1e9, tail_mass}` enforced by the `forecasts` guard,
  with market probabilities recomputed from the grid (1e-9); CR-3 forecast columns and rerun index;
  CR-4 `model_params`; CR-5 provider keys; CR-6 `api_spend_log` credits; CR-7 derived `market` odds row and
  `odds_are_fresh`; CR-9 documented. `forecast_kind` gains `on_device` (optional, labelled).
- Now 29 tables, 2 views, 32 policies.

**Changed on 16 Nov** (owner decisions of 15 Nov; review findings B-1 to B-4). The migration was
edited in place, since nothing is deployed.

- Reveal is leg by leg: `private.leg_started`, `bet_started`, `bet_visibility`, `can_see_leg`
  replace `bet_revealed`; new read function `get_visible_bets`.
- `get_leaderboard` leaves out the stakes of open bets and returns `open_bets` and `is_deleted`.
- Cancel: `cancel_bet`; bet status `cancelled`, `bets.cancelled_at`, ledger type `stake_refund`.
- Account deletion: `erase_user` and a trigger on `auth.users`; `profiles.deleted_at`;
  `profiles.id` no longer cascades from `auth.users`; tournament bets can never be deleted.
- The append-only triggers have no exception; the `betanalyst.account_deletion` flag is gone.
- `private.is_blocked_between(a, b)` became `private.is_blocked_with(other)`.

The schema is `backend/supabase/migrations/0001_init.sql`: 29 tables, 2 views, 32 access
policies, in one Postgres schema. It is a draft; nothing is deployed. Requirement ids refer to
`docs/v2/PRD.md`.

## 1. The tables

| Group | Tables | Serves |
| --- | --- | --- |
| Configuration | `app_config` (one row: margin, leg limit, default odds cap, void delay, Claude cap) | B1, B5, B6, T5 |
| Accounts | `profiles` (name, avatar), `profile_settings` (age and terms timestamps, sharing and copy switches), `admins`, `blocks` | A1–A4, S4 |
| Football data | `competitions`, `teams` (with `image_url`, M6), `fixtures`, `odds_snapshots` | M1, M6 |
| Predictions | `forecasts` (scoreline grid, per-market probabilities, run parameters, closing odds), `model_params`, `match_analyses`, `api_spend_log` | M2, M3, M5 |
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
| Balances and ledger rows cannot be written by clients (T3) | `ledger_entries` has a select grant only and a select policy only. There is no stored balance to edit. A trigger also refuses UPDATE, DELETE and TRUNCATE on the ledger for every role, server included, with no exception. `bets`, `bet_legs`, `settlements`, `tournaments`, `tournament_members` likewise have no client write grant or policy. |
| A tournament bet opens to other members leg by leg, each leg at its own kickoff by server time (S2); the owner always sees it | One function, `private.bet_visibility`, answers `full`, `partial` or `none` for the caller. `bets` and `settlements` need `full` (every leg kicked off). `bet_legs` needs `full`, or `partial` and that leg kicked off. While `partial`, stake, status and the number of hidden legs come from `get_visible_bets`, which never returns the combined odds. "Kicked off" is `private.leg_started`: fixture `scheduled` with `kickoff_at <= now()`, or `live`/`finished`/`abandoned`, or the leg has a result. A postponed or cancelled fixture has not kicked off. |
| Before the first kickoff others learn only that a bet exists; the leaderboard does not reveal a hidden stake (S2) | `get_leaderboard` sums the ledger without the rows of bets that have no kicked-off leg (and of cancelled bets), for every viewer, and returns `open_bets`, a count per member. Other members' ledger rows are not readable. The feed does not list the share of a tournament bet before its first kickoff. |
| A bet can be cancelled by its owner until its first leg kicks off (T4) | `cancel_bet` runs with the owner's id from `auth.uid()`, uses the same `bet_started` test that reveals the bet, and writes a `stake_refund` row. Clients still have no write grant on `bets` or the ledger. |
| A deleted user's tournament history is kept and anonymised (A3) | `erase_user` deletes personal rows and blanks the profile; triggers refuse any UPDATE or DELETE on the ledger and corrections, any UPDATE on settlements, and the DELETE of a tournament bet. |
| Non-members see nothing of a tournament | Policies on `tournaments`, `tournament_competitions`, `tournament_prizes`, `tournament_members` and `corrections` all test membership. `invites` are visible to the creator only. `get_leaderboard` returns no rows to a non-member. |
| Blocked users do not see each other's shared bets (A4) | The feed branch of `bet_visibility`, which the `shares` policy also uses, requires that neither user has blocked the other. A user can see whom they blocked, never who blocked them. |
| Sharing switch (S4) | A feed share only grants access while the sharer's `sharing_enabled` is true; switching it off also marks the user's shares revoked. The tournament-member branch does not look at the switch, so members always see each other's tournament bets, leg by leg, from kickoff. |
| Same probabilities for everyone (M5) | Forecast rows have no user dimension and one read policy for all; the `shadow` forecast is excluded from client reads. |

Reasoning behind the less obvious choices:

- **The leaderboard shows the locked balance, the same to everyone.** A `stake` row is written the
  moment a bet is placed. In the phase 0 draft the leaderboard summed every row, so a member
  watching it saw another's balance fall by exactly the hidden stake (review B-1). Now the sum
  leaves out the rows of open bets, for every viewer including the bet's owner, so the function's
  output does not depend on any open stake at all; that is what the test proves by comparing two
  worlds. The stake comes off at the bet's first kickoff, when the bet locks and the stake is
  shown anyway. The alternative, hiding it from other members only, would give each member a
  different board and ranking; the chosen rule gives one board. The cost: a member's own row can
  be higher than what they can spend. `my_balances` is the spendable figure, and the app should
  show the difference as "in open bets". This choice should be confirmed with the owner.
- **Only a count is shown about hidden bets** (`open_bets`). The count drops when a bet locks or
  is cancelled, so others can tell that one of the two happened, not which bet or how much.
- **Why stake and hidden-leg count are safe to show from the first kickoff, and combined odds are
  not.** See the table and reasoning in `API_CONTRACT.md` section 1. In short: the combined odds
  divided by the visible legs' odds is the price of the hidden legs.
- **Postponed fixtures.** A leg on a `postponed` or `cancelled` fixture has not kicked off even
  if its old time has passed: it stays hidden, its bet (if no other leg has started) stays open
  and can still be cancelled, and its stake stays off the leaderboard. It is revealed when the
  rescheduled match kicks off or when settlement voids the leg after 48 hours. The rule is
  computed from the fixture's current `status` and `kickoff_at`, not stored, so if the feed is
  late in marking a postponement the leg shows from the old time until the feed catches up, and
  then hides again; what was seen in between cannot be unseen (review B-6, still open, low).
- **One test for "locked", "revealed" and "counted".** A bet can be cancelled exactly as long as
  nobody else can see any of it and its stake is off the leaderboard. There is no moment at which
  a bet is visible but can still be withdrawn, or hidden but already deducted.
- **Server time is the start of the request's transaction** (`now()`), for reads and for
  `cancel_bet` alike. Requests are short, so this is the same instant in practice.
- **A block does not hide tournament bets.** Inside a tournament both people joined, bets and the
  leaderboard stay visible from kickoff, otherwise the leaderboard could not be checked. Blocks
  act on the feed and on links. This should be confirmed.
- **Account deletion keeps the row ids.** Ledger rows, bets and memberships point at the user's
  id. Giving them a new id would mean updating ledger rows, which is exactly what review B-3 said
  must be impossible. So the profile row stays as a placeholder under the same id, with the name
  replaced by "Deleted user", and everything personal is deleted around it. The id is random and
  nothing links it to a sign-in record afterwards. If the same id were ever issued again at
  sign-up (not expected; unverified), creating the profile would fail rather than revive the row.
- **A tournament whose creator is deleted has no creator.** `tournaments.creator_id` and the
  member's `creator` role still point at the placeholder, which nobody can sign in as, so
  `private.is_creator` is false for everyone. Whether to pass the role on is an open question.
- **Tournaments cannot be deleted** once they have a ledger row, which is from creation: the
  cascade would hit the append-only trigger. That is intended.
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
| `stake_refund` | + | The owner cancelling an open bet (T4): the stake back, as a new row | `cancel:<bet id>` |
| `payout` | + | Settling a won bet (stake × final odds) or a void bet (stake back) | `payout:<settlement id>` |
| `reversal` | ± | A creator's correction: new payout − old payout | `reversal:<correction id>` |
| `import_adjustment` | ± | One-time v1.3 import only (section 5) | `import:<…>` |

The view `my_balances` gives the caller their own spendable balances by that sum.
`get_leaderboard` gives members the locked balance of every member: the same sum without the rows
of bets none of whose legs has kicked off (section 2). `place_bet` locks the member's `tournament_members` row before it sums the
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
UPDATE and DELETE on `corrections` and `ledger_entries` and UPDATE on `settlements`, for every
role and with no flag to switch them off. A settlement row can be deleted in one case only: with
the practice bet it belongs to, when that bet's owner deletes their account; a tournament bet
cannot be deleted at all. Cancelling a bet (T4) follows the same pattern as a correction: a new
`stake_refund` row, never a change to the `stake` row.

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
