-- 0005: API-Football becomes the primary data source (owner has the Pro plan), plus the tournament list and two Model backlog items.
-- Additive and idempotent; 0001-0004 are deployed and not edited. No table and no policy is added (apply.sh counts stay 29 tables / 32 policies);
-- three columns, one trigger function, one RPC are. Existing grants are untouched: clients read competitions, teams, fixtures and odds_snapshots with
-- table-level SELECT, so the new columns are readable by `authenticated` automatically; service_role writes them as before.
--
--  1. competitions.api_football_league_id  integer, unique where not null. 0001 already has competitions.api_football_id (unique, the league id,
--     seeded from v1.3 Competitions.kt: 39, 61, 78, ...). The two are kept equal by a trigger, so either name works for the Model agent and for
--     rows that exist today (backfilled below). teams.api_football_id and fixtures.api_football_id already exist in 0001 and are unique (nulls
--     allowed, which is what "unique where not null" means in Postgres): nothing to add. fixtures.api_football_id stays bigint (a superset of integer).
--  2. odds_snapshots: `source` already exists (0001, not null, check in api_football / the_odds_api / derived), so no new column. The check
--     (bookmaker = 'market') = (source = 'derived') and the basis check are unchanged, so the composite 'market' row semantics do not move.
--     There is no unique key on the table other than the id, so rows of the two sources cannot collide; the lookup index below is
--     (fixture_id, source, bookmaker, fetched_at desc), which is the "latest row per fixture, source and bookmaker" access of the ingest.
--  3. public.list_my_tournaments(): the caller's tournaments as the flat Tournament object (with member_count), my_role, joined_at, my_final_rank.
--  4. R2-7: private.grid_valid accepts tail_mass up to 0.02 (was 0.005); guard_forecast's error text follows; model_params v2 (below).
--  5. R2-9: competitions.kind (league / club_cup / national), backfilled from the seed rule.

-- ---- 1. competitions.api_football_league_id, mirrored with api_football_id
alter table public.competitions add column if not exists api_football_league_id integer;
update public.competitions set api_football_league_id = api_football_id where api_football_league_id is null and api_football_id is not null;
update public.competitions set api_football_id = api_football_league_id where api_football_id is null and api_football_league_id is not null;
create unique index if not exists competitions_api_football_league_id_key on public.competitions (api_football_league_id) where api_football_league_id is not null;
comment on column public.competitions.api_football_league_id is
  'M1: API-Football league id (primary data source). Always equal to api_football_id (a trigger mirrors whichever of the two is written); '
  'null when the competition is not in API-Football. Unique when set.';

create or replace function private.sync_competition_af_id() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if tg_op = 'INSERT' then
    new.api_football_league_id := coalesce(new.api_football_league_id, new.api_football_id);
    new.api_football_id := coalesce(new.api_football_id, new.api_football_league_id);
  else
    if new.api_football_league_id is distinct from old.api_football_league_id and new.api_football_id is not distinct from old.api_football_id then
      new.api_football_id := new.api_football_league_id;
    elsif new.api_football_id is distinct from old.api_football_id and new.api_football_league_id is not distinct from old.api_football_league_id then
      new.api_football_league_id := new.api_football_id;
    end if;
  end if;
  if new.api_football_league_id is distinct from new.api_football_id then
    raise exception 'competitions.api_football_id and api_football_league_id must be equal' using errcode = 'check_violation';
  end if;
  return new;
end;
$$;
comment on function private.sync_competition_af_id() is
  'Keeps competitions.api_football_id and api_football_league_id equal (both are the API-Football league id). SECURITY DEFINER, no grant.';
revoke all on function private.sync_competition_af_id() from public, anon, authenticated, service_role;
drop trigger if exists competitions_sync_af_id on public.competitions;
create trigger competitions_sync_af_id before insert or update on public.competitions
  for each row execute function private.sync_competition_af_id();

-- ---- 2. odds_snapshots: lookup index, comment names both sources
create index if not exists odds_snapshots_source_idx on public.odds_snapshots (fixture_id, source, bookmaker, fetched_at desc);
comment on table public.odds_snapshots is
  'M1: bookmaker odds with fetch time and source (api_football = primary, the_odds_api = fallback, derived = the market row). One row per '
  'fixture, source and bookmaker each time the prices change (prices_hash); an unchanged fetch only moves last_seen_at, which keeps the table '
  'small on the free tier. T4: a bet leg priced from the bookmaker points at the snapshot used. CR-7: bookmaker is the provider''s '
  'bookmaker key, plus one derived series per fixture, bookmaker = ''market'' (source ''derived''), whichever provider the inputs came from. '
  'The market row carries PAYOUT odds (Pinnacle''s own, or the per-outcome lower median of the other bookmakers; basis says which), because '
  'place_bet pays them as bookmaker odds; the de-vigged probabilities live in the kind = ''market'' forecast row. The blend and scoring use '
  'that row. Freshness (CR-7): odds_are_fresh(fixture) is false when the newest market row was last seen more than model_params '
  'freshness_hours ago; such a fixture is not bettable.';

