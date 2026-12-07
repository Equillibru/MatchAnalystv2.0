-- LOCAL TESTING ONLY. Migration 0005: API-Football keys, odds sources, list_my_tournaments, grid tail 0.02, competitions.kind. Load 0001 to 0005 first.
-- Run after the stub and the migrations. Prints "RESULT: passed N, failed M"; rolls back.
begin;
-- 0010: these checks predate the access gate; turn it off for this run (13_access_gate.sql tests the gate itself).
do $g$ begin if exists (select 1 from information_schema.columns where table_schema = 'public' and table_name = 'app_config' and column_name = 'access_gate_enforced') then update public.app_config set access_gate_enforced = false; end if; end $g$;
-- 0006 turned terms enforcement on; this suite is about something else, so it switches it off inside its own (rolled back) transaction. 11_terms_order.sql covers enforcement.
update public.app_config set terms_enforced = false;
create schema t;
grant usage on schema t to authenticated, anon, service_role;
create table t.results (id serial, label text, ok boolean, note text);
grant insert, select on t.results to authenticated, anon, service_role;
grant usage on sequence t.results_id_seq to authenticated, anon, service_role;
create function t.u(x text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-00000000000' || x)::uuid $$;
create function t.tn(n int) returns uuid language sql immutable as $$ select ('10000000-0000-0000-0000-00000000000' || n)::uuid $$;
create function t.is(label text, stmt text, want text) returns void language plpgsql as $$
declare got text;
begin
  begin execute stmt into got;
  exception when others then
    insert into t.results (label, ok, note) values (label, false, 'error: ' || sqlerrm); return;
  end;
  insert into t.results (label, ok, note)
  values (label, got is not distinct from want, 'got ' || coalesce(got, 'null') || ', want ' || coalesce(want, 'null'));
end $$;
create function t.refused(label text, stmt text) returns void language plpgsql as $$
begin
  begin execute stmt;
  exception when insufficient_privilege or restrict_violation or check_violation then
    insert into t.results (label, ok, note) values (label, true, 'refused: ' || sqlerrm); return;
  when others then
    insert into t.results (label, ok, note) values (label, false, 'unexpected error: ' || sqlerrm); return;
  end;
  insert into t.results (label, ok, note) values (label, false, 'statement ran');
end $$;
-- the statement must fail with exactly this API code (the exception message)
create function t.err(label text, stmt text, code text) returns void language plpgsql as $$
begin
  begin execute stmt;
  exception when others then
    insert into t.results (label, ok, note) values (label, sqlerrm = code, 'raised ' || sqlerrm || ', want ' || code); return;
  end;
  insert into t.results (label, ok, note) values (label, false, 'no error, want ' || code);
end $$;
create function t.uniq(label text, stmt text) returns void language plpgsql as $$
begin
  begin execute stmt;
  exception when unique_violation then
    insert into t.results (label, ok, note) values (label, true, 'refused: ' || sqlerrm); return;
  when others then
    insert into t.results (label, ok, note) values (label, false, 'unexpected error: ' || sqlerrm); return;
  end;
  insert into t.results (label, ok, note) values (label, false, 'statement ran');
end $$;
create function t.grid(cells jsonb, tail numeric default 0) returns jsonb language sql as $$
  select jsonb_build_object('max_goals', 10, 'unit', 0.000000001, 'tail_mass', tail,
    'n', (select jsonb_agg((select jsonb_agg(coalesce((select (c->>2)::bigint from jsonb_array_elements(cells) c
                                                       where (c->>0)::int = i and (c->>1)::int = j), 0) order by j)
                           from generate_series(0, 10) j) order by i) from generate_series(0, 10) i)) $$;
create function t.mk(req text, name text default 'Winter Cup') returns jsonb language sql stable as $$
  select public.create_tournament(req::uuid, name, now() + interval '1 hour', now() + interval '30 days', (select array[min(id)] from public.competitions where kind = 'league'), 100,
    array['match_result'], '{"type":"none"}', 500, '[]') $$;
grant execute on all functions in schema t to authenticated, anon, service_role;

insert into auth.users (id) values (t.u('a')), (t.u('b')), (t.u('c')), (t.u('d'));

-- ===== 1. competitions: league id, mirror of api_football_id, kind
insert into public.competitions (name, api_football_id, is_international) values ('Old Style League', 39, false);
select t.is('insert with api_football_id only: api_football_league_id mirrors it', $$select api_football_league_id::text from public.competitions where name = 'Old Style League'$$, '39');
insert into public.competitions (name, api_football_league_id, is_international) values ('New Style League', 61, false);
select t.is('insert with api_football_league_id only: api_football_id mirrors it', $$select api_football_id::text from public.competitions where name = 'New Style League'$$, '61');
update public.competitions set api_football_league_id = 78 where name = 'Old Style League';
select t.is('update of the league id moves api_football_id too', $$select api_football_id::text from public.competitions where name = 'Old Style League'$$, '78');
update public.competitions set api_football_id = 135 where name = 'Old Style League';
select t.is('update of api_football_id moves the league id too', $$select api_football_league_id::text from public.competitions where name = 'Old Style League'$$, '135');
select t.refused('different values in one write are refused', $$update public.competitions set api_football_id = 1, api_football_league_id = 2 where name = 'Old Style League'$$);
select t.uniq('api_football_league_id is unique', $$insert into public.competitions (name, api_football_league_id) values ('Dup', 61)$$);
select t.is('many competitions without a league id are fine (unique ignores nulls)', $$with i as (insert into public.competitions (name) values ('N1'), ('N2') returning 1) select count(*) from i$$, '2');
insert into public.competitions (name, is_international) values ('UEFA Test Cup', true), ('Friendlies', true), ('Plain League', false);
update public.competitions set kind = null where name in ('UEFA Test Cup', 'Friendlies', 'Plain League', 'Old Style League');
select t.refused('kind: only league, club_cup, national', $$update public.competitions set kind = 'cup' where name = 'Plain League'$$);
insert into public.model_params (version, params) values ('p1', '{"blend_weight":0.7,"rho":-0.05,"max_goals":10,"freshness_hours":36}');
-- re-run 0005 itself: it must be idempotent, backfill kind and add model_params v2
\ir ../migrations/0005_api_football.sql
select t.is('re-running 0005 backfills kind: plain league', $$select kind from public.competitions where name = 'Plain League'$$, 'league');
select t.is('...a UEFA club cup', $$select kind from public.competitions where name = 'UEFA Test Cup'$$, 'club_cup');
select t.is('...another international competition is national', $$select kind from public.competitions where name = 'Friendlies'$$, 'national');
select t.is('re-running 0005 added model_params v2 = v1 plus max_tail 0.02', $$select (params->>'max_tail') || ':' || (params->>'blend_weight') from public.model_params where version = 'v2'$$, '0.02:0.7');
select t.is('...once', $$select count(*) from public.model_params where version = 'v2'$$, '1');

-- ===== 2. teams and fixtures: api_football_id unique, writable by the server only
insert into public.competitions (name, api_football_league_id) values ('Test League', 999);
set local role service_role;
insert into public.teams (name, api_football_id) values ('Home FC', 33), ('Away FC', 34), ('Nobody 1', null), ('Nobody 2', null);
insert into public.fixtures (api_football_id, competition_id, home_team_id, away_team_id, kickoff_at)
  select 1000001, (select id from public.competitions where name = 'Test League'), (select id from public.teams where api_football_id = 33), (select id from public.teams where api_football_id = 34), now() + interval '2 days';
select t.is('service_role wrote team and fixture api_football_id', $$select (select count(*) from public.teams where api_football_id is not null) || ':' || (select count(*) from public.fixtures where api_football_id = 1000001)$$, '2:1');
select t.uniq('teams.api_football_id is unique', $$insert into public.teams (name, api_football_id) values ('Dup', 33)$$);
select t.uniq('fixtures.api_football_id is unique', $$insert into public.fixtures (api_football_id, competition_id, home_team_id, away_team_id, kickoff_at) select 1000001, competition_id, home_team_id, away_team_id, now() + interval '3 days' from public.fixtures$$);
select t.is('...but fixtures without it can repeat', $$with i as (insert into public.fixtures (competition_id, home_team_id, away_team_id, kickoff_at) select competition_id, home_team_id, away_team_id, now() + interval '4 days' from public.fixtures where api_football_id = 1000001 returning 1) select count(*) from i$$, '1');
select t.is('service_role updates competitions.api_football_league_id', $$with u as (update public.competitions set api_football_league_id = 1000 where name = 'Test League' returning 1) select count(*) from u$$, '1');
select t.is('...and api_football_id followed', $$select api_football_id::text from public.competitions where name = 'Test League'$$, '1000');
reset role;
create table t.fx as select (select id from public.fixtures where api_football_id = 1000001) f;
grant select on t.fx to authenticated, service_role;
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.is('authenticated reads the new columns', $$select (select count(*) from public.competitions where api_football_league_id is not null and kind is not null) > 0 and (select api_football_id from public.teams order by api_football_id limit 1) = 33 and (select api_football_id from public.fixtures where api_football_id is not null) = 1000001$$, 'true');
select t.refused('authenticated cannot write teams.api_football_id', $$update public.teams set api_football_id = 5 where api_football_id = 33$$);
select t.refused('authenticated cannot write competitions.kind', $$update public.competitions set kind = 'league'$$);
select t.refused('authenticated cannot write fixtures', $$update public.fixtures set api_football_id = 5$$);
set local role anon;
select t.refused('anon cannot read competitions', $$select api_football_league_id from public.competitions$$);
reset role;

-- ===== 3. odds_snapshots: both providers side by side, market row semantics unchanged
set local role service_role;
insert into public.odds_snapshots (fixture_id, source, bookmaker, prices, prices_hash)
  select f, 'api_football', 'Pinnacle', '{"match_result":{"1":2.1,"X":3.4,"2":3.6}}'::jsonb, 'h1' from t.fx
  union all select f, 'the_odds_api', 'Pinnacle', '{"match_result":{"1":2.1,"X":3.4,"2":3.6}}'::jsonb, 'h1' from t.fx
  union all select f, 'the_odds_api', 'pinnacle', '{"match_result":{"1":2.1,"X":3.4,"2":3.6}}'::jsonb, 'h1' from t.fx;
select t.is('same fixture, bookmaker and prices hash from two sources coexist', $$select count(*) from public.odds_snapshots where bookmaker = 'Pinnacle'$$, '2');
select t.is('...an api_football row carries its source', $$select count(*) from public.odds_snapshots where source = 'api_football'$$, '1');
insert into public.odds_snapshots (fixture_id, source, bookmaker, prices, prices_hash, basis) select f, 'derived', 'market', '{"match_result":{"1":2.1,"X":3.4,"2":3.6}}', 'm1', 'pinnacle' from t.fx;
select t.is('the derived market row is accepted as before', $$select count(*) from public.odds_snapshots where bookmaker = 'market'$$, '1');
select t.refused('market row from a provider source is refused', $$insert into public.odds_snapshots (fixture_id, source, bookmaker, prices, prices_hash, basis) select f, 'api_football', 'market', '{}', 'm2', 'median' from t.fx$$);
select t.refused('a provider bookmaker row marked derived is refused', $$insert into public.odds_snapshots (fixture_id, source, bookmaker, prices, prices_hash) select f, 'derived', 'Bet365', '{}', 'm3' from t.fx$$);
select t.refused('unknown source is refused', $$insert into public.odds_snapshots (fixture_id, source, bookmaker, prices, prices_hash) select f, 'bet365_scraper', 'X', '{}', 'm4' from t.fx$$);
reset role;
set local role authenticated;
select t.is('clients read odds of both sources', $$select count(*) from public.odds_snapshots$$, '4');
reset role;

-- ===== 4. list_my_tournaments
create table t.res (k text primary key, v text);
grant select, insert on t.res to authenticated, service_role;
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.is('a: no tournaments yet, empty list', $$select count(*) from public.list_my_tournaments()$$, '0');
insert into t.res select 't1', t.mk('40000000-0000-0000-0000-0000000000a1', 'Alpha Cup')->>'id';
insert into t.res select 'code', (public.create_invite((select v::uuid from t.res where k = 't1'))->'invite'->>'code');
select t.is('a: one tournament, member_count 1, creator role', $$select (x->>'name') || ':' || (x->>'member_count') || ':' || (x->>'my_role') || ':' || (x->>'status') from public.list_my_tournaments() x$$, 'Alpha Cup:1:creator:open');
select t.is('a: the object is the flat tournament object (no nesting)', $$select (x ? 'id' and x ? 'competition_ids' and x ? 'prizes' and x ? 'staking_rule' and x ? 'starting_balance' and not x ? 'tournament')::text from public.list_my_tournaments() x$$, 'true');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.is('b: sees nothing before joining', $$select count(*) from public.list_my_tournaments()$$, '0');
select t.is('b joins with the code', $$select public.join_tournament((select v from t.res where k = 'code'))->>'tournament_id' is not null$$, 'true');
select t.is('b: now one tournament, member_count 2, member role', $$select (x->>'member_count') || ':' || (x->>'my_role') from public.list_my_tournaments() x$$, '2:member');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000c';
insert into t.res select 't2', t.mk('40000000-0000-0000-0000-0000000000c1', 'Gamma Cup')->>'id';
select t.is('c: only their own tournament, member_count 1 (no leak of a and b)', $$select count(*) || ':' || max(x->>'name') || ':' || max(x->>'member_count') from public.list_my_tournaments() x$$, '1:Gamma Cup:1');
select t.is('c: the list never carries member ids', $$select (select count(*) from public.list_my_tournaments() x where x::text ~ '00000000-0000-0000-0000-00000000000[ab]')::text$$, '0');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.is('a: still only Alpha Cup', $$select count(*) || ':' || max(x->>'name') from public.list_my_tournaments() x$$, '1:Alpha Cup');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000d';
select t.is('d (member of nothing) gets an empty list', $$select count(*) from public.list_my_tournaments()$$, '0');
reset request.jwt.claim.sub;
select t.err('not signed in: NOT_SIGNED_IN', $$select count(*) from public.list_my_tournaments()$$, 'NOT_SIGNED_IN');
set local role anon;
select t.refused('anon cannot call it', $$select count(*) from public.list_my_tournaments()$$);
reset role;

-- ===== 5. grid tail limit 0.02 (R2-7)
select t.is('grid_valid: tail 0.006 is valid now', $$select private.grid_valid(t.grid('[[0,0,1000000000]]', 0.006))::text$$, 'true');
select t.is('grid_valid: tail 0.02 is valid', $$select private.grid_valid(t.grid('[[0,0,1000000000]]', 0.02))::text$$, 'true');
select t.is('grid_valid: tail 0.0200001 is not', $$select private.grid_valid(t.grid('[[0,0,1000000000]]', 0.0200001))::text$$, 'false');
select t.is('grid_valid: tail 0.005 and 0 still valid (backward compatible)', $$select (private.grid_valid(t.grid('[[0,0,1000000000]]', 0.005)) and private.grid_valid(t.grid('[[0,0,1000000000]]', 0)))::text$$, 'true');
select t.is('grid_valid: negative tail is not', $$select private.grid_valid(t.grid('[[0,0,1000000000]]', -0.001))::text$$, 'false');
select t.is('grid_valid: cells not summing to 1e9 are still refused', $$select private.grid_valid(t.grid('[[0,0,999999999]]', 0.01))::text$$, 'false');
create table t.mp as select private.grid_markets(t.grid('[[1,0,400000000],[1,1,300000000],[0,0,200000000],[2,3,100000000]]')) a, private.grid_markets(t.grid('[[0,0,1000000000]]')) b;
grant select on t.mp to service_role;
set local role service_role;
insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities, basis, blend_weight, params_version)
  select f, 'blend', 'm1', t.grid('[[1,0,400000000],[1,1,300000000],[0,0,200000000],[2,3,100000000]]', 0.0059),
         (select a from t.mp), 'blend', 0.7, 'p1' from t.fx;
select t.is('service_role stores a forecast with tail 0.0059 (the Bayern v Koln case)', $$select count(*) from public.forecasts where fixture_id = (select f from t.fx)$$, '1');
select t.err('a forecast with tail 0.03 is refused with the updated text', $$insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities, basis, blend_weight, params_version) select f, 'blend', 'm2', t.grid('[[0,0,1000000000]]', 0.03), (select b from t.mp), 'blend', 0.7, 'p1' from t.fx$$,
  'scoreline_table must be 11 x 11 non-negative integers summing to 1000000000 (max_goals 10, unit 1e-9, tail_mass <= 0.02)');
reset role;

select 'FAILED: ' || label || ' (' || note || ')' from t.results where not ok order by id;
select 'RESULT: passed ' || count(*) filter (where ok) || ', failed ' || count(*) filter (where not ok) from t.results;
do $$ begin if exists (select 1 from t.results where not ok) then raise exception 'some checks failed'; end if; end $$;
rollback;
