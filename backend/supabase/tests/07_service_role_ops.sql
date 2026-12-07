-- LOCAL TESTING ONLY. The server jobs' operations run AS service_role (SET ROLE), and clients still cannot reach private objects.
-- Written after the live bug "permission denied for schema private" (fixtures trigger, fixed in migrations/0002). Load 0001 and 0002 first.
-- Run after the stub and the migration. Prints "RESULT: passed N, failed M"; rolls back.
begin;
-- 0010: these checks predate the access gate; turn it off for this run (13_access_gate.sql tests the gate itself).
do $g$ begin if exists (select 1 from information_schema.columns where table_schema = 'public' and table_name = 'app_config' and column_name = 'access_gate_enforced') then update public.app_config set access_gate_enforced = false; end if; end $g$;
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
create function t.grid(cells jsonb) returns jsonb language sql as $$
  select jsonb_build_object('max_goals', 10, 'unit', 0.000000001, 'tail_mass', 0,
    'n', (select jsonb_agg((select jsonb_agg(coalesce((select (c->>2)::bigint from jsonb_array_elements(cells) c
                                                       where (c->>0)::int = i and (c->>1)::int = j), 0) order by j)
                           from generate_series(0, 10) j) order by i) from generate_series(0, 10) i)) $$;
-- one leg as json
create function t.leg(fx bigint, market text, sel text, line numeric default null) returns jsonb language sql as $$
  select jsonb_build_object('fixture_id', fx, 'market', market, 'selection', sel, 'line', line) $$;
grant execute on all functions in schema t to authenticated, anon, service_role;


insert into auth.users (id) values (t.u('a')), (t.u('b'));
-- a grid and its probabilities as the job would send them (computed here as superuser, shipped as plain JSON)
create table t.g as select t.grid('[[1,0,400000000],[1,1,300000000],[0,0,200000000],[2,3,100000000]]') grid;
alter table t.g add column mp jsonb;
update t.g set mp = private.grid_markets(grid);
grant select on t.g to service_role, authenticated;

set local role service_role;
select t.is('service_role has no USAGE on schema private (nothing was granted to fix the bug)', $$select has_schema_privilege('service_role', 'private', 'USAGE')::text$$, 'false');
insert into public.competitions (name, country) values ('Test League', 'X');
insert into public.teams (name) values ('Home FC'), ('Away FC');
select t.is('insert a fixture as service_role (trigger INSERT path)', $$with i as (insert into public.fixtures (competition_id, home_team_id, away_team_id, kickoff_at, football_data_id, odds_api_id)
   select (select min(id) from public.competitions), (select min(id) from public.teams), (select max(id) from public.teams), now() + interval '2 days', 1, 'e1' returning id) select count(*) from i$$, '1');
insert into public.fixtures (competition_id, home_team_id, away_team_id, kickoff_at)
  select (select min(id) from public.competitions), (select min(id) from public.teams), (select max(id) from public.teams), now() + k.d
  from (values (interval '3 days'), (interval '4 days')) k(d);
reset role;
create table t.fx as select array_agg(id order by kickoff_at) f from public.fixtures;
grant select on t.fx to service_role, authenticated;
create function t.f(n int) returns bigint language sql stable as $$ select f[n] from t.fx $$;
grant execute on function t.f(int) to service_role, authenticated, anon;

