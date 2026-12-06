-- LOCAL TESTING ONLY. Checks for change requests CR-1..CR-9 of docs/v2/model/SERVER_JOB_DESIGN.md:
-- grid shape and sum, market probabilities consistent with the grid, forecast columns and rerun key,
-- model_params, provider keys, api_spend_log credits, the derived market odds row and the freshness rule.
-- Run after the stub and the migration. Prints "RESULT: passed N, failed M"; rolls back.
begin;
-- 0010: these checks predate the access gate; turn it off for this run (13_access_gate.sql tests the gate itself).
do $g$ begin if exists (select 1 from information_schema.columns where table_schema = 'public' and table_name = 'app_config' and column_name = 'access_gate_enforced') then update public.app_config set access_gate_enforced = false; end if; end $g$;
create schema t;
grant usage on schema t to authenticated, anon, service_role;
create table t.results (id serial, label text, ok boolean, note text);
grant insert, select on t.results to authenticated, anon, service_role;
grant usage on sequence t.results_id_seq to authenticated, anon, service_role;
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
declare n bigint;
begin
  begin execute stmt; get diagnostics n = row_count;
  exception
    when insufficient_privilege or restrict_violation or check_violation or unique_violation or not_null_violation or foreign_key_violation then
      insert into t.results (label, ok, note) values (label, true, 'refused: ' || sqlerrm); return;
    when others then
      insert into t.results (label, ok, note) values (label, false, 'unexpected error: ' || sqlerrm); return;
  end;
  insert into t.results (label, ok, note) values (label, n = 0, 'statement ran, rows: ' || n);
end $$;
-- a grid from a list of (h, a, n) cells
create function t.grid(cells jsonb, tail numeric default 0) returns jsonb language sql as $$
  select jsonb_build_object('max_goals', 10, 'unit', 0.000000001, 'tail_mass', tail,
    'n', (select jsonb_agg((select jsonb_agg(coalesce((select (c->>2)::bigint from jsonb_array_elements(cells) c
                                                       where (c->>0)::int = i and (c->>1)::int = j), 0) order by j)
                           from generate_series(0, 10) j) order by i) from generate_series(0, 10) i)) $$;
create function t.g1() returns jsonb language sql as
  $$ select t.grid('[[1,0,400000000],[1,1,300000000],[0,0,200000000],[2,3,100000000]]') $$;
grant execute on all functions in schema t to authenticated, anon, service_role;

insert into auth.users (id) values ('00000000-0000-0000-0000-00000000000a');
insert into public.competitions (name) values ('Test League');
insert into public.teams (name) values ('Home FC'), ('Away FC');
insert into public.fixtures (competition_id, home_team_id, away_team_id, kickoff_at)
  select c.id, min(tm.id), max(tm.id), now() + interval '1 day' from public.competitions c cross join public.teams tm group by c.id;
create table t.fx as select id as f from public.fixtures limit 1;
grant select on t.fx to authenticated;
insert into public.model_params (version, params) values
  ('p1', '{"blend_weight":0.7,"rho":-0.05,"max_goals":10,"freshness_hours":36}');

