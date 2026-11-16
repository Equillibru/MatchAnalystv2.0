-- Bet Analyst v2 — initial schema (DRAFT for review, phase 0; not deployed anywhere).
-- Target: Supabase Postgres (15+). Requirement ids (A1..P5) refer to docs/v2/PRD.md.
-- Explanation and reasoning: docs/v2/backend/SCHEMA.md. Server functions: docs/v2/backend/API_CONTRACT.md.
--
-- Access model in one paragraph:
--   * The app talks to the database as the Postgres role `authenticated` (never `anon`).
--   * Row-level security is on for every table. A table with no policy is unreachable by the app.
--   * The app may write directly only to: its own profile, its own switches, its own assistant
--     settings, its own blocks, and new reports. Everything that touches money, bets, tournaments,
--     shares or settlement is written by server functions running as `service_role`
--     (which bypasses row-level security) — requirement T3.
--   * Privileges are revoked from the client roles first and then granted one by one, so that a
--     missing policy is never the only line of defence.

create schema if not exists private;
comment on schema private is
  'Helper functions used by access policies and triggers. Not exposed through the HTTP API.';

-- ---------------------------------------------------------------------------------------------
-- Enumerated types
-- ---------------------------------------------------------------------------------------------
create type public.market_type as enum
  ('match_result', 'double_chance', 'total_goals', 'btts', 'goalkeeper_saves', 'offsides');
create type public.fixture_status as enum
  ('scheduled', 'live', 'finished', 'postponed', 'cancelled', 'abandoned');
create type public.forecast_kind as enum ('model', 'market', 'blend', 'shadow', 'on_device');
create type public.tournament_status as enum ('open', 'closed');
create type public.staking_rule as enum ('none', 'min_share_until_threshold');
create type public.member_role as enum ('creator', 'member');
create type public.bet_status as enum ('pending', 'won', 'lost', 'void', 'cashed_out', 'cancelled');
create type public.bet_origin as enum ('app', 'v1_import');
create type public.leg_result as enum ('pending', 'won', 'lost', 'void');
create type public.pricing_source as enum ('bookmaker', 'model');
create type public.ledger_entry_type as enum
  ('starting_balance', 'stake', 'stake_refund', 'payout', 'reversal', 'import_adjustment');
create type public.settlement_trigger as enum ('auto', 'auto_void_48h', 'correction', 'import');
create type public.correction_action as enum ('void_bet', 'resettle');
create type public.share_audience as enum ('feed', 'link');
create type public.report_reason as enum ('offensive_name', 'offensive_content', 'cheating', 'other');
create type public.report_status as enum ('open', 'resolved', 'dismissed');
create type public.risk_appetite as enum ('cautious', 'balanced', 'bold');
create type public.stake_style as enum ('flat', 'proportional', 'confidence');

-- ---------------------------------------------------------------------------------------------
-- Configuration
-- ---------------------------------------------------------------------------------------------
create table public.app_config (
  id                      boolean primary key default true check (id),
  model_margin            numeric(5,4)  not null default 0.05   check (model_margin >= 0 and model_margin < 1),
  max_legs                smallint      not null default 20     check (max_legs between 1 and 20),
  default_odds_cap        numeric(12,4) not null default 500    check (default_odds_cap > 1),
  void_after_hours        smallint      not null default 48     check (void_after_hours > 0),
  claude_monthly_cap_eur  numeric(8,2)  not null default 8.00   check (claude_monthly_cap_eur >= 0),
  terms_version           text          not null default '1',
  updated_at              timestamptz   not null default now()
);
comment on table public.app_config is
  'Single row of server-wide settings: model margin (B5), leg limit (B1), default odds cap (B6), '
  'void delay (T5), Claude API monthly cap (budget decision), current terms version (A1).';
insert into public.app_config default values;