set local role service_role;
select t.is('update kickoff_at as service_role (the failing PATCH)', $$with u as (update public.fixtures set kickoff_at = now() + interval '2 days 1 hour' where id = t.f(1) returning 1) select count(*) from u$$, '1');
select t.is('...a fixture that never started is not latched', $$select (started_at is null)::text from public.fixtures where id = t.f(1)$$, 'true');
select t.is('update other columns (result_source, score_basis, odds_api_id)', $$with u as (update public.fixtures set result_source = 'football_data', score_basis = 'regular_time', odds_api_id = 'e1b' where id = t.f(1) returning 1) select count(*) from u$$, '1');
select t.is('postponed as service_role', $$with u as (update public.fixtures set status = 'postponed' where id = t.f(2) returning 1) select count(*) from u$$, '1');
select t.is('...and back to scheduled with a new date', $$with u as (update public.fixtures set status = 'scheduled', kickoff_at = now() + interval '9 days' where id = t.f(2) returning 1) select count(*) from u$$, '1');
select t.is('finished with a score as service_role', $$with u as (update public.fixtures set kickoff_at = now() - interval '3 hours', status = 'finished', home_goals = 2, away_goals = 1, finished_at = now() where id = t.f(3) returning 1) select count(*) from u$$, '1');
select t.is('...the trigger latched it as started', $$select (started_at is not null)::text from public.fixtures where id = t.f(3)$$, 'true');
select t.is('...a later kickoff correction does not clear the latch', $$with u as (update public.fixtures set kickoff_at = now() + interval '5 days' where id = t.f(3) returning started_at) select (started_at is not null)::text from u$$, 'true');
select t.is('a PATCH over several rows', $$with u as (update public.fixtures set updated_at = now() where id in (select unnest(f) from t.fx) returning 1) select count(*) from u$$, '3');
select t.is('update teams (is_national, odds_api_name, football_data_id)', $$with u as (update public.teams set is_national = true, odds_api_name = 'Home', football_data_id = 5 where name = 'Home FC' returning 1) select count(*) from u$$, '1');
select t.is('insert a team', $$with i as (insert into public.teams (name, is_national) values ('Third FC', false) returning 1) select count(*) from i$$, '1');
select t.is('update competitions (provider keys)', $$with u as (update public.competitions set odds_api_sport_key = 'soccer_x', football_data_code = 'XX', pilot_status = 'in' returning 1) select count(*) from u$$, '1');
select t.is('insert model_params', $$with i as (insert into public.model_params (version, params) values ('p1', '{"blend_weight":0.7,"rho":-0.05,"max_goals":10,"freshness_hours":36}') returning 1) select count(*) from i$$, '1');
select t.is('insert odds_snapshots (a bookmaker row, a second one, the derived market row)', $$with i as (insert into public.odds_snapshots (fixture_id, source, bookmaker, prices, prices_hash, basis)
   select t.f(1), 'the_odds_api', 'pinnacle', '{}'::jsonb, 'h1', null::text union all select t.f(1), 'the_odds_api', 'bet365', '{}'::jsonb, 'h3', null
   union all select t.f(1), 'derived', 'market', '{"match_result":{"1":2.5}}'::jsonb, 'h2', 'pinnacle' returning 1) select count(*) from i$$, '3');
select t.is('update odds_snapshots.last_seen_at', $$with u as (update public.odds_snapshots set last_seen_at = now() where bookmaker = 'pinnacle' returning 1) select count(*) from u$$, '1');
select t.is('insert a blend forecast (guard trigger, grid check)', $$with i as (insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities, basis, blend_weight, params_version, odds_snapshot_id)
   select t.f(1), 'blend', 'm1', g.grid, g.mp, 'blend', 0.7, 'p1', (select id from public.odds_snapshots where bookmaker = 'pinnacle') from t.g g returning 1) select count(*) from i$$, '1');
select t.is('insert a model forecast and a market forecast', $$with i as (insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities, params_version)
   select t.f(1), 'model'::public.forecast_kind, 'm1', g.grid, g.mp, 'p1' from t.g g union all select t.f(1), 'market'::public.forecast_kind, 'm1', null::jsonb, '{"match_result":{"1":0.4,"X":0.3,"2":0.3}}'::jsonb, null from t.g g returning 1) select count(*) from i$$, '2');
select t.is('the same blend forecast again inserts nothing new', $$with i as (insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities, basis, blend_weight, params_version, odds_snapshot_id)
   select t.f(1), 'blend', 'm1', g.grid, g.mp, 'blend', 0.7, 'p1', (select id from public.odds_snapshots where bookmaker = 'pinnacle') from t.g g on conflict do nothing returning 1) select count(*) from i$$, '0');
select t.is('delete a forecast', $$with d as (delete from public.forecasts where kind = 'market' returning 1) select count(*) from d$$, '1');
select t.is('delete an odds snapshot nobody references', $$with d as (delete from public.odds_snapshots where bookmaker = 'bet365' returning 1) select count(*) from d$$, '1');
select t.is('delete the derived market row', $$with d as (delete from public.odds_snapshots where bookmaker = 'market' returning 1) select count(*) from d$$, '1');
select t.is('delete the forecast that references the pinnacle snapshot, then the snapshot', $$with d as (delete from public.forecasts where odds_snapshot_id is not null returning 1), e as (select 1) select count(*) from d$$, '1');
select t.is('...the snapshot can now be deleted', $$with d as (delete from public.odds_snapshots where bookmaker = 'pinnacle' returning 1) select count(*) from d$$, '1');
insert into public.odds_snapshots (fixture_id, source, bookmaker, prices, prices_hash) select t.f(1), 'the_odds_api', 'unibet', '{}'::jsonb, 'h9';
insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities, params_version, odds_snapshot_id)
  select t.f(1), 'model'::public.forecast_kind, 'm2', g.grid, g.mp, 'p1', (select id from public.odds_snapshots where bookmaker = 'unibet') from t.g g;