-- CR-1/CR-2: grid functions
select t.is('CR-1: a valid grid passes', $$select private.grid_valid(t.g1())::text$$, 'true');
select t.is('CR-2: match_result from cells', $$select (private.grid_markets(t.g1())->'match_result')::text$$, '{"1": 0.400000000, "2": 0.100000000, "X": 0.500000000}');
select t.is('CR-2: 1+X+2 = 1', $$select (select sum(v::numeric) from jsonb_each_text(private.grid_markets(t.g1())->'match_result') x(k, v))::text$$, '1.000000000');
select t.is('CR-2: 1X = 1 + X exactly', $$select ((private.grid_markets(t.g1())#>>'{double_chance,1X}')::numeric = (private.grid_markets(t.g1())#>>'{match_result,1}')::numeric + (private.grid_markets(t.g1())#>>'{match_result,X}')::numeric)::text$$, 'true');
select t.is('CR-2: btts yes', $$select private.grid_markets(t.g1())#>>'{btts,yes}'$$, '0.400000000');
select t.is('CR-2: over 1.5 and under 1.5 add to 1 and over 4.5 holds the 5-goal cell',
  $$select ((m#>>'{total_goals,1.5,over}')::numeric + (m#>>'{total_goals,1.5,under}')::numeric)::text || ':' || (m#>>'{total_goals,4.5,over}') from (select private.grid_markets(t.g1()) m) x$$, '1.000000000:0.100000000');
select t.is('CR-2: lines 0.5 to 4.5 all present', $$select count(*) from jsonb_object_keys(private.grid_markets(t.g1())->'total_goals')$$, '5');
select t.is('CR-1: sum off by one is invalid', $$select private.grid_valid(t.grid('[[0,0,999999999]]'))::text$$, 'false');
select t.is('CR-1: negative cell is invalid', $$select private.grid_valid(t.grid('[[0,0,1000000001],[1,1,-1]]'))::text$$, 'false');
select t.is('CR-1: tail_mass above 0.02 is invalid (R2-7: limit raised from 0.005 in 0005)', $$select private.grid_valid(t.grid('[[0,0,1000000000]]', 0.021))::text$$, 'false');
select t.is('CR-1: 10 rows is invalid', $$select private.grid_valid(jsonb_set(t.g1(), '{n}', (t.g1()->'n') - 10))::text$$, 'false');
select t.is('CR-1: a fractional cell is invalid', $$select private.grid_valid(jsonb_set(t.g1(), '{n,0,0}', '200000000.5'))::text$$, 'false');
select t.is('CR-1: max_goals 11 is invalid', $$select private.grid_valid(jsonb_set(t.g1(), '{max_goals}', '11'))::text$$, 'false');
select t.is('CR-1: garbage is invalid and does not raise', $$select private.grid_valid('{"n":"x"}')::text || private.grid_valid('[]')::text || private.grid_valid('null')::text$$, 'falsefalsefalse');

-- CR-1/CR-2/CR-3: forecast rows
insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities, lambda_home, lambda_away, rho, blend_weight, basis, params_version)
  values ((select f from t.fx), 'model', 'm1', t.g1(), private.grid_markets(t.g1()), 1.5, 1.1, -0.05, null, null, 'p1');
select t.is('CR-3: a model row with all new columns is stored', $$select count(*) from public.forecasts where kind = 'model' and params_version = 'p1' and lambda_home = 1.5$$, '1');
select t.is('CR-9: a blend row (basis blend, odds snapshot null) is stored', $$with i as (insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities, blend_weight, basis, params_version) values ((select f from t.fx), 'blend', 'm1', t.g1(), private.grid_markets(t.g1()), 0.7, 'blend', 'p1') returning 1) select count(*) from i$$, '1');
select t.refused('CR-1: a bad grid is refused', $$insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities) values ((select f from t.fx), 'model', 'bad', t.grid('[[0,0,999999999]]'), private.grid_markets(t.g1()))$$);
select t.refused('CR-1: "{}" is refused for a model row', $$insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities) values ((select f from t.fx), 'model', 'bad2', '{}', '{}')$$);
select t.refused('CR-2: probabilities that disagree with the grid are refused', $$insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities) values ((select f from t.fx), 'model', 'bad3', t.g1(), jsonb_set(private.grid_markets(t.g1()), '{match_result,1}', '0.41'))$$);
select t.refused('CR-2: a missing key is refused', $$insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities) values ((select f from t.fx), 'model', 'bad4', t.g1(), private.grid_markets(t.g1()) - 'btts')$$);
select t.is('CR-2: 9-decimal rounding is accepted (within 1e-9)', $$with i as (insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities) values ((select f from t.fx), 'model', 'ok5', t.g1(), jsonb_set(private.grid_markets(t.g1()), '{match_result,1}', '0.4000000004')) returning 1) select count(*) from i$$, '1');
select t.refused('CR-1: a market row with a grid is refused', $$insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities) values ((select f from t.fx), 'market', 'x', t.g1(), private.grid_markets(t.g1()))$$);
select t.is('CR-1: a market row without a grid is stored', $$with i as (insert into public.forecasts (fixture_id, kind, model_version, market_probabilities, basis) values ((select f from t.fx), 'market', 'x', '{"match_result":{"1":0.4,"X":0.3,"2":0.3}}', 'blend') returning 1) select count(*) from i$$, '1');
select t.refused('CR-1: a market row with no probabilities of any kind is refused', $$insert into public.forecasts (fixture_id, kind, model_version, market_probabilities) values ((select f from t.fx), 'market', 'x2', '{}')$$);
select t.refused('CR-1: a shadow row needs a grid', $$insert into public.forecasts (fixture_id, kind, model_version, market_probabilities) values ((select f from t.fx), 'shadow', 'x', '{}')$$);
select t.is('on_device: an optional labelled row without a grid is stored', $$with i as (insert into public.forecasts (fixture_id, kind, model_version, market_probabilities) values ((select f from t.fx), 'on_device', 'v1.3-device', '{"match_result":{"1":0.5,"X":0.3,"2":0.2}}') returning 1) select count(*) from i$$, '1');
select t.refused('on_device: with a grid it must still be a valid grid', $$insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities) values ((select f from t.fx), 'on_device', 'v1.3-device', t.grid('[[0,0,5]]'), '{}')$$);
select t.refused('CR-3: the same model row again is refused (rerun key, nulls equal)', $$insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities, params_version) values ((select f from t.fx), 'model', 'm1', t.g1(), private.grid_markets(t.g1()), 'p1')$$);
insert into public.odds_snapshots (fixture_id, source, bookmaker, prices, prices_hash) values ((select f from t.fx), 'the_odds_api', 'pinnacle', '{}', 'h1');
select t.is('CR-3: the same grid with a new odds snapshot is a new row', $$with i as (insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities, params_version, odds_snapshot_id, basis, blend_weight) values ((select f from t.fx), 'blend', 'm1', t.g1(), private.grid_markets(t.g1()), 'p1', (select id from public.odds_snapshots limit 1), 'blend', 0.7) returning 1) select count(*) from i$$, '1');
select t.refused('CR-3: basis model_only needs blend_weight 0', $$insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities, basis, blend_weight, params_version) values ((select f from t.fx), 'blend', 'm9', t.g1(), private.grid_markets(t.g1()), 'model_only', 0.7, 'p1')$$);
select t.refused('CR-3: a params_version that does not exist is refused', $$insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities, params_version) values ((select f from t.fx), 'model', 'm10', t.g1(), private.grid_markets(t.g1()), 'nope')$$);
select t.refused('CR-3: lambda must be positive', $$insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities, lambda_home) values ((select f from t.fx), 'model', 'm11', t.g1(), private.grid_markets(t.g1()), 0)$$);
select t.refused('CR-3: a new column is immutable too', $$update public.forecasts set rho = 0.2 where kind = 'model' and model_version = 'm1'$$);
select t.refused('CR-1: still no insert after kickoff', $$with k as (update public.fixtures set kickoff_at = now() where id = (select f from t.fx) returning 1) insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities) select (select f from t.fx), 'model', 'late', t.g1(), private.grid_markets(t.g1()) from k$$);