-- ---------------------------------------------------------------------------------------------
-- Accounts and profiles (A1, A2, A4, S4)
-- ---------------------------------------------------------------------------------------------
create table public.profiles (
  id            uuid primary key,
  display_name  text not null check (char_length(btrim(display_name)) between 2 and 24),
  avatar_id     smallint not null default 1 check (avatar_id between 1 and 64),
  created_at    timestamptz not null default now(),
  deleted_at    timestamptz,
  check (deleted_at is not null or regexp_replace(lower(display_name), '[^a-z]', '', 'g') <> 'deleteduser')
);
comment on table public.profiles is
  'A2: the part of a profile other people may see — display name and preset avatar id (no uploads). id equals '
  'the auth.users id but is deliberately NOT a foreign key with cascade. A3 (decision of 15 Nov): when an account '
  'is deleted, erase_user removes this row unless the user was ever in a tournament; then the row stays as an '
  'anonymous placeholder (display_name ''Deleted user'', avatar 1, deleted_at set) so that kept tournament bets and '
  'ledger rows still point at something, without any of them being updated. A live user cannot take the name '
  '''Deleted user'' (compared with spaces, digits and punctuation stripped, review F-9). The lifetime record is computed, not stored.';

create table public.profile_settings (
  user_id            uuid primary key references public.profiles (id) on delete cascade,
  age_confirmed_at   timestamptz,
  terms_accepted_at  timestamptz,
  terms_version      text,
  sharing_enabled    boolean not null default true,
  copying_enabled    boolean not null default true,
  updated_at         timestamptz not null default now()
);
comment on table public.profile_settings is
  'A1: age (18+) and terms confirmation timestamps, set by the server function accept_terms using server time. '
  'S4: sharing switch (feed posts and links only; it never hides tournament bets from fellow members) and copy switch. '
  'Private to the owner.';

create table public.admins (
  user_id     uuid primary key references public.profiles (id) on delete cascade,
  created_at  timestamptz not null default now()
);
comment on table public.admins is
  'A4: who receives reports. Maintained by hand in the dashboard; no client access at all.';

create table public.blocks (
  blocker_id  uuid not null references public.profiles (id) on delete cascade,
  blocked_id  uuid not null references public.profiles (id) on delete cascade,
  created_at  timestamptz not null default now(),
  primary key (blocker_id, blocked_id),
  check (blocker_id <> blocked_id)
);
comment on table public.blocks is
  'A4: user blocks. A block in either direction hides each side''s shared bets from the other.';
create index blocks_blocked_idx on public.blocks (blocked_id);

-- ---------------------------------------------------------------------------------------------
-- Football reference data (M1, M6)
-- ---------------------------------------------------------------------------------------------
create table public.competitions (
  id               integer generated always as identity primary key,
  api_football_id  integer unique,
  name             text not null,
  country          text,
  is_international boolean not null default false,
  image_url        text,
  has_count_stats  boolean not null default false,
  is_active        boolean not null default true,
  odds_api_sport_key text,
  football_data_code text,
  pilot_status     text check (pilot_status in ('in', 'limited', 'out'))
);
comment on table public.competitions is
  'M1: the covered competitions (22 at launch). has_count_stats marks leagues where saves/offsides '
  'statistics are reliable enough to offer count markets (prediction system section). CR-5: odds_api_sport_key and '
  'football_data_code are the provider keys the ingest job uses (api_football_id is null for most pilot rows); '
  'pilot_status says whether the competition is in, limited or out of the pilot.';

create table public.teams (
  id               integer generated always as identity primary key,
  api_football_id  integer unique,
  football_data_id integer unique,
  odds_api_name    text,
  name             text not null,
  short_name       text,
  country          text,
  is_national      boolean not null default false,
  image_url        text,
  image_checked_at timestamptz
);
comment on table public.teams is
  'M1, M6: teams. image_url is the club badge or country flag from the data feed; null means the '
  'app shows the neutral placeholder. CR-5: football_data_id and odds_api_name are the pilot ingest keys.';

create table public.fixtures (
  id                 bigint generated always as identity primary key,
  api_football_id    bigint unique,
  football_data_id   bigint unique,
  odds_api_id        text,
  competition_id     integer not null references public.competitions (id),
  season             text,
  stage              text,
  home_team_id       integer not null references public.teams (id),
  away_team_id       integer not null references public.teams (id),
  kickoff_at         timestamptz not null,
  status             public.fixture_status not null default 'scheduled',
  home_goals         smallint check (home_goals >= 0),
  away_goals         smallint check (away_goals >= 0),
  match_stats        jsonb,
  result_source      text,
  score_basis        text check (score_basis in ('regular_time', 'unverified')),
  finished_at        timestamptz,
  started_at         timestamptz,
  result_fetched_at  timestamptz,
  updated_at         timestamptz not null default now(),
  check (home_team_id <> away_team_id)
);
comment on table public.fixtures is
  'M1: fixtures of covered competitions. kickoff_at and status together decide the kickoff lock (T4) and '
  'bet visibility (S2), always against the database clock (private.leg_started); a postponed fixture has not kicked off. T5: home_goals/away_goals are the '
  '90-minute result used for settlement; match_stats carries per-team counts (saves, offsides) for count markets. '
  'started_at (review F-2) is a latch set by trigger the first time the fixture is seen as kicked off; once set it '
  'never clears, so moving kickoff_at later or flagging the match postponed afterwards cannot hide a leg again. '
  'CR-5: football_data_id and odds_api_id (unique when set) are the pilot ingest keys; result_source says where the '
  'score came from and score_basis whether it is a verified 90-minute (regular_time) score.';
create unique index fixtures_odds_api_id_key on public.fixtures (odds_api_id) where odds_api_id is not null;
create index fixtures_kickoff_idx on public.fixtures (kickoff_at);
create index fixtures_competition_kickoff_idx on public.fixtures (competition_id, kickoff_at);
create index fixtures_unsettled_idx on public.fixtures (status, kickoff_at) where status <> 'finished';

create table public.odds_snapshots (
  id            bigint generated always as identity primary key,
  fixture_id    bigint not null references public.fixtures (id) on delete cascade,
  source        text not null check (source in ('api_football', 'the_odds_api', 'derived')),
  bookmaker     text not null,
  prices        jsonb not null,
  prices_hash   text not null,
  fetched_at    timestamptz not null default now(),
  last_seen_at  timestamptz not null default now(),
  is_closing    boolean not null default false,
  basis         text check (basis in ('pinnacle', 'median')),
  check ((bookmaker = 'market') = (source = 'derived')),
  check ((bookmaker = 'market') = (basis is not null))
);
comment on table public.odds_snapshots is
  'M1: bookmaker odds with fetch time and source. One row per fixture, source and bookmaker each time the '
  'prices change (prices_hash); an unchanged fetch only moves last_seen_at, which keeps the table small '
  'on the free tier. T4: a bet leg priced from the bookmaker points at the snapshot used. CR-7: bookmaker is the '
  'provider''s bookmaker key, plus one derived series per fixture, bookmaker = ''market'' (source ''derived''): the '
  'de-vigged Pinnacle prices when the response has Pinnacle, else the median of the other bookmakers; basis says which. '
  'The blend and scoring use that row. Freshness (CR-7): odds_are_fresh(fixture) is false when the newest market row '
  'was last seen more than model_params freshness_hours ago; such a fixture is not bettable.';
create index odds_snapshots_fixture_idx on public.odds_snapshots (fixture_id, fetched_at desc);

create table public.model_params (
  version     text primary key,
  created_at  timestamptz not null default now(),
  params      jsonb not null check (jsonb_typeof(params) = 'object'
                and params ?& array['blend_weight', 'rho', 'max_goals', 'freshness_hours'] and not params ? 'margin'),
  note        text
);
comment on table public.model_params is
  'CR-4: versioned model parameters (blend_weight, rho, max_goals, freshness_hours). Append-only: a change '
  'is a new version; forecasts keep the params_version they were made with. Readable by every signed-in user, '
  'written by the service role only. The margin is NOT here: app_config.model_margin is the one margin (owner decision of 16 Nov); '
  'a params document with a margin key is refused.';

-- Scoreline grid and market probabilities (CR-1, CR-2). Pure functions, no table access.
create function private.grid_valid(g jsonb) returns boolean
language plpgsql immutable set search_path = '' as $$
declare r jsonb; c jsonb; total numeric := 0; v numeric; i int; j int;
begin
  if jsonb_typeof(g) is distinct from 'object' then return false; end if;
  if jsonb_typeof(g->'max_goals') is distinct from 'number' or (g->>'max_goals')::numeric <> 10 then return false; end if;
  if jsonb_typeof(g->'unit') is distinct from 'number' or (g->>'unit')::numeric <> 0.000000001 then return false; end if;
  if jsonb_typeof(g->'tail_mass') is distinct from 'number'
     or (g->>'tail_mass')::numeric < 0 or (g->>'tail_mass')::numeric > 0.005 then return false; end if;
  if jsonb_typeof(g->'n') is distinct from 'array' or jsonb_array_length(g->'n') <> 11 then return false; end if;
  for i in 0..10 loop
    r := g->'n'->i;
    if jsonb_typeof(r) is distinct from 'array' or jsonb_array_length(r) <> 11 then return false; end if;
    for j in 0..10 loop
      c := r->j;
      if jsonb_typeof(c) is distinct from 'number' then return false; end if;
      v := (c #>> '{}')::numeric;
      if v < 0 or v <> trunc(v) then return false; end if;
      total := total + v;
    end loop;
  end loop;
  return total = 1000000000;
end;
$$;
comment on function private.grid_valid(jsonb) is
  'CR-1: is this a scoreline grid {max_goals: 10, unit: 1e-9, n: 11x11 non-negative integers summing to exactly '
  '1,000,000,000, tail_mass 0..0.005}? n[h][a] is the probability of exactly h home and a away goals; no overflow cell.';

create function private.grid_markets(g jsonb) returns jsonb
language sql immutable set search_path = '' as $$
  with cells as (
    select (h.i - 1) as hg, (a.j - 1) as ag, (a.v #>> '{}')::numeric as n
    from jsonb_array_elements(g->'n') with ordinality as h(r, i)
    cross join lateral jsonb_array_elements(h.r) with ordinality as a(v, j)),
  lines as (select (x + 0.5)::numeric(2,1) as l from generate_series(0, 4) g(x))
  select jsonb_build_object(
    'match_result', jsonb_build_object(
      '1', round(coalesce(sum(n) filter (where hg > ag), 0) / 1e9, 9),
      'X', round(coalesce(sum(n) filter (where hg = ag), 0) / 1e9, 9),
      '2', round(coalesce(sum(n) filter (where hg < ag), 0) / 1e9, 9)),
    'double_chance', jsonb_build_object(
      '1X', round(coalesce(sum(n) filter (where hg >= ag), 0) / 1e9, 9),
      '12', round(coalesce(sum(n) filter (where hg <> ag), 0) / 1e9, 9),
      'X2', round(coalesce(sum(n) filter (where hg <= ag), 0) / 1e9, 9)),
    'btts', jsonb_build_object(
      'yes', round(coalesce(sum(n) filter (where hg > 0 and ag > 0), 0) / 1e9, 9),
      'no',  round(coalesce(sum(n) filter (where hg = 0 or ag = 0), 0) / 1e9, 9)),
    'total_goals', (select jsonb_object_agg(l::text, jsonb_build_object(
        'over',  round(coalesce((select sum(c.n) from cells c where c.hg + c.ag > l), 0) / 1e9, 9),
        'under', round(coalesce((select sum(c.n) from cells c where c.hg + c.ag < l), 0) / 1e9, 9))) from lines))
  from cells;
$$;
comment on function private.grid_markets(jsonb) is
  'CR-2: the market probabilities a grid implies, each the sum of cells divided by 1e9 and rounded to 9 decimals: '
  'match_result {1,X,2}, double_chance {1X,12,X2}, btts {yes,no}, total_goals lines 0.5..4.5 {over,under}.';

create function private.jsonb_close(p_expected jsonb, p_got jsonb, p_tol numeric) returns boolean
language plpgsql immutable set search_path = '' as $$
declare k text; v jsonb;
begin
  if jsonb_typeof(p_expected) = 'object' then
    if jsonb_typeof(p_got) is distinct from 'object' then return false; end if;
    for k, v in select * from jsonb_each(p_expected) loop
      if not (p_got ? k) or not private.jsonb_close(v, p_got->k, p_tol) then return false; end if;
    end loop;
    return true;
  end if;
  return jsonb_typeof(p_got) = 'number' and abs((p_expected #>> '{}')::numeric - (p_got #>> '{}')::numeric) <= p_tol;
end;
$$;
comment on function private.jsonb_close(jsonb, jsonb, numeric) is
  'CR-2: every key of the expected document is present in the other with a number within the tolerance (extra keys allowed).';

create table public.forecasts (
  id                      bigint generated always as identity primary key,
  fixture_id              bigint not null references public.fixtures (id) on delete cascade,
  kind                    public.forecast_kind not null,
  model_version           text not null,
  scoreline_table         jsonb,
  market_probabilities    jsonb not null,
  created_at              timestamptz not null default now(),
  closing_odds            jsonb,
  closing_odds_snapshot_id bigint references public.odds_snapshots (id) on delete set null,
  closing_recorded_at     timestamptz,
  lambda_home             numeric check (lambda_home > 0),
  lambda_away             numeric check (lambda_away > 0),
  rho                     numeric check (rho > -1 and rho < 1),
  blend_weight            numeric check (blend_weight >= 0 and blend_weight <= 1),
  basis                   text check (basis in ('blend', 'model_only', 'market_only')),
  odds_snapshot_id        bigint references public.odds_snapshots (id) on delete set null,
  params_version          text references public.model_params (version),
  check (basis is distinct from 'model_only' or blend_weight = 0),
  check (basis is distinct from 'market_only' or blend_weight = 1)
);
comment on table public.forecasts is
  'M2, M5, B3: one forecast per fixture, kind and run — scoreline grid plus per-market probabilities, identical for '
  'every user. Prediction system "Scoring": a row can only be inserted before kickoff (trigger) and is immutable '
  'afterwards except that closing odds are attached once. Kinds: model (ratings grid), market (de-vigged bookmaker '
  'probabilities, no grid), blend (what users see; always present when a grid exists, basis says whether odds were '
  'used, CR-9), shadow (the match analyst''s logged adjustment, never shown to clients), on_device (optional, labelled: '
  'the v1.3 on-device learning model, kept by the owner''s decision of 16 Nov; nothing writes it yet, grid optional). '
  'CR-1/CR-2: model, blend and shadow rows carry a valid grid (private.grid_valid) and market_probabilities that match '
  'it within 1e-9 and have every key; market rows carry no grid. CR-3: lambda_home, lambda_away, rho, blend_weight, '
  'basis, odds_snapshot_id (the odds used as input) and params_version make a row reproducible; a unique index on '
  '(fixture_id, kind, odds_snapshot_id, model_version, params_version), nulls equal, makes job reruns insert nothing.';
create unique index forecasts_rerun_key on public.forecasts
  (fixture_id, kind, odds_snapshot_id, model_version, params_version) nulls not distinct;
create index forecasts_fixture_idx on public.forecasts (fixture_id, kind, created_at desc);

create table public.match_analyses (
  id              bigint generated always as identity primary key,
  fixture_id      bigint not null unique references public.fixtures (id) on delete cascade,
  summary         text not null,
  details         jsonb not null default '{}'::jsonb,
  sources         jsonb not null default '[]'::jsonb,
  claude_model    text not null,
  shadow_forecast_id bigint references public.forecasts (id) on delete set null,
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now()
);
comment on table public.match_analyses is
  'M3: one written analysis per fixture (form, ratings, injuries, lineups, short text), stored once and '
  'served to all users.';

create table public.api_spend_log (
  id             bigint generated always as identity primary key,
  provider       text not null check (provider in ('anthropic', 'api_football', 'the_odds_api', 'football_data')),
  purpose        text not null,
  fixture_id     bigint references public.fixtures (id) on delete set null,
  user_id        uuid references public.profiles (id) on delete set null,
  input_tokens   integer,
  output_tokens  integer,
  requests       integer not null default 1,
  cost_eur       numeric(10,5) not null default 0 check (cost_eur >= 0),
  credits        integer check (credits >= 0),
  credits_remaining integer check (credits_remaining >= 0),
  created_at     timestamptz not null default now()
);
comment on table public.api_spend_log is
  'Budget decision (8 euro monthly cap on the Claude API): every paid or metered provider call is logged; '
  'the analyst and assistant functions sum the current month before calling Claude (M3, P4). CR-6: credits and '
  'credits_remaining record the provider''s own usage headers (The Odds API x-requests-last / x-requests-remaining) so the '
  'credit governor reads its own log; football_data calls are logged too. Server only.';
create index api_spend_log_month_idx on public.api_spend_log (provider, created_at);

create table public.job_runs (
  id           bigint generated always as identity primary key,
  job          text not null,
  started_at   timestamptz not null default now(),
  finished_at  timestamptz,
  ok           boolean,
  detail       jsonb
);
comment on table public.job_runs is
  'Operational log of scheduled jobs (fetch, settle, close, export) for the settlement success measure. Server only.';
create index job_runs_job_idx on public.job_runs (job, started_at desc);

-- ---------------------------------------------------------------------------------------------
-- Tournaments (T1, T2, T6)
-- ---------------------------------------------------------------------------------------------
create table public.tournaments (
  id                uuid primary key default gen_random_uuid(),
  creator_id        uuid references public.profiles (id) on delete set null,
  name              text not null check (char_length(btrim(name)) between 3 and 40),
  starts_at         timestamptz not null,
  ends_at           timestamptz not null,
  starting_balance  numeric(14,2) not null check (starting_balance > 0),
  allowed_markets   public.market_type[] not null check (cardinality(allowed_markets) >= 1),
  staking_rule      public.staking_rule not null default 'none',
  min_stake_share   numeric(5,4) check (min_stake_share > 0 and min_stake_share <= 1),
  stake_threshold   numeric(14,2) check (stake_threshold > 0),
  odds_cap          numeric(12,4) not null default 500 check (odds_cap > 1),
  status            public.tournament_status not null default 'open',
  is_import         boolean not null default false,
  created_at        timestamptz not null default now(),
  closed_at         timestamptz,
  check (ends_at > starts_at),
  check ((staking_rule = 'none' and min_stake_share is null and stake_threshold is null)
      or (staking_rule = 'min_share_until_threshold' and min_stake_share is not null and stake_threshold is not null))
);
comment on table public.tournaments is
  'T1, T2: a tournament and every creator-set rule as data — name, dates, starting balance, allowed markets, '
  'staking rule (none, or a minimum share of balance until a threshold), odds cap (B6). Competitions and '
  'prizes are in child tables. Rules are frozen after creation by a trigger; only status/closed_at change (T6).';

create table public.tournament_competitions (
  tournament_id   uuid not null references public.tournaments (id) on delete cascade,
  competition_id  integer not null references public.competitions (id),
  primary key (tournament_id, competition_id)
);
comment on table public.tournament_competitions is 'T2: the competitions a tournament allows bets on.';

create table public.tournament_prizes (
  tournament_id  uuid not null references public.tournaments (id) on delete cascade,
  final_rank     smallint not null check (final_rank between 1 and 20),
  title          text not null check (char_length(btrim(title)) between 1 and 40),
  primary key (tournament_id, final_rank)
);
comment on table public.tournament_prizes is
  'T2: virtual prizes — a title typed by the creator per final rank. A prize has no balance value.';

create table public.invites (
  id             uuid primary key default gen_random_uuid(),
  tournament_id  uuid not null references public.tournaments (id) on delete cascade,
  code           text not null unique check (code ~ '^[A-HJ-NP-Z2-9]{8}$'),
  created_by     uuid references public.profiles (id) on delete set null,
  created_at     timestamptz not null default now(),
  expires_at     timestamptz,
  max_uses       integer check (max_uses > 0),
  use_count      integer not null default 0,
  revoked_at     timestamptz
);
comment on table public.invites is
  'T1: invite codes (also carried in the invite link). Only the creator sees them; joining goes through '
  'the join_tournament server function, so a code cannot be guessed by listing rows.';
create index invites_tournament_idx on public.invites (tournament_id);

create table public.tournament_members (
  tournament_id  uuid not null references public.tournaments (id) on delete cascade,
  user_id        uuid not null references public.profiles (id) on delete cascade,
  role           public.member_role not null default 'member',
  invite_id      uuid references public.invites (id) on delete set null,
  joined_at      timestamptz not null default now(),
  final_rank     smallint,
  final_balance  numeric(14,2),
  primary key (tournament_id, user_id)
);
comment on table public.tournament_members is
  'T1: membership. Membership is what every tournament access rule tests. T6: final_rank and final_balance '
  'are frozen by the close job. The row is also the per-member lock that place_bet takes before checking the balance.';
create index tournament_members_user_idx on public.tournament_members (user_id);

-- ---------------------------------------------------------------------------------------------
-- Bets (B1–B6, T3, T4, S2) — tournament bets and practice bets share these tables
-- ---------------------------------------------------------------------------------------------
create table public.bets (
  id                    uuid primary key default gen_random_uuid(),
  user_id               uuid not null references public.profiles (id) on delete cascade,
  tournament_id         uuid references public.tournaments (id) on delete cascade,
  client_request_id     uuid not null,
  origin                public.bet_origin not null default 'app',
  description           text not null default '',
  stake                 numeric(14,2) check (stake > 0),
  combined_probability  double precision check (combined_probability > 0 and combined_probability <= 1),
  uncapped_odds         numeric(14,4) check (uncapped_odds >= 1),
  odds_at_placement     numeric(12,4) not null check (odds_at_placement >= 1),
  odds_capped           boolean not null default false,
  pricing_detail        jsonb not null default '{}'::jsonb,
  status                public.bet_status not null default 'pending',
  settled_odds          numeric(12,4),
  payout                numeric(14,2) check (payout >= 0),
  placed_at             timestamptz not null default now(),
  settled_at            timestamptz,
  cancelled_at          timestamptz,
  copied_from_bet_id    uuid references public.bets (id) on delete set null,
  legacy                jsonb,
  unique (user_id, client_request_id),
  check (tournament_id is null or stake is not null),
  check ((status = 'cancelled') = (cancelled_at is not null))
);
comment on table public.bets is
  'T3, T4: a bet with the odds recorded at placement (and the uncapped price when the B6 cap bit). '
  'tournament_id null = practice bet: no balance, no ledger rows, settled automatically, private unless shared, '
  'excluded from the lifetime record (owner decision 13 Nov). S2 (decision of 15 Nov): other members read a '
  'tournament bet leg by leg, each leg from its own kickoff by the database clock, and the bet row itself only '
  'when all legs have kicked off. T4: the owner may cancel until the first kickoff (cancel_bet). client_request_id makes placement idempotent. '
  'origin = v1_import and legacy hold the owner''s imported v1.3 history. Written only by server functions.';
create index bets_user_idx on public.bets (user_id, placed_at desc);
create index bets_tournament_idx on public.bets (tournament_id, placed_at desc);
create index bets_pending_idx on public.bets (status) where status = 'pending';

create table public.bet_legs (
  id                         bigint generated always as identity primary key,
  bet_id                     uuid not null references public.bets (id) on delete cascade,
  leg_no                     smallint not null check (leg_no between 1 and 20),
  fixture_id                 bigint references public.fixtures (id),
  legacy_fixture_ref         text,
  fixture_label              text not null,
  kickoff_at_placement       timestamptz not null,
  market                     public.market_type not null,
  selection                  text not null,
  line                       numeric(4,1),
  team_side                  text check (team_side in ('home', 'away')),
  price_group                smallint not null,
  pricing_source             public.pricing_source not null,
  margin_applied             numeric(5,4) not null default 0 check (margin_applied >= 0 and margin_applied < 1),
  probability_at_placement   double precision check (probability_at_placement > 0 and probability_at_placement <= 1),
  odds_at_placement          numeric(12,4) check (odds_at_placement >= 1),
  forecast_id                bigint references public.forecasts (id) on delete set null,
  odds_snapshot_id           bigint references public.odds_snapshots (id) on delete set null,
  result                     public.leg_result not null default 'pending',
  result_at                  timestamptz,
  void_reason                text,
  unique (bet_id, leg_no),
  check (fixture_id is not null or legacy_fixture_ref is not null),
  check (case market
           when 'match_result'  then selection in ('1', 'X', '2') and line is null and team_side is null
           when 'double_chance' then selection in ('1X', '12', 'X2') and line is null and team_side is null
           when 'btts'          then selection in ('yes', 'no') and line is null and team_side is null
           when 'total_goals'   then selection in ('over', 'under') and line is not null and team_side is null
           else                      selection in ('over', 'under') and line is not null
         end)
);
comment on table public.bet_legs is
  'B1–B5, T4: the legs of a bet (at most 20). Each leg records its pricing source (bookmaker or model), the '
  'margin applied, the probability and odds at placement, and the forecast or odds snapshot it was priced from. '
  'Legs of one fixture share a price_group and are priced jointly from that fixture''s scoreline table (B3); '
  'the group price is in bets.pricing_detail. T5: result and void_reason are filled by settlement.';
create index bet_legs_fixture_idx on public.bet_legs (fixture_id) where result = 'pending';

create table public.settlements (
  id             bigint generated always as identity primary key,
  bet_id         uuid not null references public.bets (id) on delete cascade,
  version        smallint not null check (version >= 1),
  trigger        public.settlement_trigger not null,
  outcome        public.bet_status not null check (outcome <> 'pending'),
  final_odds     numeric(12,4) not null check (final_odds >= 1),
  payout         numeric(14,2) not null check (payout >= 0),
  leg_results    jsonb not null,
  reprice_detail jsonb,
  settled_at     timestamptz not null default now(),
  unique (bet_id, version)
);
comment on table public.settlements is
  'T5: one row per settlement of a bet; append-only. Version 1 is the automatic settlement; a correction (T7) '
  'adds a higher version instead of changing a row. The unique (bet_id, version) key is what makes the settle '
  'job safe to run twice. reprice_detail records how the odds were recomputed when a leg was voided.';

create table public.corrections (
  id                      bigint generated always as identity primary key,
  tournament_id           uuid not null references public.tournaments (id) on delete cascade,
  bet_id                  uuid not null references public.bets (id) on delete cascade,
  actor_id                uuid references public.profiles (id),
  action                  public.correction_action not null,
  reason                  text not null check (char_length(btrim(reason)) between 3 and 280),
  previous_settlement_id  bigint references public.settlements (id) on delete set null,
  new_settlement_id       bigint references public.settlements (id) on delete set null,
  balance_change          numeric(14,2) not null default 0,
  created_at              timestamptz not null default now()
);
comment on table public.corrections is
  'T7: the corrections log — who voided or re-settled which bet, why, and the balance effect. Append-only and '
  'readable by every member of the tournament.';
create index corrections_tournament_idx on public.corrections (tournament_id, created_at desc);

create table public.ledger_entries (
  id               bigint generated always as identity primary key,
  tournament_id    uuid not null references public.tournaments (id) on delete cascade,
  user_id          uuid not null references public.profiles (id) on delete cascade,
  entry_type       public.ledger_entry_type not null,
  amount           numeric(14,2) not null,
  bet_id           uuid references public.bets (id) on delete cascade,
  settlement_id    bigint references public.settlements (id) on delete cascade,
  correction_id    bigint references public.corrections (id) on delete cascade,
  idempotency_key  text not null unique,
  created_at       timestamptz not null default now(),
  foreign key (tournament_id, user_id) references public.tournament_members (tournament_id, user_id) on delete cascade,
  check (case entry_type
           when 'starting_balance' then amount > 0 and bet_id is null
           when 'stake'            then amount < 0 and bet_id is not null
           when 'stake_refund'     then amount > 0 and bet_id is not null
           when 'payout'           then amount >= 0 and bet_id is not null and settlement_id is not null
           when 'reversal'         then bet_id is not null and correction_id is not null
           else true
         end)
);
comment on table public.ledger_entries is
  'T3: the append-only ledger. A balance is never stored; it is the sum of a member''s entries in a tournament. '
  'Clients have no write privilege and no write policy; a trigger refuses UPDATE, DELETE and TRUNCATE for every '
  'role, with no exception: account deletion (A3) keeps these rows and anonymises the profile they point at, and a '
  'cancelled bet (T4) gets a compensating stake_refund row. idempotency_key (for example stake:<bet id>, '
  'payout:<settlement id>) makes every server write repeatable without double counting (T5). '
  'Practice bets never produce ledger rows.';
create index ledger_member_idx on public.ledger_entries (tournament_id, user_id);
create index ledger_bet_idx on public.ledger_entries (bet_id);

create table public.trophies (
  id             bigint generated always as identity primary key,
  tournament_id  uuid not null references public.tournaments (id) on delete cascade,
  user_id        uuid not null references public.profiles (id) on delete cascade,
  final_rank     smallint not null,
  title          text not null,
  tournament_name text not null,
  awarded_at     timestamptz not null default now(),
  unique (tournament_id, user_id)
);
comment on table public.trophies is
  'T6 as decided on 13 Nov: closing a tournament awards the creator''s prize title for each final rank as a '
  'trophy on the winner''s profile (A2 "tournaments won"). No balance is credited. The unique key makes the '
  'close job repeatable.';
create index trophies_user_idx on public.trophies (user_id);

-- ---------------------------------------------------------------------------------------------
-- Sharing, feed, reports (S1–S4, A4)
-- ---------------------------------------------------------------------------------------------
create table public.shares (
  id          uuid primary key default gen_random_uuid(),
  bet_id      uuid not null references public.bets (id) on delete cascade,
  user_id     uuid not null references public.profiles (id) on delete cascade,
  audience    public.share_audience not null,
  link_token  text unique check (link_token is null or char_length(link_token) >= 22),
  created_at  timestamptz not null default now(),
  revoked_at  timestamptz,
  unique (bet_id, audience),
  check ((audience = 'link') = (link_token is not null))
);
comment on table public.shares is
  'S1: a bet shared to the feed (seen by people who are in a tournament with the sharer) or by link. '
  'S2: a shared tournament bet is still revealed only leg by leg from kickoff. S4: turning sharing off revokes the rows '
  '(trigger) and blocks new ones. A4: blocked users never see each other''s shares. The feed is this table '
  'read through its access policy.';
create index shares_user_idx on public.shares (user_id, created_at desc);

create table public.reports (
  id                bigint generated always as identity primary key,
  reporter_id       uuid references public.profiles (id) on delete set null,
  reported_user_id  uuid references public.profiles (id) on delete set null,
  share_id          uuid references public.shares (id) on delete set null,
  tournament_id     uuid references public.tournaments (id) on delete set null,
  reason            public.report_reason not null,
  note              text check (char_length(note) <= 500),
  content_snapshot  jsonb,
  status            public.report_status not null default 'open',
  created_at        timestamptz not null default now(),
  resolved_at       timestamptz,
  resolved_by       uuid references public.profiles (id) on delete set null,
  admin_note        text
);
comment on table public.reports is
  'A4: reports of a user, a shared bet or a tournament name. Written through the report_user server function '
  '(which stores a snapshot of the reported content); read by the admin in the dashboard. A reporter can read '
  'back only the fact and status of their own reports.';
create index reports_open_idx on public.reports (status, created_at) where status = 'open';

-- ---------------------------------------------------------------------------------------------
-- Assistant (P1, P2, P5)
-- ---------------------------------------------------------------------------------------------
create table public.assistant_settings (
  user_id                   uuid primary key references public.profiles (id) on delete cascade,
  risk_appetite             public.risk_appetite not null default 'balanced',
  favourite_competition_ids integer[] not null default '{}' check (cardinality(favourite_competition_ids) <= 22),
  favourite_team_ids        integer[] not null default '{}' check (cardinality(favourite_team_ids) <= 30),
  preferred_markets         public.market_type[] not null default '{}',
  stake_style               public.stake_style not null default 'flat',
  note                      text not null default '' check (char_length(note) <= 500),
  updated_at                timestamptz not null default now()
);
comment on table public.assistant_settings is
  'P1: risk appetite, favourite leagues and teams, preferred markets, stake style and a free-text note of at '
  'most 500 characters. Read and written only by the owner; used for ordering and wording, never probabilities (M5).';

create table public.assistant_profiles (
  user_id     uuid primary key references public.profiles (id) on delete cascade,
  learned     jsonb not null default '{}'::jsonb,
  built_from_bets integer not null default 0,
  updated_at  timestamptz not null default now()
);
comment on table public.assistant_profiles is
  'P2, P5: what the assistant has learned about a user (patterns by market, odds range, against-the-model bets). '
  'The owner can read it and reset it by deleting the row; only the server writes it.';

-- ---------------------------------------------------------------------------------------------
-- Helper functions for access rules (SECURITY DEFINER: they read tables without re-entering the
-- policies that call them, which would otherwise recurse; each takes no trust from its caller
-- beyond auth.uid()).
-- ---------------------------------------------------------------------------------------------
create function private.is_member(p_tournament_id uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (select 1 from public.tournament_members m
                 where m.tournament_id = p_tournament_id and m.user_id = (select auth.uid()));
$$;
comment on function private.is_member(uuid) is 'T1: is the caller a member of this tournament?';

create function private.is_creator(p_tournament_id uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (select 1 from public.tournaments t
                 where t.id = p_tournament_id and t.creator_id = (select auth.uid()));
$$;
comment on function private.is_creator(uuid) is 'T1, T7: is the caller the creator of this tournament?';

create function private.shares_tournament_with(p_user_id uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (select 1 from public.tournament_members mine
                 join public.tournament_members theirs using (tournament_id)
                 where mine.user_id = (select auth.uid()) and theirs.user_id = p_user_id);
$$;
comment on function private.shares_tournament_with(uuid) is
  'S1: is the caller in at least one tournament with this user (the feed audience)?';

create function private.is_blocked_with(p_other uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (select 1 from public.blocks b
                 where (b.blocker_id = (select auth.uid()) and b.blocked_id = p_other)
                    or (b.blocker_id = p_other and b.blocked_id = (select auth.uid())));
$$;
comment on function private.is_blocked_with(uuid) is
  'A4: is there a block, in either direction, between the caller and this user? Takes only the other user''s id '
  '(review B-4): a caller cannot ask about a pair of other people.';

create function private.fixture_has_started(p_status public.fixture_status, p_kickoff_at timestamptz,
                                            p_started_at timestamptz, p_now timestamptz)
returns boolean language sql immutable set search_path = '' as $$
  select p_started_at is not null
      or p_status in ('live', 'finished', 'abandoned')
      or (p_status = 'scheduled' and p_kickoff_at <= p_now);
$$;
comment on function private.fixture_has_started(public.fixture_status, timestamptz, timestamptz, timestamptz) is
  'S2, T4: the single rule "this fixture has kicked off" for a given moment: latched, or live/finished/abandoned, or '
  'scheduled with its kickoff time not after that moment. Used with now() for policies and clock_timestamp() for cancel.';

create function private.leg_started(p_fixture_id bigint, p_kickoff_at_placement timestamptz, p_result public.leg_result)
returns boolean
language sql stable security definer set search_path = '' as $$
  select p_result <> 'pending'
      or case when p_fixture_id is null then p_kickoff_at_placement <= now()
              else coalesce((select private.fixture_has_started(f.status, f.kickoff_at, f.started_at, now())
                             from public.fixtures f where f.id = p_fixture_id), false)
         end;
$$;
comment on function private.leg_started(bigint, timestamptz, public.leg_result) is
  'S2, T4 (decisions of 15 Nov): the one definition of "this leg has kicked off", by the database clock (statement '
  'start time, for policies). True when the fixture has the started_at latch (review F-2), or is live, finished or '
  'abandoned, or is scheduled and its current kickoff time has passed, or the leg already has a result (for example '
  'voided after 48 hours). A postponed or cancelled fixture that never started has NOT kicked off, whatever its old '
  'time says: the leg stays hidden until the new kickoff or until settlement voids it. Imported legs with no fixture '
  'use the kickoff time recorded at placement.';

-- Same test against the real clock, for cancel_bet (review F-5): now() is the start of the transaction, so a request
-- that waited for a lock could still cancel after kickoff. Volatile on purpose; not granted to clients.
create function private.leg_started_now(p_fixture_id bigint, p_kickoff_at_placement timestamptz, p_result public.leg_result)
returns boolean
language sql volatile security definer set search_path = '' as $$
  select p_result <> 'pending'
      or case when p_fixture_id is null then p_kickoff_at_placement <= clock_timestamp()
              else coalesce((select private.fixture_has_started(f.status, f.kickoff_at, f.started_at, clock_timestamp())
                             from public.fixtures f where f.id = p_fixture_id), false)
         end;
$$;
comment on function private.leg_started_now(bigint, timestamptz, public.leg_result) is
  'T4, review F-5: leg_started with clock_timestamp() (the moment of the call), used by cancel_bet after it holds the lock.';

create function private.bet_started_now(p_bet_id uuid) returns boolean
language sql volatile security definer set search_path = '' as $$
  select exists (select 1 from public.bet_legs l
                 where l.bet_id = p_bet_id
                   and private.leg_started_now(l.fixture_id, l.kickoff_at_placement, l.result));
$$;
comment on function private.bet_started_now(uuid) is 'T4, review F-5: bet_started against the real clock; cancel_bet only.';

create function private.latch_fixture_started() returns trigger
language plpgsql set search_path = '' as $$
begin
  if tg_op = 'INSERT' then
    if new.started_at is null and new.status in ('live', 'finished', 'abandoned') then
      new.started_at := clock_timestamp();
    end if;
    return new;
  end if;
  if old.started_at is not null then
    new.started_at := old.started_at;                       -- never cleared, never moved
  elsif private.fixture_has_started(old.status, old.kickoff_at, null, clock_timestamp())
     or new.status in ('live', 'finished', 'abandoned') then
    new.started_at := clock_timestamp();                    -- it had started before this change: keep it so
  else
    new.started_at := null;
  end if;
  return new;
end;
$$;
comment on function private.latch_fixture_started() is
  'Review F-2: once a fixture has kicked off (by its old kickoff time or status) a later correction of kickoff_at or '
  'status cannot make it "not started": started_at is set once and kept. A fixture that never started and is moved '
  'later or postponed stays hidden as decided on 15 Nov.';
create trigger fixtures_latch_started before insert or update on public.fixtures
  for each row execute function private.latch_fixture_started();

create function private.bet_started(p_bet_id uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (select 1 from public.bet_legs l
                 where l.bet_id = p_bet_id
                   and private.leg_started(l.fixture_id, l.kickoff_at_placement, l.result));
$$;
comment on function private.bet_started(uuid) is
  'S2, T4: has at least one leg of this bet kicked off? Until then the bet is "open": its owner may cancel it, '
  'other members learn only that it exists, and its stake is left out of the leaderboard. From then it is locked.';

create function private.bet_visibility(p_bet_id uuid) returns text
language sql stable security definer set search_path = '' as $$
  select case
           -- the owner always sees their own bet in full
           when b.user_id = (select auth.uid()) then 'full'
           -- T4: a cancelled bet is never shown to anyone else
           when b.status = 'cancelled' then 'none'
           -- audience: fellow members of the bet's tournament (whatever the sharing switch says), or
           -- S1/S4/A4 readers of a live feed share: in a tournament with the sharer, not blocked either way
           -- (review F-1: a tournament bet is for that tournament's members only; a feed share carries practice bets)
           when not (case when b.tournament_id is not null then private.is_member(b.tournament_id)
                          else (exists (select 1 from public.shares s
                                        join public.profile_settings ps on ps.user_id = s.user_id
                                        where s.bet_id = b.id and s.audience = 'feed'
                                          and s.revoked_at is null and ps.sharing_enabled)
                                and private.shares_tournament_with(b.user_id)
                                and not private.is_blocked_with(b.user_id))
                     end) then 'none'
           -- a shared practice bet has nothing to hide
           when b.tournament_id is null then 'full'
           -- S2: a tournament bet opens leg by leg
           when n.started = 0 then 'none'
           when n.started < n.total then 'partial'
           else 'full'
         end
  from public.bets b
  cross join lateral (
    select count(*) as total,
           count(*) filter (where private.leg_started(l.fixture_id, l.kickoff_at_placement, l.result)) as started
    from public.bet_legs l where l.bet_id = b.id) n
  where b.id = p_bet_id;
$$;
comment on function private.bet_visibility(uuid) is
  'S1, S2, S4, A4, T4: the one place that decides how much of a bet the caller may read. A tournament bet is '
  'readable by members of that tournament only (review F-1); feed shares matter for practice bets. full = the bet row, all '
  'legs and settlements. partial = a tournament bet some but not all of whose legs have kicked off: the caller may '
  'read the kicked-off legs and the summary from get_visible_bets (stake, status, number of hidden legs), not the '
  'bet row. none (or null for an unknown id) = nothing; before the first kickoff a bet shows only in the '
  'leaderboard''s open_bets count.';

create function private.can_see_bet(p_bet_id uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select coalesce(private.bet_visibility(p_bet_id) = 'full', false);
$$;
comment on function private.can_see_bet(uuid) is
  'S2: may the caller read the whole bet row (combined odds, pricing detail, description) and its settlements? '
  'For other people''s tournament bets only once every leg has kicked off.';

create function private.can_see_leg(p_bet_id uuid, p_fixture_id bigint, p_kickoff_at_placement timestamptz,
                                    p_result public.leg_result) returns boolean
language sql stable security definer set search_path = '' as $$
  select case private.bet_visibility(p_bet_id)
           when 'full' then true
           when 'partial' then private.leg_started(p_fixture_id, p_kickoff_at_placement, p_result)
           else false
         end;
$$;
comment on function private.can_see_leg(uuid, bigint, timestamptz, public.leg_result) is
  'S2 (decision of 15 Nov): a leg of someone else''s tournament bet is readable from its own kickoff, not before.';

-- ---------------------------------------------------------------------------------------------
-- Triggers
-- ---------------------------------------------------------------------------------------------
create function private.handle_new_user() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  insert into public.profiles (id, display_name)
  values (new.id, 'Player ' || upper(substr(replace(new.id::text, '-', ''), 1, 5)));
  insert into public.profile_settings (user_id) values (new.id);
  insert into public.assistant_settings (user_id) values (new.id);
  return new;
end;
$$;
comment on function private.handle_new_user() is
  'A1, A2: creates the profile, switches and assistant settings when an account is created.';
create trigger on_auth_user_created after insert on auth.users
  for each row execute function private.handle_new_user();

create function private.forbid_change() returns trigger
language plpgsql set search_path = '' as $$
begin
  raise exception '% is append-only: % is not allowed', tg_table_name, tg_op
    using errcode = 'restrict_violation';
end;
$$;
comment on function private.forbid_change() is
  'T3, T7: keeps the ledger and the corrections log append-only for every role, including the server. There is no '
  'flag or setting that switches it off (review B-3).';

create function private.forbid_settlement_change() returns trigger
language plpgsql set search_path = '' as $$
begin
  -- The only delete let through is the cascade from a bet that is already gone, and only practice
  -- bets can be deleted at all (private.forbid_tournament_bet_delete).
  if tg_op = 'DELETE' and not exists (select 1 from public.bets b where b.id = old.bet_id) then
    return old;
  end if;
  raise exception '% is append-only: % is not allowed', tg_table_name, tg_op
    using errcode = 'restrict_violation';
end;
$$;
comment on function private.forbid_settlement_change() is
  'T5: settlements are never updated. A settlement row disappears only together with a deleted practice bet (A3).';

create function private.forbid_tournament_bet_delete() returns trigger
language plpgsql set search_path = '' as $$
begin
  if old.tournament_id is not null then
    raise exception 'a tournament bet is never deleted' using errcode = 'restrict_violation';
  end if;
  return old;
end;
$$;
comment on function private.forbid_tournament_bet_delete() is
  'A3, T3: tournament bets are kept for good (anonymised when their owner leaves). Only practice bets can be deleted.';

create trigger ledger_entries_append_only before update or delete on public.ledger_entries
  for each row execute function private.forbid_change();
create trigger ledger_entries_no_truncate before truncate on public.ledger_entries
  for each statement execute function private.forbid_change();
create trigger settlements_append_only before update or delete on public.settlements
  for each row execute function private.forbid_settlement_change();
create trigger model_params_append_only before update or delete on public.model_params
  for each row execute function private.forbid_change();
create trigger corrections_append_only before update or delete on public.corrections
  for each row execute function private.forbid_change();
create trigger bets_keep_tournament_bets before delete on public.bets
  for each row execute function private.forbid_tournament_bet_delete();

-- Review F-13: a refund is tied to a cancelled bet, once, and never more than the stake
create function private.check_stake_refund() returns trigger
language plpgsql set search_path = '' as $$
declare v_bet public.bets%rowtype;
begin
  if new.entry_type <> 'stake_refund' then return new; end if;
  select * into v_bet from public.bets b where b.id = new.bet_id;
  if not found or v_bet.status <> 'cancelled' or v_bet.tournament_id is distinct from new.tournament_id
     or v_bet.user_id <> new.user_id or new.amount > v_bet.stake
     or exists (select 1 from public.ledger_entries l where l.bet_id = new.bet_id and l.entry_type = 'stake_refund') then
    raise exception 'a stake refund needs a cancelled bet of the same member and tournament, once, at most the stake'
      using errcode = 'check_violation';
  end if;
  return new;
end;
$$;
comment on function private.check_stake_refund() is
  'T4, review F-13: stake_refund rows are possible only for a cancelled bet, once, up to its stake.';
create trigger ledger_entries_check_refund before insert on public.ledger_entries
  for each row execute function private.check_stake_refund();

-- Review F-14: a bet has at least one leg, checked at commit so place_bet can insert both in one transaction
create function private.check_bet_has_legs() returns trigger
language plpgsql set search_path = '' as $$
begin
  if not exists (select 1 from public.bet_legs l where l.bet_id = new.id) then
    raise exception 'a bet needs at least one leg' using errcode = 'check_violation';
  end if;
  return null;
end;
$$;
comment on function private.check_bet_has_legs() is 'B1, review F-14: deferred check, a bet row without a leg cannot be committed.';
create constraint trigger bets_need_a_leg after insert on public.bets
  deferrable initially deferred for each row execute function private.check_bet_has_legs();

-- Account deletion (A3, decision of 15 Nov)
create function public.erase_user(p_user_id uuid) returns text
language plpgsql security definer set search_path = '' as $$
begin
  if not exists (select 1 from public.profiles p where p.id = p_user_id) then
    return 'not_found';
  end if;
  -- reports about one of their shares carry a snapshot of their content (review F-7)
  delete from public.reports r where r.share_id in (select s.id from public.shares s where s.user_id = p_user_id);
  delete from public.shares where user_id = p_user_id;
  -- review F-4: invite codes they created, or of tournaments they created, stop working; review F-7: no link to them
  update public.invites i set revoked_at = coalesce(i.revoked_at, now()), created_by = null
   where i.created_by = p_user_id
      or i.tournament_id in (select t.id from public.tournaments t where t.creator_id = p_user_id);
  update public.api_spend_log set user_id = null where user_id = p_user_id;
  delete from public.blocks where blocker_id = p_user_id or blocked_id = p_user_id;
  delete from public.reports where reporter_id = p_user_id or reported_user_id = p_user_id;
  delete from public.assistant_profiles where user_id = p_user_id;
  delete from public.assistant_settings where user_id = p_user_id;
  delete from public.trophies where user_id = p_user_id;
  delete from public.admins where user_id = p_user_id;
  delete from public.bets where user_id = p_user_id and tournament_id is null;   -- practice bets, legs, settlements
  delete from public.profile_settings where user_id = p_user_id;
  if exists (select 1 from public.tournament_members m where m.user_id = p_user_id) then
    update public.profiles set display_name = 'Deleted user', avatar_id = 1, deleted_at = now(), created_at = now()
    where id = p_user_id and deleted_at is null;
    return 'anonymised';
  end if;
  delete from public.profiles where id = p_user_id;
  return 'deleted';
end;
$$;
comment on function public.erase_user(uuid) is
  'A3 (decision of 15 Nov): removes a user''s personal data in one transaction — shares, blocks (both directions), '
  'reports by and about them, assistant settings and learned profile, trophies, practice bets, switches and '
  'confirmations. Tournament memberships, tournament bets, their settlements, corrections and every ledger row are '
  'KEPT untouched; the profile row they point at is blanked to ''Deleted user'' (sign-up time too, review F-7). Invite codes '
  'they created, or of tournaments they created, are revoked (F-4); their assistant spend rows lose the user id; reports '
  'about their shares are deleted with the snapshot.  A user who was never in a '
  'tournament is removed entirely. Safe to repeat. Server only; it also runs automatically when the auth.users '
  'row is deleted.';

create function private.handle_user_deleted() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  perform public.erase_user(old.id);
  return old;
end;
$$;
comment on function private.handle_user_deleted() is
  'A3: whichever way a sign-in account is removed (server function, dashboard), the same erasure runs.';
create trigger on_auth_user_deleted after delete on auth.users
  for each row execute function private.handle_user_deleted();

create function private.freeze_tournament_rules() returns trigger
language plpgsql set search_path = '' as $$
begin
  if (new.name, new.starts_at, new.ends_at, new.starting_balance, new.allowed_markets, new.staking_rule,
      new.min_stake_share, new.stake_threshold, new.odds_cap, new.is_import)
     is distinct from
     (old.name, old.starts_at, old.ends_at, old.starting_balance, old.allowed_markets, old.staking_rule,
      old.min_stake_share, old.stake_threshold, old.odds_cap, old.is_import) then
    raise exception 'tournament rules are fixed at creation' using errcode = 'restrict_violation';
  end if;
  return new;
end;
$$;
comment on function private.freeze_tournament_rules() is 'T2: rules are set at creation only.';
create trigger tournaments_freeze_rules before update on public.tournaments
  for each row execute function private.freeze_tournament_rules();

create function private.freeze_tournament_children() returns trigger
language plpgsql set search_path = '' as $$
begin
  -- Rows are written in the same transaction that creates the tournament; afterwards they are fixed.
  -- Cascading deletes (tournament removed) are let through.
  if tg_op = 'DELETE' then
    if not exists (select 1 from public.tournaments t where t.id = old.tournament_id) then
      return old;
    end if;
  elsif tg_op = 'INSERT' then
    if exists (select 1 from public.tournaments t
               where t.id = new.tournament_id and t.created_at = now()) then
      return new;
    end if;
  end if;
  raise exception 'tournament rules are fixed at creation' using errcode = 'restrict_violation';
end;
$$;
comment on function private.freeze_tournament_children() is
  'T2: competitions and prizes can only be written in the transaction that creates the tournament.';
create trigger tournament_competitions_freeze before insert or update or delete on public.tournament_competitions
  for each row execute function private.freeze_tournament_children();
create trigger tournament_prizes_freeze before insert or update or delete on public.tournament_prizes
  for each row execute function private.freeze_tournament_children();

create function private.guard_forecast() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if tg_op = 'INSERT' then
    if exists (select 1 from public.fixtures f where f.id = new.fixture_id and f.kickoff_at <= now()) then
      raise exception 'a forecast must be stored before kickoff' using errcode = 'check_violation';
    end if;
    -- CR-1, CR-2: grid and market probabilities
    if new.kind = 'market' then
      if new.scoreline_table is not null then
        raise exception 'a market forecast carries no scoreline grid' using errcode = 'check_violation';
      end if;
      if jsonb_typeof(new.market_probabilities) is distinct from 'object'
         or not (new.market_probabilities ? 'match_result' or new.market_probabilities ? 'total_goals') then
        raise exception 'a market forecast needs match_result or total_goals probabilities' using errcode = 'check_violation';
      end if;
    elsif new.scoreline_table is null then
      if new.kind <> 'on_device' then
        raise exception 'a % forecast needs a scoreline grid', new.kind using errcode = 'check_violation';
      end if;
      if jsonb_typeof(new.market_probabilities) is distinct from 'object' then
        raise exception 'market_probabilities must be an object' using errcode = 'check_violation';
      end if;
    else
      if not private.grid_valid(new.scoreline_table) then
        raise exception 'scoreline_table must be 11 x 11 non-negative integers summing to 1000000000 (max_goals 10, unit 1e-9, tail_mass <= 0.005)'
          using errcode = 'check_violation';
      end if;
      if not private.jsonb_close(private.grid_markets(new.scoreline_table), new.market_probabilities, 0.000000001) then
        raise exception 'market_probabilities must have every key and match the grid within 1e-9' using errcode = 'check_violation';
      end if;
    end if;
    new.created_at := now();
    return new;
  end if;
  if (new.fixture_id, new.kind, new.model_version, new.scoreline_table, new.market_probabilities, new.created_at,
      new.lambda_home, new.lambda_away, new.rho, new.blend_weight, new.basis, new.odds_snapshot_id, new.params_version)
     is distinct from
     (old.fixture_id, old.kind, old.model_version, old.scoreline_table, old.market_probabilities, old.created_at,
      old.lambda_home, old.lambda_away, old.rho, old.blend_weight, old.basis, old.odds_snapshot_id, old.params_version)
     or old.closing_recorded_at is not null then
    raise exception 'a forecast is immutable; closing odds can be attached once' using errcode = 'restrict_violation';
  end if;
  return new;
end;
$$;
comment on function private.guard_forecast() is
  'Prediction system "Scoring": forecasts are stored before kickoff by server time and never rewritten. CR-1, CR-2: '
  'refuses a grid that is not 11 x 11 non-negative integers summing to 10^9 and market probabilities that are '
  'missing a key or differ from the grid by more than 1e-9; market rows must have no grid. SECURITY DEFINER so the '
  'service role does not need access to the private helpers.';
create trigger forecasts_guard before insert or update on public.forecasts
  for each row execute function private.guard_forecast();

create function private.on_profile_settings_update() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  new.updated_at := now();
  if old.sharing_enabled and not new.sharing_enabled then
    update public.shares set revoked_at = now() where user_id = new.user_id and revoked_at is null;
  end if;
  return new;
end;
$$;
comment on function private.on_profile_settings_update() is
  'S4: turning sharing off withdraws existing feed posts and links at once.';
create trigger profile_settings_update before update on public.profile_settings
  for each row execute function private.on_profile_settings_update();

-- ---------------------------------------------------------------------------------------------
-- Derived data: balances and leaderboard (T3, T6)
-- ---------------------------------------------------------------------------------------------
create view public.my_balances with (security_invoker = true) as
  select l.tournament_id, l.user_id, sum(l.amount)::numeric(14,2) as balance
  from public.ledger_entries l
  group by l.tournament_id, l.user_id;
comment on view public.my_balances is
  'T3: the caller''s balance per tournament, derived from the ledger. Runs with the caller''s rights, so the '
  'ledger policy limits it to the caller''s own rows.';

create view public.current_forecasts with (security_invoker = true) as
  select distinct on (f.fixture_id, f.kind) f.*
  from public.forecasts f
  order by f.fixture_id, f.kind, f.created_at desc;
comment on view public.current_forecasts is
  'M2, M5: the latest forecast per fixture and kind — the same rows for every user. CR-9: for a fixture with a grid '
  'there is always a blend row (basis says whether odds were used), so bets reference it; on_device rows, if ever '
  'written, show here under their own kind.';

create function public.odds_are_fresh(p_fixture_id bigint) returns boolean
language sql stable security definer set search_path = '' as $$
  select coalesce((select o.last_seen_at >= clock_timestamp() - make_interval(hours =>
                     coalesce((select (mp.params->>'freshness_hours')::numeric from public.model_params mp
                               order by mp.created_at desc limit 1), 36)::int)
                   from public.odds_snapshots o
                   where o.fixture_id = p_fixture_id and o.bookmaker = 'market'
                   order by o.last_seen_at desc limit 1), false);
$$;
comment on function public.odds_are_fresh(bigint) is
  'CR-7: true when the fixture''s derived market odds row was last seen within freshness_hours (newest model_params '
  'version, default 36). place_bet refuses single bets on a fixture where this is false (decision D4/D5). Uses '
  'last_seen_at, not fetched_at: an unchanged fetch moves last_seen_at only, so fetched_at would call steady prices old.';

create function public.cancel_bet(p_bet_id uuid)
returns table (bet_id uuid, status public.bet_status, refunded numeric, balance numeric, already_cancelled boolean)
language plpgsql security definer set search_path = '' as $$
declare
  v_uid uuid := (select auth.uid());
  v_bet public.bets%rowtype;
  v_already boolean := false;
begin
  if v_uid is null then
    raise exception 'NOT_SIGNED_IN' using errcode = 'insufficient_privilege';
  end if;
  -- Someone else's bet and an unknown id give the same answer.
  select * into v_bet from public.bets b where b.id = p_bet_id and b.user_id = v_uid;
  if not found then
    raise exception 'NOT_FOUND' using errcode = 'no_data_found';
  end if;
  if v_bet.tournament_id is not null then
    -- same per-member lock as place_bet, so a cancel and a placement cannot interleave
    perform 1 from public.tournament_members m
     where m.tournament_id = v_bet.tournament_id and m.user_id = v_uid for update;
  end if;
  select * into v_bet from public.bets b where b.id = p_bet_id for update;

  if v_bet.status = 'cancelled' then
    v_already := true;                       -- a repeated call changes nothing
  elsif v_bet.tournament_id is not null and exists (
          select 1 from public.tournaments t
           where t.id = v_bet.tournament_id and (t.status = 'closed' or clock_timestamp() >= t.ends_at)) then
    raise exception 'TOURNAMENT_CLOSED' using errcode = 'restrict_violation',
      detail = 'A bet in a tournament that has ended or been closed cannot be cancelled (review F-3).';
  elsif v_bet.origin <> 'app' or v_bet.status <> 'pending' or private.bet_started_now(v_bet.id) then
    raise exception 'BET_LOCKED' using errcode = 'restrict_violation',
      detail = 'A bet can be cancelled only until its first match kicks off.';
  else
    update public.bets b set status = 'cancelled', cancelled_at = clock_timestamp() where b.id = v_bet.id;
    update public.shares s set revoked_at = now() where s.bet_id = v_bet.id and s.revoked_at is null;
    if v_bet.tournament_id is not null then
      insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, bet_id, idempotency_key)
      values (v_bet.tournament_id, v_uid, 'stake_refund', v_bet.stake, v_bet.id, 'cancel:' || v_bet.id);
    end if;
  end if;

  return query
    select v_bet.id, 'cancelled'::public.bet_status,
           case when v_bet.tournament_id is not null and not v_already then v_bet.stake end,
           (select sum(l.amount)::numeric(14,2) from public.ledger_entries l
             where l.tournament_id = v_bet.tournament_id and l.user_id = v_uid),
           v_already;
end;
$$;
comment on function public.cancel_bet(uuid) is
  'T4 (decision of 15 Nov): the owner of a bet may cancel it until its first leg kicks off by the database clock '
  '(private.bet_started_now: the same test that reveals it to others, but against the real clock after the member lock is '
  'held, review F-5). Refused with TOURNAMENT_CLOSED once the tournament is closed or past ends_at (review F-3). The bet becomes cancelled, its shares are '
  'withdrawn, and for a tournament bet the stake comes back as a new stake_refund ledger row; the original stake '
  'row is never touched. After the first kickoff, or once settled, it raises BET_LOCKED. Repeating the call adds '
  'no second refund and reports refunded = null (review F-10). Returns the caller''s balance in that tournament (null for a practice bet).';

create function public.get_leaderboard(p_tournament_id uuid)
returns table (
  rank           bigint,
  user_id        uuid,
  display_name   text,
  avatar_id      smallint,
  is_deleted     boolean,
  balance        numeric,
  open_bets      bigint,
  settled_bets   bigint,
  won_bets       bigint,
  hit_rate       double precision,
  staked         numeric,
  returned       numeric,
  return_pct     double precision
)
language sql stable security definer set search_path = '' as $$
  with allowed as (select private.is_member(p_tournament_id) as ok),
  tb as (
    select b.id, b.user_id, b.status, b.stake, b.payout, private.bet_started(b.id) as started
    from public.bets b where b.tournament_id = p_tournament_id
  ),
  bal as (
    -- Ledger rows that belong to an open bet (no leg kicked off) or to a cancelled bet are left out for
    -- EVERY viewer, the bet's owner included. Nothing in the result therefore depends on an open stake.
    select l.user_id, sum(l.amount) as balance
    from public.ledger_entries l
    left join tb on tb.id = l.bet_id
    where l.tournament_id = p_tournament_id
      and (l.bet_id is null or (tb.started and tb.status <> 'cancelled'))
    group by l.user_id
  ),
  st as (
    select tb.user_id,
           count(*) filter (where tb.status = 'pending' and not tb.started) as open_bets,
           count(*) filter (where tb.status in ('won', 'lost')) as settled_bets,
           count(*) filter (where tb.status = 'won') as won_bets,
           coalesce(sum(tb.stake)  filter (where tb.status in ('won', 'lost')), 0) as staked,
           coalesce(sum(tb.payout) filter (where tb.status in ('won', 'lost')), 0) as returned
    from tb group by tb.user_id
  ),
  rows as (
    select m.user_id, p.display_name, p.avatar_id, p.deleted_at is not null as is_deleted,
           coalesce(bal.balance, 0)::numeric(14,2) as balance,
           coalesce(st.open_bets, 0) as open_bets,
           coalesce(st.settled_bets, 0) as settled_bets, coalesce(st.won_bets, 0) as won_bets,
           case when coalesce(st.settled_bets, 0) > 0 then st.won_bets::double precision / st.settled_bets end as hit_rate,
           coalesce(st.staked, 0)::numeric(14,2) as staked, coalesce(st.returned, 0)::numeric(14,2) as returned,
           case when coalesce(st.staked, 0) > 0 then ((st.returned - st.staked) / st.staked)::double precision end as return_pct
    from public.tournament_members m
    join public.profiles p on p.id = m.user_id
    left join bal on bal.user_id = m.user_id
    left join st on st.user_id = m.user_id
    cross join allowed
    where m.tournament_id = p_tournament_id and allowed.ok
  )
  select rank() over (order by r.balance desc), r.user_id, r.display_name, r.avatar_id, r.is_deleted, r.balance, r.open_bets,
         r.settled_bets, r.won_bets, r.hit_rate, r.staked, r.returned, r.return_pct
  from rows r
  order by 1, r.return_pct desc nulls last, r.display_name;
$$;
comment on function public.get_leaderboard(uuid) is
  'T6, S2 (decision of 15 Nov): leaderboard for members only (no rows to anyone else), identical for every member. '
  'balance is the "locked" balance: the ledger sum without the stakes (and refunds) of bets no leg of which has '
  'kicked off, so a hidden stake cannot be read or worked out from it; the stake comes off at the first kickoff, '
  'the moment the bet locks. open_bets is the only thing shown about hidden bets: how many a member has. A member''s '
  'own spendable balance, open stakes deducted, is in my_balances. Ties are ordered by return, then name. '
  'A3: a deleted member stays on the board as ''Deleted user'' with is_deleted true.';

create function public.get_visible_bets(p_tournament_id uuid default null, p_bet_ids uuid[] default null)
returns table (
  bet_id             uuid,
  user_id            uuid,
  tournament_id      uuid,
  visibility         text,
  status             public.bet_status,
  stake              numeric,
  legs_total         integer,
  legs_hidden        integer,
  odds_at_placement  numeric,
  payout             numeric,
  placed_at          timestamptz
)
language sql stable security definer set search_path = '' as $$
  select b.id, b.user_id, b.tournament_id, v.visibility, b.status, b.stake,
         n.total::integer,
         case when v.visibility = 'full' then 0 else (n.total - n.started)::integer end,
         case when v.visibility = 'full' then b.odds_at_placement end,
         case when v.visibility = 'full' then b.payout end,
         case when v.visibility = 'full' then b.placed_at end
  from public.bets b
  cross join lateral (select private.bet_visibility(b.id) as visibility) v
  cross join lateral (
    select count(*) as total,
           count(*) filter (where private.leg_started(l.fixture_id, l.kickoff_at_placement, l.result)) as started
    from public.bet_legs l where l.bet_id = b.id) n
  where (select auth.uid()) is not null
    and (p_tournament_id is null or b.tournament_id = p_tournament_id)
    and (p_bet_ids is null or b.id = any (p_bet_ids))
    and v.visibility in ('full', 'partial')
  order by b.placed_at desc;
$$;
comment on function public.get_visible_bets(uuid, uuid[]) is
  'S2 (decision of 15 Nov): one summary row per bet the caller may see in full or in part, optionally narrowed to '
  'a tournament or a list of bet ids (the feed). It is the only way to read anything about a partly revealed bet '
  'other than its kicked-off legs. For such a bet it gives the stake (already off the leaderboard balance since '
  'the first kickoff), the status and how many legs are still hidden; combined odds, payout and placement time '
  'are null until every leg has kicked off, because combined odds divided by the visible legs'' odds would give '
  'away the price of the hidden ones. A bet none of whose legs has kicked off is not returned at all.';

-- =============================================================================================
-- Round 3: pricing, placing, joining, settling, closing (T3, T4, T5, T6, B1–B6)
-- =============================================================================================

-- Does a leg win for an exact score? The single rule used by pricing (over grid cells) and settlement.
create function private.leg_wins(p_market public.market_type, p_selection text, p_line numeric, hg int, ag int)
returns boolean language sql immutable set search_path = '' as $$
  select case p_market
    when 'match_result'  then case p_selection when '1' then hg > ag when 'X' then hg = ag when '2' then hg < ag end
    when 'double_chance' then case p_selection when '1X' then hg >= ag when '12' then hg <> ag when 'X2' then hg <= ag end
    when 'btts'          then case p_selection when 'yes' then hg > 0 and ag > 0 when 'no' then hg = 0 or ag = 0 end
    when 'total_goals'   then case p_selection when 'over' then hg + ag > p_line when 'under' then hg + ag < p_line end
  end;
$$;
comment on function private.leg_wins(public.market_type, text, numeric, int, int) is
  'B2, T5: does a leg win on this exact 90-minute score? Null for markets without a goal-grid rule (count markets).';

create function private.grid_cells(g jsonb) returns table (hg int, ag int, n bigint)
language sql immutable set search_path = '' as $$
  select (h.i - 1)::int, (a.j - 1)::int, (a.v #>> '{}')::bigint
  from jsonb_array_elements(g->'n') with ordinality as h(r, i)
  cross join lateral jsonb_array_elements(h.r) with ordinality as a(v, j);
$$;
comment on function private.grid_cells(jsonb) is 'CR-1: the 121 cells of a scoreline grid as rows (home goals, away goals, units of 1e-9).';

-- Probability of all given legs (a jsonb array of {market, selection, line}) winning together, from one grid.
create function private.grid_joint(g jsonb, p_legs jsonb) returns numeric
language sql immutable set search_path = '' as $$
  select coalesce(sum(c.n), 0)::numeric / 1000000000
  from private.grid_cells(g) c
  where not exists (select 1 from jsonb_array_elements(p_legs) l
                    where not coalesce(private.leg_wins((l->>'market')::public.market_type, l->>'selection',
                                                        nullif(l->>'line', '')::numeric, c.hg, c.ag), false));
$$;
comment on function private.grid_joint(jsonb, jsonb) is
  'B3: the joint probability of several legs of one match, the sum of the grid cells where every leg wins, over 1e9. '
  'Zero means the legs contradict each other (B4).';

create function private.fail(p_code text, p_errcode text, p_detail jsonb default null) returns void
language plpgsql set search_path = '' as $$
begin
  raise exception '%', p_code using errcode = p_errcode, detail = coalesce(p_detail::text, '{}');
end;
$$;
comment on function private.fail(text, text, jsonb) is 'Raises an API error: message = code, detail = json details.';

-- Prices a slip. p_uid null = no tournament rules checked beyond the tournament id being null.
create function private.price_legs(p_uid uuid, p_tournament_id uuid, p_legs jsonb) returns jsonb
language plpgsql volatile security definer set search_path = '' as $$
declare
  cfg public.app_config%rowtype;
  t public.tournaments%rowtype;
  v_n int; l jsonb; i int; v_market public.market_type; v_sel text; v_line numeric; v_side text;
  v_fx public.fixtures%rowtype; v_keys text[] := '{}'; v_key text;
  v_fixture_ids bigint[] := '{}'; v_grp int;
  legs_out jsonb := '[]'; groups_out jsonb := '[]';
  g record; v_fc public.forecasts%rowtype; v_odds_row public.odds_snapshots%rowtype;
  v_glegs jsonb; v_p numeric; v_leg_p numeric; v_price numeric; v_src text; v_odds numeric; v_margin numeric;
  v_comb_p numeric := 1; v_uncapped numeric := 1; v_cap numeric; v_final numeric;
  v_path text[]; v_label text; v_ln int[];
begin
  select * into cfg from public.app_config;
  v_n := case when jsonb_typeof(p_legs) = 'array' then jsonb_array_length(p_legs) else 0 end;
  if v_n = 0 then perform private.fail('NO_LEGS', 'invalid_parameter_value'); end if;
  if v_n > cfg.max_legs then
    perform private.fail('TOO_MANY_LEGS', 'invalid_parameter_value', jsonb_build_object('max_legs', cfg.max_legs));
  end if;
  if p_tournament_id is not null then
    select * into t from public.tournaments x where x.id = p_tournament_id;
    if not found or not exists (select 1 from public.tournament_members m where m.tournament_id = p_tournament_id and m.user_id = p_uid) then
      perform private.fail('NOT_FOUND', 'no_data_found');
    end if;
    v_cap := t.odds_cap;
  else
    v_cap := cfg.default_odds_cap;
  end if;

  -- 1. validate each leg and its fixture
  if to_regclass('pg_temp.slip') is null then
    create temp table slip (leg_no int, fixture_id bigint, market public.market_type, selection text,
      line numeric, team_side text, grp int, fixture_label text, kickoff timestamptz) on commit drop;
  end if;
  delete from pg_temp.slip;
  for i in 1..v_n loop
    l := p_legs->(i - 1);
    begin
      v_market := (l->>'market')::public.market_type;
      v_sel := l->>'selection';
      v_line := nullif(l->>'line', '')::numeric;
      v_side := nullif(l->>'team_side', '');
    exception when others then
      perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('leg_no', i));
    end;
    if (l->>'fixture_id') is null or (l->>'fixture_id') !~ '^[0-9]+$' then
      perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('leg_no', i));
    end if;
    if not (case v_market
              when 'match_result' then v_sel in ('1', 'X', '2') and v_line is null
              when 'double_chance' then v_sel in ('1X', '12', 'X2') and v_line is null
              when 'btts' then v_sel in ('yes', 'no') and v_line is null
              when 'total_goals' then v_sel in ('over', 'under') and v_line is not null and v_line >= 0.5 and v_line <= 10.5
              else false end) or v_side is not null then
      if v_market in ('goalkeeper_saves', 'offsides') then
        perform private.fail('MARKET_UNAVAILABLE', 'restrict_violation', jsonb_build_object('leg_no', i));
      end if;
      perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('leg_no', i));
    end if;
    v_key := (l->>'fixture_id') || '|' || v_market || '|' || v_sel || '|' || coalesce(v_line::text, '');
    if v_key = any (v_keys) then
      perform private.fail('DUPLICATE_LEG', 'invalid_parameter_value', jsonb_build_object('leg_nos', jsonb_build_array(array_position(v_keys, v_key), i)));
    end if;
    v_keys := v_keys || v_key;
    select * into v_fx from public.fixtures f where f.id = (l->>'fixture_id')::bigint;
    if not found then perform private.fail('NOT_FOUND', 'no_data_found'); end if;
    -- kickoff lock against the real clock; a postponed or cancelled fixture cannot be bet on
    if v_fx.status <> 'scheduled' or v_fx.started_at is not null or v_fx.kickoff_at <= clock_timestamp() then
      perform private.fail('FIXTURE_STARTED', 'restrict_violation', jsonb_build_object('leg_no', i, 'fixture_id', v_fx.id));
    end if;
    if p_tournament_id is not null then
      if not (v_market = any (t.allowed_markets)) then
        perform private.fail('MARKET_NOT_ALLOWED', 'restrict_violation', jsonb_build_object('leg_no', i));
      end if;
      if not exists (select 1 from public.tournament_competitions tc
                     where tc.tournament_id = t.id and tc.competition_id = v_fx.competition_id) then
        perform private.fail('COMPETITION_NOT_ALLOWED', 'restrict_violation', jsonb_build_object('leg_no', i));
      end if;
      if v_fx.kickoff_at < t.starts_at or v_fx.kickoff_at > t.ends_at then
        perform private.fail('FIXTURE_OUTSIDE_TOURNAMENT', 'restrict_violation', jsonb_build_object('leg_no', i));
      end if;
    end if;
    if not (v_fx.id = any (v_fixture_ids)) then v_fixture_ids := v_fixture_ids || v_fx.id; end if;
    insert into pg_temp.slip values (i, v_fx.id, v_market, v_sel, v_line, v_side, array_position(v_fixture_ids, v_fx.id),
      (select ht.name || ' v ' || at.name from public.teams ht, public.teams at where ht.id = v_fx.home_team_id and at.id = v_fx.away_team_id),
      v_fx.kickoff_at);
  end loop;

  -- 2. price each fixture group
  for g in select s.grp, s.fixture_id from pg_temp.slip s group by s.grp, s.fixture_id order by s.grp loop
    select * into v_fc from public.forecasts f
     where f.fixture_id = g.fixture_id and f.kind = 'blend' and f.scoreline_table is not null
     order by f.created_at desc, f.id desc limit 1;
    if not found then
      perform private.fail('MARKET_UNAVAILABLE', 'restrict_violation',
        jsonb_build_object('leg_no', (select min(s.leg_no) from pg_temp.slip s where s.grp = g.grp)));
    end if;
    -- freshness (D4, D5): no fresh market odds row, no bet on this fixture
    if not public.odds_are_fresh(g.fixture_id) then
      perform private.fail('ODDS_STALE', 'restrict_violation', jsonb_build_object('fixture_id', g.fixture_id));
    end if;
    select * into v_odds_row from public.odds_snapshots o
     where o.fixture_id = g.fixture_id and o.bookmaker = 'market' order by o.last_seen_at desc, o.id desc limit 1;
    select jsonb_agg(jsonb_build_object('market', s.market, 'selection', s.selection, 'line', s.line) order by s.leg_no),
           array_agg(s.leg_no order by s.leg_no)
      into v_glegs, v_ln from pg_temp.slip s where s.grp = g.grp;
    v_p := private.grid_joint(v_fc.scoreline_table, v_glegs);
    if v_p = 0 then
      perform private.fail('CONTRADICTORY_LEGS', 'restrict_violation',
        jsonb_build_object('leg_nos', to_jsonb(v_ln), 'fixture_id', g.fixture_id));
    end if;
    v_src := 'model'; v_margin := cfg.model_margin; v_odds := null;
    if array_length(v_ln, 1) = 1 then
      select s.market, s.selection, s.line into v_market, v_sel, v_line from pg_temp.slip s where s.grp = g.grp;
      v_path := case v_market when 'total_goals' then array[v_market::text, v_line::text, v_sel] else array[v_market::text, v_sel] end;
      v_odds := nullif(v_odds_row.prices #>> v_path, '')::numeric;
      if v_odds is not null and v_odds >= 1 then v_src := 'bookmaker'; v_margin := 0; v_price := v_odds; end if;
    end if;
    if v_src = 'model' then
      v_price := round(greatest(1.01, (1 / v_p) * (1 - cfg.model_margin)), 4);
    end if;
    v_comb_p := v_comb_p * v_p;
    v_uncapped := v_uncapped * v_price;
    groups_out := groups_out || jsonb_build_object('price_group', g.grp, 'fixture_id', g.fixture_id, 'pricing_source', v_src,
      'leg_nos', to_jsonb(v_ln), 'probability', v_p, 'odds', v_price, 'margin_applied', v_margin,
      'forecast_id', v_fc.id, 'odds_snapshot_id', case when v_src = 'bookmaker' then v_odds_row.id end);
  end loop;

  -- 3. legs: each leg's own probability and the price of its group
  for g in select s.* from pg_temp.slip s order by s.leg_no loop
    v_leg_p := private.grid_joint((select f.scoreline_table from public.forecasts f
                                    where f.id = (select (gr->>'forecast_id')::bigint from jsonb_array_elements(groups_out) gr where (gr->>'price_group')::int = g.grp)),
                                  jsonb_build_array(jsonb_build_object('market', g.market, 'selection', g.selection, 'line', g.line)));
    legs_out := legs_out || jsonb_build_object('leg_no', g.leg_no, 'fixture_id', g.fixture_id, 'fixture_label', g.fixture_label,
      'kickoff_at', g.kickoff, 'market', g.market, 'selection', g.selection, 'line', g.line, 'price_group', g.grp,
      'probability', v_leg_p,
      'pricing_source', (select gr->>'pricing_source' from jsonb_array_elements(groups_out) gr where (gr->>'price_group')::int = g.grp),
      'margin_applied', (select (gr->>'margin_applied')::numeric from jsonb_array_elements(groups_out) gr where (gr->>'price_group')::int = g.grp),
      'forecast_id', (select (gr->>'forecast_id')::bigint from jsonb_array_elements(groups_out) gr where (gr->>'price_group')::int = g.grp),
      'odds_snapshot_id', (select (gr->>'odds_snapshot_id')::bigint from jsonb_array_elements(groups_out) gr where (gr->>'price_group')::int = g.grp),
      'odds', case when (select jsonb_array_length(gr->'leg_nos') from jsonb_array_elements(groups_out) gr where (gr->>'price_group')::int = g.grp) = 1
                   then (select (gr->>'odds')::numeric from jsonb_array_elements(groups_out) gr where (gr->>'price_group')::int = g.grp)
                   else round(greatest(1.01, (1 / v_leg_p) * (1 - cfg.model_margin)), 4) end);
  end loop;

  v_uncapped := round(v_uncapped, 4);
  v_final := round(least(v_uncapped, v_cap), 4);
  return jsonb_build_object('legs', legs_out, 'groups', groups_out,
    'combined_probability', v_comb_p, 'uncapped_odds', v_uncapped, 'odds', v_final,
    'odds_capped', v_uncapped > v_cap, 'odds_cap', v_cap);
end;
$$;
comment on function private.price_legs(uuid, uuid, jsonb) is
  'B1–B6: prices a slip of 1 to app_config.max_legs legs entirely on the server. Legs of one fixture form a group priced '
  'together from that fixture''s newest blend grid (B3); a single-leg group whose selection is in the derived market odds '
  'row is priced at that row''s odds, margin 0 (bookmaker); every other group at max(1.01, (1/p) x (1 - app_config.model_margin)) '
  '(model). Fixtures without a blend grid or fresh market odds, started, postponed or cancelled fixtures, contradictory '
  'groups (joint probability 0) and tournament rule breaches raise coded errors (message = code, detail = json). '
  'Combined odds = product of group odds, capped at the tournament''s odds cap or app_config.default_odds_cap.';

create function public.price_builder(p_legs jsonb, p_tournament_id uuid default null) returns jsonb
language plpgsql volatile security definer set search_path = '' as $$
declare v_uid uuid := (select auth.uid()); pr jsonb; v_bal numeric; t public.tournaments%rowtype; v_min numeric;
begin
  if v_uid is null then raise exception 'NOT_SIGNED_IN' using errcode = 'insufficient_privilege'; end if;
  pr := private.price_legs(v_uid, p_tournament_id, p_legs);
  if p_tournament_id is null then
    return jsonb_build_object('price', pr, 'stake_limits', null);
  end if;
  select * into t from public.tournaments x where x.id = p_tournament_id;
  select coalesce(sum(l.amount), 0) into v_bal from public.ledger_entries l where l.tournament_id = t.id and l.user_id = v_uid;
  v_min := case when t.staking_rule = 'min_share_until_threshold' and v_bal < t.stake_threshold
                then (ceil(t.min_stake_share * v_bal * 100) / 100)::numeric(14,2) else 0.01 end;
  return jsonb_build_object('price', pr, 'stake_limits',
    jsonb_build_object('balance', v_bal, 'min_stake', least(v_min, v_bal), 'max_stake', v_bal));
end;
$$;
comment on function public.price_builder(jsonb, uuid) is
  'B1–B6: what the server would charge for a slip right now (price, groups, legs) and the stake limits. Writes nothing. '
  'The legs array holds {fixture_id, market, selection, line, team_side} objects. Errors as place_bet.';

create function public.place_bet(p_client_request_id uuid, p_tournament_id uuid, p_legs jsonb, p_stake numeric,
                                 p_expected_odds numeric, p_copied_from_bet_id uuid default null)
returns jsonb
language plpgsql volatile security definer set search_path = '' as $$
declare
  v_uid uuid := (select auth.uid());
  t public.tournaments%rowtype; pr jsonb; v_bal numeric; v_bet public.bets%rowtype; l jsonb; v_id uuid;
  v_min numeric; v_desc text; v_leg_ids jsonb;
begin
  if v_uid is null then raise exception 'NOT_SIGNED_IN' using errcode = 'insufficient_privilege'; end if;
  if p_client_request_id is null or p_expected_odds is null then
    perform private.fail('INVALID_REQUEST', 'invalid_parameter_value');
  end if;
  -- a retry returns the original bet and writes nothing
  select * into v_bet from public.bets b where b.user_id = v_uid and b.client_request_id = p_client_request_id;
  if found then
    return jsonb_build_object('bet_id', v_bet.id, 'status', v_bet.status, 'odds', v_bet.odds_at_placement, 'stake', v_bet.stake,
      'balance', (select sum(x.amount) from public.ledger_entries x where x.tournament_id = v_bet.tournament_id and x.user_id = v_uid),
      'replayed', true);
  end if;
  if p_tournament_id is not null then
    -- the per-member lock, shared with cancel_bet
    perform 1 from public.tournament_members m where m.tournament_id = p_tournament_id and m.user_id = v_uid for update;
    if not found then perform private.fail('NOT_FOUND', 'no_data_found'); end if;
    select * into t from public.tournaments x where x.id = p_tournament_id;
    if t.status <> 'open' or clock_timestamp() < t.starts_at or clock_timestamp() >= t.ends_at then
      perform private.fail('TOURNAMENT_NOT_OPEN', 'restrict_violation');
    end if;
    -- a second request with the same id may have finished while we waited for the lock
    select * into v_bet from public.bets b where b.user_id = v_uid and b.client_request_id = p_client_request_id;
    if found then
      return jsonb_build_object('bet_id', v_bet.id, 'status', v_bet.status, 'odds', v_bet.odds_at_placement, 'stake', v_bet.stake,
        'balance', (select sum(x.amount) from public.ledger_entries x where x.tournament_id = v_bet.tournament_id and x.user_id = v_uid),
        'replayed', true);
    end if;
  end if;
  pr := private.price_legs(v_uid, p_tournament_id, p_legs);
  if round(p_expected_odds, 4) <> (pr->>'odds')::numeric then
    perform private.fail('ODDS_CHANGED', 'restrict_violation', jsonb_build_object('price', pr));
  end if;
  if p_stake is not null and (p_stake <= 0 or p_stake <> round(p_stake, 2) or p_stake > 1000000000) then
    perform private.fail('INVALID_STAKE', 'invalid_parameter_value');
  end if;
  if p_tournament_id is not null then
    if p_stake is null then perform private.fail('INVALID_STAKE', 'invalid_parameter_value'); end if;
    select coalesce(sum(x.amount), 0) into v_bal from public.ledger_entries x where x.tournament_id = t.id and x.user_id = v_uid;
    if p_stake > v_bal then
      perform private.fail('INSUFFICIENT_BALANCE', 'restrict_violation', jsonb_build_object('balance', v_bal));
    end if;
    if t.staking_rule = 'min_share_until_threshold' and v_bal < t.stake_threshold then
      v_min := (ceil(t.min_stake_share * v_bal * 100) / 100)::numeric(14,2);
      if p_stake < v_min then
        perform private.fail('STAKE_BELOW_MINIMUM', 'restrict_violation', jsonb_build_object('min_stake', v_min, 'balance', v_bal));
      end if;
    end if;
  end if;
  if p_copied_from_bet_id is not null and not private.can_see_bet(p_copied_from_bet_id) then
    perform private.fail('NOT_FOUND', 'no_data_found');
  end if;

  select string_agg(x->>'fixture_label' || ': ' || (x->>'market') || ' ' || (x->>'selection') || coalesce(' ' || (x->>'line'), ''), '; ' order by (x->>'leg_no')::int)
    into v_desc from jsonb_array_elements(pr->'legs') x;
  begin
    insert into public.bets (user_id, tournament_id, client_request_id, description, stake, combined_probability, uncapped_odds,
                             odds_at_placement, odds_capped, pricing_detail, copied_from_bet_id)
    values (v_uid, p_tournament_id, p_client_request_id, coalesce(v_desc, ''), p_stake, (pr->>'combined_probability')::double precision,
            (pr->>'uncapped_odds')::numeric, (pr->>'odds')::numeric, (pr->>'odds_capped')::boolean,
            jsonb_build_object('groups', pr->'groups', 'odds_cap', pr->'odds_cap'), p_copied_from_bet_id)
    returning id into v_id;
  exception when unique_violation then
    select * into v_bet from public.bets b where b.user_id = v_uid and b.client_request_id = p_client_request_id;
    return jsonb_build_object('bet_id', v_bet.id, 'status', v_bet.status, 'odds', v_bet.odds_at_placement, 'stake', v_bet.stake,
      'balance', null, 'replayed', true);
  end;
  for l in select * from jsonb_array_elements(pr->'legs') loop
    insert into public.bet_legs (bet_id, leg_no, fixture_id, fixture_label, kickoff_at_placement, market, selection, line,
                                 price_group, pricing_source, margin_applied, probability_at_placement, odds_at_placement,
                                 forecast_id, odds_snapshot_id)
    values (v_id, (l->>'leg_no')::int, (l->>'fixture_id')::bigint, l->>'fixture_label', (l->>'kickoff_at')::timestamptz,
            (l->>'market')::public.market_type, l->>'selection', nullif(l->>'line', '')::numeric, (l->>'price_group')::int,
            (l->>'pricing_source')::public.pricing_source, (l->>'margin_applied')::numeric, (l->>'probability')::double precision,
            (l->>'odds')::numeric, nullif(l->>'forecast_id', '')::bigint, nullif(l->>'odds_snapshot_id', '')::bigint);
  end loop;
  if p_tournament_id is not null then
    insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, bet_id, idempotency_key)
    values (p_tournament_id, v_uid, 'stake', -p_stake, v_id, 'stake:' || v_id);
  end if;
  return jsonb_build_object('bet_id', v_id, 'status', 'pending', 'odds', (pr->>'odds')::numeric, 'uncapped_odds', (pr->>'uncapped_odds')::numeric,
    'odds_capped', (pr->>'odds_capped')::boolean, 'stake', p_stake, 'legs', pr->'legs', 'groups', pr->'groups',
    'balance', case when p_tournament_id is not null then v_bal - p_stake end, 'replayed', false);
end;
$$;
comment on function public.place_bet(uuid, uuid, jsonb, numeric, numeric, uuid) is
  'T3, T4, B1–B6: places a bet. One transaction: idempotent on client_request_id; for a tournament bet takes the member '
  'lock, checks the tournament is open, prices the slip itself (private.price_legs, nothing is taken from the app), '
  'compares expected_odds (ODDS_CHANGED with the new price), checks the stake (INVALID_STAKE, INSUFFICIENT_BALANCE, '
  'STAKE_BELOW_MINIMUM) and writes the bet, its legs and one stake ledger row. A practice bet (tournament null) skips the '
  'tournament and stake checks and writes no ledger row. Errors: message = code, detail = json.';

-- Joining (T1)
create function public.join_tournament(p_code text) returns jsonb
language plpgsql volatile security definer set search_path = '' as $$
declare
  v_uid uuid := (select auth.uid());
  inv public.invites%rowtype; t public.tournaments%rowtype; v_members int; v_start numeric; v_joined timestamptz;
begin
  if v_uid is null then raise exception 'NOT_SIGNED_IN' using errcode = 'insufficient_privilege'; end if;
  select * into inv from public.invites i where i.code = upper(btrim(coalesce(p_code, ''))) for update;
  if not found or inv.revoked_at is not null or (inv.expires_at is not null and inv.expires_at <= clock_timestamp()) then
    perform private.fail('INVITE_NOT_FOUND', 'no_data_found');
  end if;
  select * into t from public.tournaments x where x.id = inv.tournament_id for update;
  -- F-4: a tournament whose creator deleted their account issues no new members; same answer as a wrong code
  if t.creator_id is null or exists (select 1 from public.profiles p where p.id = t.creator_id and p.deleted_at is not null)
     or (inv.created_by is not null and exists (select 1 from public.profiles p where p.id = inv.created_by and p.deleted_at is not null)) then
    perform private.fail('INVITE_NOT_FOUND', 'no_data_found');
  end if;
  select m.joined_at into v_joined from public.tournament_members m where m.tournament_id = t.id and m.user_id = v_uid;
  if found then
    return jsonb_build_object('tournament_id', t.id, 'already_member', true, 'joined_at', v_joined,
      'balance', (select coalesce(sum(l.amount), 0) from public.ledger_entries l where l.tournament_id = t.id and l.user_id = v_uid));
  end if;
  if t.status <> 'open' then perform private.fail('TOURNAMENT_CLOSED', 'restrict_violation'); end if;
  if clock_timestamp() >= t.ends_at then perform private.fail('TOURNAMENT_ENDED', 'restrict_violation'); end if;
  if inv.max_uses is not null and inv.use_count >= inv.max_uses then perform private.fail('INVITE_USED_UP', 'restrict_violation'); end if;
  select count(*) into v_members from public.tournament_members m where m.tournament_id = t.id;
  if v_members >= 100 then perform private.fail('TOURNAMENT_FULL', 'restrict_violation'); end if;
  insert into public.tournament_members (tournament_id, user_id, role, invite_id) values (t.id, v_uid, 'member', inv.id)
    returning joined_at into v_joined;
  insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, idempotency_key)
    values (t.id, v_uid, 'starting_balance', t.starting_balance, 'start:' || t.id || ':' || v_uid);
  update public.invites set use_count = use_count + 1 where id = inv.id;
  return jsonb_build_object('tournament_id', t.id, 'already_member', false, 'joined_at', v_joined, 'balance', t.starting_balance);
end;
$$;
comment on function public.join_tournament(text) is
  'T1: join with an invite code. One transaction: membership plus a starting_balance ledger row (key start:<tournament>:<user>), '
  'use count raised. Joining twice returns the existing membership and credits nothing. A wrong, revoked or expired code, and '
  'a code of a tournament whose creator deleted their account (F-4), all answer INVITE_NOT_FOUND. Other errors: '
  'TOURNAMENT_CLOSED, TOURNAMENT_ENDED, INVITE_USED_UP, TOURNAMENT_FULL (100 members). Not implemented here: the rate '
  'limit on wrong codes (a rolled-back call cannot count attempts; belongs in the edge function).';

-- Settlement (T5)
create function private.settle_legs(p_fixture_id bigint) returns int
language plpgsql volatile security definer set search_path = '' as $$
declare n int := 0; m int; v_hours int;
begin
  select void_after_hours into v_hours from public.app_config;
  -- results from finished fixtures
  with r as (
    select l.id, private.leg_wins(l.market, l.selection, l.line, f.home_goals, f.away_goals) as won
    from public.bet_legs l join public.fixtures f on f.id = l.fixture_id
    where l.result = 'pending' and f.status = 'finished' and f.home_goals is not null and f.away_goals is not null
      and (p_fixture_id is null or l.fixture_id = p_fixture_id))
  update public.bet_legs l set result = case when r.won then 'won'::public.leg_result else 'lost'::public.leg_result end,
                               result_at = clock_timestamp()
  from r where l.id = r.id and r.won is not null;
  get diagnostics m = row_count; n := n + m;
  -- cancelled or abandoned fixtures
  update public.bet_legs l set result = 'void', result_at = clock_timestamp(), void_reason = 'fixture_cancelled'
  from public.fixtures f
  where f.id = l.fixture_id and l.result = 'pending' and f.status in ('cancelled', 'abandoned')
    and (p_fixture_id is null or l.fixture_id = p_fixture_id);
  get diagnostics m = row_count; n := n + m;
  -- 48 hours after the kickoff recorded at placement with no result: void (a long postponement ends here)
  update public.bet_legs l set result = 'void', result_at = clock_timestamp(), void_reason = 'no_result_48h'
  where l.result = 'pending' and l.fixture_id is not null
    and clock_timestamp() >= l.kickoff_at_placement + make_interval(hours => v_hours)
    and (p_fixture_id is null or l.fixture_id = p_fixture_id)
    and not exists (select 1 from public.fixtures f where f.id = l.fixture_id and f.status = 'finished'
                    and f.home_goals is not null and f.away_goals is not null);
  get diagnostics m = row_count; n := n + m;
  return n;
end;
$$;
comment on function private.settle_legs(bigint) is
  'T5: sets pending legs (of one fixture, or of all when null) won or lost from the 90-minute score, void when the fixture is '
  'cancelled or abandoned, or void after void_after_hours from the kickoff recorded at placement with no result. A postponed '
  'fixture has no result, so it runs into the 48-hour rule. Count markets stay pending. Safe to repeat.';

create function private.settle_bet(p_bet_id uuid) returns text
language plpgsql volatile security definer set search_path = '' as $$
declare
  b public.bets%rowtype; v_lost int; v_pending int; v_won int; v_void int; v_total int;
  v_outcome public.bet_status; v_odds numeric; v_payout numeric; v_trigger public.settlement_trigger;
  g jsonb; v_prod numeric; v_remaining jsonb; v_p numeric; v_grid jsonb; v_margin numeric; v_detail jsonb := '[]';
  v_sid bigint; v_legs jsonb; v_cap numeric; v_stake numeric;
begin
  select * into b from public.bets x where x.id = p_bet_id for update;
  if not found or b.status <> 'pending' or b.origin <> 'app' then return 'skipped'; end if;
  select count(*), count(*) filter (where result = 'lost'), count(*) filter (where result = 'pending'),
         count(*) filter (where result = 'won'), count(*) filter (where result = 'void')
    into v_total, v_lost, v_pending, v_won, v_void from public.bet_legs where bet_id = b.id;
  if v_total = 0 then return 'skipped'; end if;
  if v_lost = 0 and v_pending > 0 then return 'waiting'; end if;
  v_stake := coalesce(b.stake, 0);
  if v_lost > 0 then
    v_outcome := 'lost'; v_odds := b.odds_at_placement; v_payout := 0;
  elsif v_won = 0 then
    v_outcome := 'void'; v_odds := 1; v_payout := v_stake;
  else
    v_outcome := 'won';
    if v_void = 0 then
      v_odds := b.odds_at_placement;
    else
      -- re-price without the void legs, from the same forecast and the same margin recorded at placement
      v_prod := 1;
      for g in select * from jsonb_array_elements(b.pricing_detail->'groups') loop
        select jsonb_agg(jsonb_build_object('market', l.market, 'selection', l.selection, 'line', l.line)),
               max(l.margin_applied), max(l.forecast_id)
          into v_remaining, v_margin, v_p
          from public.bet_legs l
         where l.bet_id = b.id and l.price_group = (g->>'price_group')::int and l.result <> 'void';
        if v_remaining is null then
          v_detail := v_detail || jsonb_build_object('price_group', g->'price_group', 'odds', 1, 'reason', 'all legs void');
        elsif (select count(*) from public.bet_legs l where l.bet_id = b.id and l.price_group = (g->>'price_group')::int and l.result = 'void') = 0 then
          v_prod := v_prod * (g->>'odds')::numeric;
          v_detail := v_detail || jsonb_build_object('price_group', g->'price_group', 'odds', (g->>'odds')::numeric, 'reason', 'unchanged');
        elsif g->>'pricing_source' = 'bookmaker' then
          v_detail := v_detail || jsonb_build_object('price_group', g->'price_group', 'odds', 1, 'reason', 'bookmaker leg void');
        else
          select f.scoreline_table into v_grid from public.forecasts f where f.id = (g->>'forecast_id')::bigint;
          v_p := private.grid_joint(v_grid, v_remaining);
          v_odds := round(greatest(1.01, (1 / v_p) * (1 - v_margin)), 4);
          v_prod := v_prod * v_odds;
          v_detail := v_detail || jsonb_build_object('price_group', g->'price_group', 'odds', v_odds, 'probability', v_p, 'reason', 'repriced');
        end if;
      end loop;
      v_cap := coalesce((b.pricing_detail->>'odds_cap')::numeric, (select default_odds_cap from public.app_config));
      v_odds := round(greatest(1, least(v_prod, v_cap)), 4);
    end if;
    v_payout := round(v_stake * v_odds, 2);
  end if;
  v_trigger := case when exists (select 1 from public.bet_legs l where l.bet_id = b.id and l.void_reason = 'no_result_48h')
                    then 'auto_void_48h' else 'auto' end;
  select jsonb_agg(jsonb_build_object('leg_no', l.leg_no, 'market', l.market, 'selection', l.selection, 'line', l.line,
                                      'result', l.result, 'void_reason', l.void_reason) order by l.leg_no)
    into v_legs from public.bet_legs l where l.bet_id = b.id;
  insert into public.settlements (bet_id, version, trigger, outcome, final_odds, payout, leg_results, reprice_detail)
  values (b.id, 1, v_trigger, v_outcome, v_odds, v_payout, v_legs, case when v_void > 0 and v_outcome = 'won' then v_detail end)
  on conflict (bet_id, version) do nothing returning id into v_sid;
  if v_sid is null then return 'skipped'; end if;
  if b.tournament_id is not null and v_payout > 0 then
    insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, bet_id, settlement_id, idempotency_key)
    values (b.tournament_id, b.user_id, 'payout', v_payout, b.id, v_sid, 'payout:' || v_sid);
  end if;
  update public.bets set status = v_outcome, settled_odds = v_odds, payout = v_payout, settled_at = clock_timestamp() where id = b.id;
  return v_outcome::text;
end;
$$;
comment on function private.settle_bet(uuid) is
  'T5: settles one pending bet if its outcome is certain: any lost leg loses it at once; all legs void voids it (stake back); '
  'otherwise, when no leg is pending, it wins, re-priced without void legs from the same forecast and margin when needed '
  '(a void bookmaker group counts as odds 1), final odds capped at the cap recorded at placement. One settlements row '
  '(version 1), one payout ledger row keyed payout:<settlement id> for a tournament bet with payout > 0, then the bet is updated. '
  'Locks the bet; a bet that is no longer pending is left alone, so repeating is harmless.';

create function public.settle_fixture(p_fixture_id bigint) returns jsonb
language plpgsql volatile security definer set search_path = '' as $$
declare v_legs int; v_bets int := 0; b record; r text;
begin
  v_legs := private.settle_legs(p_fixture_id);
  for b in select distinct l.bet_id from public.bet_legs l join public.bets x on x.id = l.bet_id
           where l.fixture_id = p_fixture_id and x.status = 'pending' order by l.bet_id loop
    r := private.settle_bet(b.bet_id);
    if r in ('won', 'lost', 'void') then v_bets := v_bets + 1; end if;
  end loop;
  return jsonb_build_object('legs_settled', v_legs, 'bets_settled', v_bets);
end;
$$;
comment on function public.settle_fixture(bigint) is
  'T5: settles the pending legs of one fixture and then every pending bet that has a leg on it. Service role only. Idempotent.';

create function public.settle_bets() returns jsonb
language plpgsql volatile security definer set search_path = '' as $$
declare v_legs int; v_bets int := 0; b record; r text;
begin
  v_legs := private.settle_legs(null);
  for b in select x.id from public.bets x where x.status = 'pending' and x.origin = 'app' order by x.placed_at, x.id loop
    r := private.settle_bet(b.id);
    if r in ('won', 'lost', 'void') then v_bets := v_bets + 1; end if;
  end loop;
  return jsonb_build_object('legs_settled', v_legs, 'bets_settled', v_bets);
end;
$$;
comment on function public.settle_bets() is
  'T5: the whole settlement run (job_settle): results for every fixture, cancelled/abandoned voids, the 48-hour rule, then every '
  'pending bet. Service role only. Idempotent: a second run settles nothing new.';

-- Closing (T6)
create function public.close_tournament(p_tournament_id uuid) returns text
language plpgsql volatile security definer set search_path = '' as $$
declare t public.tournaments%rowtype;
begin
  select * into t from public.tournaments x where x.id = p_tournament_id for update;
  if not found then return 'not_found'; end if;
  if t.status = 'closed' then return 'already_closed'; end if;
  if clock_timestamp() < t.ends_at then return 'not_ended'; end if;
  if exists (select 1 from public.bets b where b.tournament_id = t.id and b.status = 'pending') then return 'pending_bets'; end if;
  with bal as (
    select m.user_id, coalesce(sum(l.amount), 0) as balance
    from public.tournament_members m
    left join public.ledger_entries l on l.tournament_id = m.tournament_id and l.user_id = m.user_id
    where m.tournament_id = t.id group by m.user_id),
  ranked as (select user_id, balance, rank() over (order by balance desc) as rk from bal)
  update public.tournament_members m set final_rank = r.rk, final_balance = r.balance
  from ranked r where m.tournament_id = t.id and m.user_id = r.user_id;
  insert into public.trophies (tournament_id, user_id, final_rank, title, tournament_name)
  select t.id, m.user_id, m.final_rank, p.title, t.name
  from public.tournament_members m
  join public.tournament_prizes p on p.tournament_id = m.tournament_id and p.final_rank = m.final_rank
  join public.profiles pr on pr.id = m.user_id and pr.deleted_at is null
  where m.tournament_id = t.id
  on conflict (tournament_id, user_id) do nothing;
  update public.tournaments set status = 'closed', closed_at = clock_timestamp() where id = t.id;
  return 'closed';
end;
$$;
comment on function public.close_tournament(uuid) is
  'T6: closes an ended tournament with no pending bets: ranks members by ledger balance (equal balances share a rank), stores '
  'final_rank and final_balance, awards the prize titles as trophies (not to deleted accounts), sets status closed. '
  'Returns closed, already_closed, not_ended, pending_bets or not_found. No balance is credited. Service role only; repeatable.';

create function public.close_due_tournaments() returns int
language plpgsql volatile security definer set search_path = '' as $$
declare n int := 0; t record;
begin
  for t in select id from public.tournaments where status = 'open' and ends_at <= clock_timestamp() loop
    if public.close_tournament(t.id) = 'closed' then n := n + 1; end if;
  end loop;
  return n;
end;
$$;
comment on function public.close_due_tournaments() is 'T6: job_close_tournaments: closes every ended tournament that can be closed. Service role only.';

-- ---------------------------------------------------------------------------------------------
-- Privileges: start from nothing, then grant the minimum
-- ---------------------------------------------------------------------------------------------
revoke all on all tables in schema public from anon, authenticated;
revoke all on all sequences in schema public from anon, authenticated;
revoke all on all functions in schema public from public, anon, authenticated;
revoke all on all functions in schema private from public, anon, authenticated;
revoke all on schema private from public, anon;
alter default privileges in schema public revoke all on tables from anon, authenticated;
alter default privileges in schema public revoke all on functions from public, anon, authenticated;

grant usage on schema private to authenticated;
grant execute on function
  private.is_member(uuid), private.is_creator(uuid), private.shares_tournament_with(uuid),
  private.is_blocked_with(uuid), private.leg_started(bigint, timestamptz, public.leg_result),
  private.bet_started(uuid), private.bet_visibility(uuid), private.can_see_bet(uuid),
  private.can_see_leg(uuid, bigint, timestamptz, public.leg_result)
  to authenticated;
-- private.leg_started_now / bet_started_now / fixture_has_started are internal: no grant to clients.
grant execute on function public.get_leaderboard(uuid), public.get_visible_bets(uuid, uuid[]),
  public.cancel_bet(uuid), public.odds_are_fresh(bigint), public.price_builder(jsonb, uuid),
  public.place_bet(uuid, uuid, jsonb, numeric, numeric, uuid), public.join_tournament(text) to authenticated;
revoke all on function public.erase_user(uuid) from public, anon, authenticated;
grant execute on function public.erase_user(uuid) to service_role;
revoke all on function public.settle_fixture(bigint), public.settle_bets(), public.close_tournament(uuid),
  public.close_due_tournaments() from public, anon, authenticated;
grant execute on function public.settle_fixture(bigint), public.settle_bets(), public.close_tournament(uuid),
  public.close_due_tournaments() to service_role;

-- read-only for the app
grant select on
  public.app_config, public.competitions, public.teams, public.fixtures, public.odds_snapshots,
  public.forecasts, public.current_forecasts, public.match_analyses, public.model_params,
  public.tournaments, public.tournament_competitions, public.tournament_prizes, public.tournament_members,
  public.invites, public.bets, public.settlements, public.corrections,
  public.my_balances, public.trophies, public.shares, public.reports
  to authenticated;
-- Review F-11: the sequential row ids of bet_legs and ledger_entries would show how much hidden activity there is, so the
-- clients get every column except id. Legs are addressed as (bet_id, leg_no). A client must name its columns (no select *).
grant select (bet_id, leg_no, fixture_id, legacy_fixture_ref, fixture_label, kickoff_at_placement, market, selection, line,
  team_side, price_group, pricing_source, margin_applied, probability_at_placement, odds_at_placement, forecast_id,
  odds_snapshot_id, result, result_at, void_reason) on public.bet_legs to authenticated;
grant select (tournament_id, user_id, entry_type, amount, bet_id, settlement_id, correction_id, idempotency_key, created_at)
  on public.ledger_entries to authenticated;
-- the few direct writes
grant select on public.profiles, public.profile_settings, public.blocks,
  public.assistant_settings, public.assistant_profiles to authenticated;
grant update (display_name, avatar_id) on public.profiles to authenticated;
grant update (sharing_enabled, copying_enabled) on public.profile_settings to authenticated;
grant insert (blocker_id, blocked_id), delete on public.blocks to authenticated;
grant update (risk_appetite, favourite_competition_ids, favourite_team_ids, preferred_markets, stake_style, note)
  on public.assistant_settings to authenticated;
grant delete on public.assistant_profiles to authenticated;
-- admins, api_spend_log, job_runs: nothing for the app.

-- ---------------------------------------------------------------------------------------------
-- Row-level security
-- ---------------------------------------------------------------------------------------------
alter table public.app_config              enable row level security;
alter table public.profiles                enable row level security;
alter table public.profile_settings        enable row level security;
alter table public.admins                  enable row level security;
alter table public.blocks                  enable row level security;
alter table public.competitions            enable row level security;
alter table public.teams                   enable row level security;
alter table public.fixtures                enable row level security;
alter table public.odds_snapshots          enable row level security;
alter table public.forecasts               enable row level security;
alter table public.model_params            enable row level security;
alter table public.match_analyses          enable row level security;
alter table public.api_spend_log           enable row level security;
alter table public.job_runs                enable row level security;
alter table public.tournaments             enable row level security;
alter table public.tournament_competitions enable row level security;
alter table public.tournament_prizes       enable row level security;
alter table public.invites                 enable row level security;
alter table public.tournament_members      enable row level security;
alter table public.bets                    enable row level security;
alter table public.bet_legs                enable row level security;
alter table public.settlements             enable row level security;
alter table public.corrections             enable row level security;
alter table public.ledger_entries          enable row level security;
alter table public.trophies                enable row level security;
alter table public.shares                  enable row level security;
alter table public.reports                 enable row level security;
alter table public.assistant_settings      enable row level security;
alter table public.assistant_profiles      enable row level security;

-- Shared reference data: any signed-in user may read; nobody writes from the app.
create policy app_config_read on public.app_config for select to authenticated using (true);
comment on policy app_config_read on public.app_config is 'B1, B5, B6: the app shows the limits the server enforces.';
create policy competitions_read on public.competitions for select to authenticated using (true);
comment on policy competitions_read on public.competitions is 'M1: every signed-in user sees the same competitions.';
create policy teams_read on public.teams for select to authenticated using (true);
comment on policy teams_read on public.teams is 'M1, M6: every signed-in user sees the same teams and images.';
create policy fixtures_read on public.fixtures for select to authenticated using (true);
comment on policy fixtures_read on public.fixtures is 'M1: every signed-in user sees the same fixtures.';
create policy odds_snapshots_read on public.odds_snapshots for select to authenticated using (true);
comment on policy odds_snapshots_read on public.odds_snapshots is 'M1, M2: bookmaker odds and fetch time, same for all.';
create policy forecasts_read on public.forecasts for select to authenticated using (kind <> 'shadow');
comment on policy forecasts_read on public.forecasts is
  'M2, M5: identical probabilities for every user; the shadow forecast is not shown until it is promoted.';
create policy model_params_read on public.model_params for select to authenticated using (true);
comment on policy model_params_read on public.model_params is 'CR-4: the parameters every forecast was made with are public to signed-in users.';
create policy match_analyses_read on public.match_analyses for select to authenticated using (true);
comment on policy match_analyses_read on public.match_analyses is 'M3: one stored analysis served to all.';

-- Profiles
create policy profiles_read on public.profiles for select to authenticated
  using (id = (select auth.uid()) or private.shares_tournament_with(id));
comment on policy profiles_read on public.profiles is
  'A2: a user reads their own profile and the name and avatar of people they share a tournament with. '
  '(Names behind share links are returned by the server function that resolves the link.)';
create policy profiles_update_own on public.profiles for update to authenticated
  using (id = (select auth.uid())) with check (id = (select auth.uid()));
comment on policy profiles_update_own on public.profiles is
  'A2: a user edits only their own display name and avatar (column grant limits the columns).';

create policy profile_settings_read_own on public.profile_settings for select to authenticated
  using (user_id = (select auth.uid()));
comment on policy profile_settings_read_own on public.profile_settings is
  'A1, S4: confirmation timestamps and switches are visible to their owner only.';
create policy profile_settings_update_own on public.profile_settings for update to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));
comment on policy profile_settings_update_own on public.profile_settings is
  'S4: a user flips only their own sharing and copy switches (column grant); the A1 timestamps are server-set.';

create policy blocks_read_own on public.blocks for select to authenticated
  using (blocker_id = (select auth.uid()));
comment on policy blocks_read_own on public.blocks is 'A4: a user sees whom they blocked, never who blocked them.';
create policy blocks_insert_own on public.blocks for insert to authenticated
  with check (blocker_id = (select auth.uid()));
comment on policy blocks_insert_own on public.blocks is 'A4: a user can block on their own behalf only.';
create policy blocks_delete_own on public.blocks for delete to authenticated
  using (blocker_id = (select auth.uid()));
comment on policy blocks_delete_own on public.blocks is 'A4: a user can lift their own blocks.';

-- Tournaments: non-members see nothing.
create policy tournaments_read_members on public.tournaments for select to authenticated
  using (private.is_member(id));
comment on policy tournaments_read_members on public.tournaments is
  'T1: invite-only — a tournament and its rules are visible to members only.';
create policy tournament_competitions_read_members on public.tournament_competitions for select to authenticated
  using (private.is_member(tournament_id));
comment on policy tournament_competitions_read_members on public.tournament_competitions is 'T1, T2: members only.';
create policy tournament_prizes_read_members on public.tournament_prizes for select to authenticated
  using (private.is_member(tournament_id));
comment on policy tournament_prizes_read_members on public.tournament_prizes is 'T1, T2: members only.';
create policy tournament_members_read_members on public.tournament_members for select to authenticated
  using (private.is_member(tournament_id));
comment on policy tournament_members_read_members on public.tournament_members is
  'T1, T6: the member list is visible to members only.';
create policy invites_read_creator on public.invites for select to authenticated
  using (private.is_creator(tournament_id));
comment on policy invites_read_creator on public.invites is
  'T1: only the creator lists invite codes; others redeem a code through join_tournament.';

-- Bets
create policy bets_read on public.bets for select to authenticated
  using (user_id = (select auth.uid()) or private.can_see_bet(id));
comment on policy bets_read on public.bets is
  'S2: the owner always. Fellow tournament members read the bet row only once EVERY leg has kicked off by server '
  'time; while some legs are still hidden they get the summary from get_visible_bets instead, and before the first '
  'kickoff nothing but a count. S1/S4/A4: feed shares to people in a tournament with the sharer, unless blocked or '
  'sharing is off, under the same leg-by-leg rule. No write policy exists: T3, T4.';
create policy bet_legs_read on public.bet_legs for select to authenticated
  using (private.can_see_leg(bet_id, fixture_id, kickoff_at_placement, result));
comment on policy bet_legs_read on public.bet_legs is
  'S2 (decision of 15 Nov): each leg of someone else''s tournament bet becomes readable at its own kickoff.';
create policy settlements_read on public.settlements for select to authenticated
  using (private.can_see_bet(bet_id));
comment on policy settlements_read on public.settlements is
  'T5, S2: a settlement lists every leg, so it follows the visibility of the whole bet.';
create policy corrections_read_members on public.corrections for select to authenticated
  using (private.is_member(tournament_id) and private.can_see_bet(bet_id));
comment on policy corrections_read_members on public.corrections is
  'T7: every correction is visible to all members of the tournament, as far as they may see the bet it is about '
  '(review F-6: a correction cannot reveal the stake of a hidden bet).';

create policy ledger_read_own on public.ledger_entries for select to authenticated
  using (user_id = (select auth.uid()));
comment on policy ledger_read_own on public.ledger_entries is
  'T3: a user reads their own ledger rows only (others'' stakes would leak hidden bets, S2); balances of other '
  'members come from get_leaderboard. There is deliberately no INSERT, UPDATE or DELETE policy.';

create policy trophies_read on public.trophies for select to authenticated
  using (user_id = (select auth.uid()) or private.shares_tournament_with(user_id));
comment on policy trophies_read on public.trophies is
  'A2, T6: trophies show on the winner''s profile to the same people who can see that profile.';

-- Shares and reports
create policy shares_read on public.shares for select to authenticated
  using (user_id = (select auth.uid())
         or (audience = 'feed' and revoked_at is null
             and private.bet_visibility(bet_id) in ('full', 'partial')));
comment on policy shares_read on public.shares is
  'S1, S2, S4, A4: the feed — a share appears only when at least part of the bet behind it is visible to the '
  'reader (for a tournament bet: from its first kickoff, never before) and neither side has blocked the other. '
  'Link shares are resolved by the server function, never listed.';
create policy reports_read_own on public.reports for select to authenticated
  using (reporter_id = (select auth.uid()));
comment on policy reports_read_own on public.reports is
  'A4: a reporter sees their own reports; the admin reads all of them outside the app.';

-- Assistant
create policy assistant_settings_read_own on public.assistant_settings for select to authenticated
  using (user_id = (select auth.uid()));
comment on policy assistant_settings_read_own on public.assistant_settings is 'P1: settings are private to their owner.';
create policy assistant_settings_update_own on public.assistant_settings for update to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));
comment on policy assistant_settings_update_own on public.assistant_settings is 'P1: only the owner edits them.';
create policy assistant_profiles_read_own on public.assistant_profiles for select to authenticated
  using (user_id = (select auth.uid()));
comment on policy assistant_profiles_read_own on public.assistant_profiles is
  'P5: a user can see what the assistant has learned about them — and nobody else can.';
create policy assistant_profiles_delete_own on public.assistant_profiles for delete to authenticated
  using (user_id = (select auth.uid()));
comment on policy assistant_profiles_delete_own on public.assistant_profiles is 'P5: reset = delete the row.';

-- admins, api_spend_log, job_runs: row-level security on and no policy = no access from the app.