select t.refused('an odds snapshot that a forecast was made from cannot be deleted (reproducibility; delete the forecast first)', $$delete from public.odds_snapshots where bookmaker = 'unibet'$$);
select t.is('insert and finish a job_runs row', $$with i as (insert into public.job_runs (job, detail) values ('ingest', '{"calls":1}') returning id), u as (update public.job_runs set finished_at = now(), ok = true where id = (select id from i) returning 1) select count(*) from i$$, '1');
select t.is('update job_runs afterwards', $$with u as (update public.job_runs set ok = true, finished_at = now() returning 1) select count(*) from u$$, '1');
select t.is('insert api_spend_log rows (credits)', $$with i as (insert into public.api_spend_log (provider, purpose, credits, credits_remaining) values ('the_odds_api', 'odds', 2, 478), ('football_data', 'fixtures', 0, null) returning 1) select count(*) from i$$, '2');
select t.is('delete a fixture and its cascade (forecasts, odds)', $$with d as (delete from public.fixtures where id = t.f(2) returning 1) select count(*) from d$$, '1');
-- server functions the jobs call
select t.is('settle_bets() as service_role runs', $$select public.settle_bets()->>'bets_settled'$$, '0');
select t.is('settle_fixture() as service_role runs', $$select public.settle_fixture(t.f(3))->>'bets_settled'$$, '0');
select t.is('close_due_tournaments() as service_role runs', $$select public.close_due_tournaments()::text$$, '0');
select t.is('erase_user() as service_role runs', $$select public.erase_user(t.u('b'))$$, 'deleted');
reset role;

-- ---- clients still cannot reach private objects
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.refused('authenticated cannot call the fixtures trigger function', $$select private.latch_fixture_started()$$);
select t.refused('authenticated cannot call private.price_legs', $$select private.price_legs(t.u('a'), null, '[]')$$);
select t.refused('authenticated cannot call private.settle_bet', $$select private.settle_bet(gen_random_uuid())$$);
select t.refused('authenticated cannot call private.grid_valid', $$select private.grid_valid('{}')$$);
select t.refused('authenticated cannot call private.fail', $$select private.fail('X', 'P0001')$$);
select t.refused('authenticated cannot call private.check_stake_refund', $$select private.check_stake_refund()$$);
select t.refused('authenticated cannot call private.freeze_tournament_children', $$select private.freeze_tournament_children()$$);
select t.refused('authenticated cannot update fixtures', $$update public.fixtures set status = 'cancelled'$$);
select t.refused('authenticated cannot insert forecasts', $$insert into public.forecasts (fixture_id, kind, model_version, market_probabilities) values (1, 'market', 'x', '{"match_result":{}}')$$);
select t.refused('authenticated cannot write job_runs', $$insert into public.job_runs (job) values ('x')$$);
select t.refused('authenticated cannot read api_spend_log', $$select 1 from public.api_spend_log$$);
select t.refused('authenticated cannot settle', $$select public.settle_bets()$$);
select t.is('authenticated still reads fixtures', $$select count(*) from public.fixtures$$, '2');
select t.is('...and may still use the granted helpers (the policies need them)', $$select private.is_member(gen_random_uuid())::text$$, 'false');
reset role;
set local role anon;
select t.refused('anon has no USAGE on schema private', $$select private.is_member(gen_random_uuid())$$);
reset role;
select t.is('the set of private functions executable by authenticated is exactly the nine policy helpers plus is_approved (0010)',
  $$select count(*) from pg_proc p join pg_namespace n on n.oid = p.pronamespace where n.nspname = 'private' and has_function_privilege('authenticated', p.oid, 'EXECUTE')$$, '10');
select t.is('no private function is executable by service_role or anon',
  $$select count(*) from pg_proc p join pg_namespace n on n.oid = p.pronamespace where n.nspname = 'private' and (has_function_privilege('service_role', p.oid, 'EXECUTE') or has_function_privilege('anon', p.oid, 'EXECUTE'))$$, '0');

select 'FAILED: ' || label || ' (' || note || ')' from t.results where not ok order by id;
select 'RESULT: passed ' || count(*) filter (where ok) || ', failed ' || count(*) filter (where not ok) from t.results;
do $$ begin if exists (select 1 from t.results where not ok) then raise exception 'some checks failed'; end if; end $$;
rollback;