-- CR-4: model_params
select t.refused('CR-4: params without a required key are refused', $$insert into public.model_params (version, params) values ('p2', '{"blend_weight":0.7}')$$);
select t.refused('CR-4: a version is never changed', $$update public.model_params set note = 'x'$$);
select t.refused('CR-4: a version is never deleted', $$delete from public.model_params$$);
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.refused('CR-4, 0010: a signed-in user can no longer read the parameters (server-side IP)', $$select count(*) from public.model_params$$);
select t.refused('CR-4: a client cannot write them', $$insert into public.model_params (version, params) values ('p3', '{"blend_weight":0.7,"rho":0,"max_goals":10,"freshness_hours":36}')$$);
reset role;
set local role service_role;
select t.is('CR-4: the service role can add a version', $$with i as (insert into public.model_params (version, created_at, params) values ('p3', now() + interval '1 millisecond', '{"blend_weight":0.6,"rho":0,"max_goals":10,"freshness_hours":12}') returning 1) select count(*) from i$$, '1');
reset role;
delete from public.forecasts where false;

-- CR-5: provider keys
select t.is('CR-5: competition provider keys', $$with u as (update public.competitions set odds_api_sport_key = 'soccer_epl', football_data_code = 'PL', pilot_status = 'in' returning 1) select count(*) from u$$, '1');
select t.refused('CR-5: pilot_status is one of in, limited, out', $$update public.competitions set pilot_status = 'maybe'$$);
select t.is('CR-5: team provider keys', $$with u as (update public.teams set football_data_id = 57 where name = 'Home FC' returning 1) select count(*) from u$$, '1');
select t.refused('CR-5: team football_data_id is unique', $$update public.teams set football_data_id = 57 where name = 'Away FC'$$);
select t.is('CR-5: fixture keys', $$with u as (update public.fixtures set football_data_id = 1001, odds_api_id = 'abc', result_source = 'football_data', score_basis = 'regular_time' returning 1) select count(*) from u$$, '1');
select t.refused('CR-5: odds_api_id is unique when set', $$insert into public.fixtures (competition_id, home_team_id, away_team_id, kickoff_at, odds_api_id) select competition_id, home_team_id, away_team_id, now() + interval '2 days', 'abc' from public.fixtures limit 1$$);
select t.is('CR-5: many fixtures may have no odds_api_id', $$with i as (insert into public.fixtures (competition_id, home_team_id, away_team_id, kickoff_at) select competition_id, home_team_id, away_team_id, now() + interval '3 days' from public.fixtures limit 1 returning 1), j as (insert into public.fixtures (competition_id, home_team_id, away_team_id, kickoff_at) select competition_id, home_team_id, away_team_id, now() + interval '4 days' from public.fixtures limit 1 returning 1) select (select count(*) from i) + (select count(*) from j)$$, '2');
select t.refused('CR-5: score_basis is regular_time or unverified', $$update public.fixtures set score_basis = 'extra_time'$$);