-- ---- 3. tournament list for the app
create or replace function public.list_my_tournaments() returns setof jsonb
language plpgsql stable security definer set search_path = '' as $$
declare v_uid uuid := (select auth.uid());
begin
  if v_uid is null then raise exception 'NOT_SIGNED_IN' using errcode = 'insufficient_privilege'; end if;
  return query
    select private.tournament_json(t.id) || jsonb_build_object('my_role', m.role, 'joined_at', m.joined_at, 'my_final_rank', m.final_rank)
      from public.tournament_members m join public.tournaments t on t.id = m.tournament_id
     where m.user_id = v_uid
     order by t.created_at desc, t.id;
end;
$$;
comment on function public.list_my_tournaments() is
  'T1: the tournaments the caller is a member of, newest first, each the flat Tournament object (including member_count, a count only: no member '
  'is named) plus my_role, joined_at and my_final_rank. Other tournaments are not visible. Error: NOT_SIGNED_IN.';
revoke all on function public.list_my_tournaments() from public, anon;
grant execute on function public.list_my_tournaments() to authenticated;

-- ---- 4. R2-7: tail validity limit 0.02 (widening only: every grid valid before is still valid; stored forecasts are not re-checked)
create or replace function private.grid_valid(g jsonb) returns boolean
language plpgsql immutable set search_path = '' as $$
declare r jsonb; c jsonb; total numeric := 0; v numeric; i int; j int;
begin
  if jsonb_typeof(g) is distinct from 'object' then return false; end if;
  if jsonb_typeof(g->'max_goals') is distinct from 'number' or (g->>'max_goals')::numeric <> 10 then return false; end if;
  if jsonb_typeof(g->'unit') is distinct from 'number' or (g->>'unit')::numeric <> 0.000000001 then return false; end if;
  if jsonb_typeof(g->'tail_mass') is distinct from 'number'
     or (g->>'tail_mass')::numeric < 0 or (g->>'tail_mass')::numeric > 0.02 then return false; end if;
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
  'CR-1, R2-7: is this a scoreline grid {max_goals: 10, unit: 1e-9, n: 11x11 non-negative integers summing to exactly '
  '1,000,000,000, tail_mass 0..0.02}? n[h][a] is the probability of exactly h home and a away goals; no overflow cell. '
  'The tail limit was 0.005 until 0005.';

-- guard_forecast: body of 0001 with the error text updated (CREATE OR REPLACE keeps the trigger binding and grants)
create or replace function private.guard_forecast() returns trigger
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
        raise exception 'scoreline_table must be 11 x 11 non-negative integers summing to 1000000000 (max_goals 10, unit 1e-9, tail_mass <= 0.02)'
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

-- model_params v2 = the newest existing version plus max_tail 0.02 (R2-7). Only when a row exists and v2 does not: on an empty table the seed of
-- the Model agent inserts v1 later, and a v2 inserted here first would be older than that v1 and lose the "newest version" race.
insert into public.model_params (version, params, note)
select 'v2', mp.params || '{"max_tail": 0.02}'::jsonb, 'R2-7: as ' || mp.version || ' plus max_tail 0.02 (grid tail limit raised from 0.005)'
  from public.model_params mp
 where not exists (select 1 from public.model_params x where x.version = 'v2')
 order by mp.created_at desc limit 1;

-- ---- 5. R2-9: competitions.kind
alter table public.competitions add column if not exists kind text;
do $$ begin
  if not exists (select 1 from pg_constraint where conname = 'competitions_kind_check' and conrelid = 'public.competitions'::regclass) then
    alter table public.competitions add constraint competitions_kind_check check (kind in ('league', 'club_cup', 'national'));
  end if;
end $$;
-- same rule as model/server/seed.py comp_kind(): national leagues = league; UEFA club cups (except the Nations League) = club_cup; other international = national
update public.competitions set kind = case
    when name in ('UEFA Nations League', 'World Cup Qualifiers (Europe)', 'Africa Cup of Nations', 'Africa Cup of Nations Qualifiers') then 'national'
    when name in ('UEFA Champions League', 'UEFA Europa League', 'UEFA Conference League') then 'club_cup'
    when not is_international then 'league'
    when name like '%UEFA%' and name not like '%Nations%' then 'club_cup'
    else 'national' end
 where kind is null;
comment on column public.competitions.kind is
  'R2-9: league (domestic league), club_cup (UEFA club competitions) or national (national-team competitions). is_international is true for both '
  'club_cup and national, so it cannot tell them apart. Null for a row inserted without it; the ingest job fills it from the seed.';