-- CR-6: spend log
select t.is('CR-6: a football_data call with credits is logged', $$with i as (insert into public.api_spend_log (provider, purpose, credits, credits_remaining) values ('football_data', 'fixtures', 0, null) returning 1), j as (insert into public.api_spend_log (provider, purpose, credits, credits_remaining) values ('the_odds_api', 'odds', 2, 478) returning 1) select (select count(*) from i) + (select count(*) from j)$$, '2');
select t.refused('CR-6: credits cannot be negative', $$insert into public.api_spend_log (provider, purpose, credits) values ('the_odds_api', 'odds', -1)$$);

-- CR-7: derived market row and freshness
select t.refused('CR-7: a market row needs source derived and a basis', $$insert into public.odds_snapshots (fixture_id, source, bookmaker, prices, prices_hash) values ((select f from t.fx), 'the_odds_api', 'market', '{}', 'm')$$);
select t.refused('CR-7: a bookmaker row cannot claim a basis', $$insert into public.odds_snapshots (fixture_id, source, bookmaker, prices, prices_hash, basis) values ((select f from t.fx), 'the_odds_api', 'bet365', '{}', 'm', 'median')$$);
select t.is('CR-7: no market row: not fresh', $$select public.odds_are_fresh((select f from t.fx))::text$$, 'false');
insert into public.odds_snapshots (fixture_id, source, bookmaker, prices, prices_hash, basis, last_seen_at)
  values ((select f from t.fx), 'derived', 'market', '{}', 'mk', 'pinnacle', now() - interval '30 hours');
select t.is('CR-7: market row seen 30 h ago with freshness 12 h (newest version p3): not fresh', $$select public.odds_are_fresh((select f from t.fx))::text$$, 'false');
insert into public.model_params (version, created_at, params) values ('p4', now() + interval '1 second', '{"blend_weight":0.7,"rho":0,"max_goals":10,"freshness_hours":36}');
select t.is('CR-7: with freshness 36 h (newest version p4): fresh', $$select public.odds_are_fresh((select f from t.fx))::text$$, 'true');
update public.odds_snapshots set last_seen_at = now() - interval '40 hours' where bookmaker = 'market';
select t.is('CR-7: seen 40 h ago: not fresh', $$select public.odds_are_fresh((select f from t.fx))::text$$, 'false');
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.is('CR-7: a signed-in client may ask', $$select public.odds_are_fresh((select f from t.fx))::text$$, 'false');
select t.is('CR-9: current_forecasts has the blend row', $$select count(*) from public.current_forecasts where kind = 'blend'$$, '1');
reset role;

select 'FAILED: ' || label || ' (' || note || ')' from t.results where not ok order by id;
select 'RESULT: passed ' || count(*) filter (where ok) || ', failed ' || count(*) filter (where not ok) from t.results;
do $$ begin if exists (select 1 from t.results where not ok) then raise exception 'some checks failed'; end if; end $$;
rollback;
