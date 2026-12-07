-- LOCAL TESTING ONLY. Migration 0004 (QA round 3): goals lines, overflow at the odds cap, hidden ledger columns. Load 0001 to 0004 first.
-- Run after the stub and the migration. Prints "RESULT: passed N, failed M"; rolls back.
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
create function t.grid(cells jsonb) returns jsonb language sql as $$
  select jsonb_build_object('max_goals', 10, 'unit', 0.000000001, 'tail_mass', 0,
    'n', (select jsonb_agg((select jsonb_agg(coalesce((select (c->>2)::bigint from jsonb_array_elements(cells) c
                                                       where (c->>0)::int = i and (c->>1)::int = j), 0) order by j)
                           from generate_series(0, 10) j) order by i) from generate_series(0, 10) i)) $$;
-- one leg as json
create function t.leg(fx bigint, market text, sel text, line numeric default null) returns jsonb language sql as $$
  select jsonb_build_object('fixture_id', fx, 'market', market, 'selection', sel, 'line', line) $$;
grant execute on all functions in schema t to authenticated, anon, service_role;


insert into auth.users (id) values (t.u('a'));
insert into public.competitions (name) values ('Test League');
insert into public.teams (name) values ('Home FC'), ('Away FC');
insert into public.fixtures (competition_id, home_team_id, away_team_id, kickoff_at)
  select (select min(id) from public.competitions), (select min(id) from public.teams), (select max(id) from public.teams), now() + (k || ' days')::interval from generate_series(1, 6) k;
create table t.fx as select array_agg(id order by kickoff_at) f from public.fixtures;
grant select on t.fx to authenticated, service_role;
create function t.f(n int) returns bigint language sql stable as $$ select f[n] from t.fx $$;
grant execute on function t.f(int) to authenticated, service_role;
insert into public.model_params (version, params) values ('p1', '{"blend_weight":0.7,"rho":-0.05,"max_goals":10,"freshness_hours":36}');
insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities, basis, blend_weight, params_version)
  select t.f(n), 'blend', 'm1', t.grid('[[1,0,400000000],[1,1,300000000],[0,0,200000000],[2,3,100000000]]'),
         private.grid_markets(t.grid('[[1,0,400000000],[1,1,300000000],[0,0,200000000],[2,3,100000000]]')), 'blend', 0.7, 'p1'
  from generate_series(1, 6) n;
insert into public.odds_snapshots (fixture_id, source, bookmaker, prices, prices_hash, basis)
  select t.f(n), 'derived', 'market', '{"match_result":{"1":300,"X":3.0,"2":8.0}}', 'h' || n, 'pinnacle' from generate_series(1, 6) n;
insert into public.tournaments (id, creator_id, name, starts_at, ends_at, starting_balance, allowed_markets, odds_cap) values
  (t.tn(1), t.u('a'), 'Main', now() - interval '1 day', now() + interval '30 days', 1000, '{match_result,double_chance,btts,total_goals}', 500);
insert into public.tournament_competitions (tournament_id, competition_id) values (t.tn(1), (select min(id) from public.competitions));
insert into public.tournament_members (tournament_id, user_id, role) values (t.tn(1), t.u('a'), 'creator');
insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, idempotency_key) values (t.tn(1), t.u('a'), 'starting_balance', 1000, 'start:a');

set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
-- M-1 and L-2: lines
select t.err('M-1: line 1.96 is refused', $$select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'total_goals', 'over', 1.96)), null)$$, 'INVALID_REQUEST');
select t.err('M-1: line 2.04 is refused', $$select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'total_goals', 'under', 2.04)), null)$$, 'INVALID_REQUEST');
select t.err('M-1: line 2.25 is refused', $$select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'total_goals', 'over', 2.25)), null)$$, 'INVALID_REQUEST');
select t.err('M-1: a whole line (2.0) is refused too, only x.5 exists', $$select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'total_goals', 'over', 2.0)), null)$$, 'INVALID_REQUEST');
select t.err('L-2: over 5.5 is INVALID_REQUEST, not CONTRADICTORY_LEGS', $$select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'total_goals', 'over', 5.5)), null)$$, 'INVALID_REQUEST');
select t.err('L-2: under 5.5 is INVALID_REQUEST, not a 1.01 price', $$select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'total_goals', 'under', 5.5)), null)$$, 'INVALID_REQUEST');
select t.err('L-2: line 0 is refused', $$select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'total_goals', 'over', 0)), null)$$, 'INVALID_REQUEST');
select t.is('M-1: line 0.5 and 4.5 are accepted', $$select count(*) from (select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'total_goals', 'over', 0.5)), null) union all select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'total_goals', 'over', 4.5)), null)) x$$, '2');
select t.is('M-1: over 2.5 is placed at the model price 9.5 (1/0.1 x 0.95)', $$select (public.place_bet(gen_random_uuid(), null, jsonb_build_array(t.leg(t.f(1), 'total_goals', 'over', 2.5)), null, 9.5)->>'odds')$$, '9.5000');
select t.is('M-1: ...stored as line 2.5, probability 0.1, odds 9.5', $$select line || ':' || probability_at_placement || ':' || odds_at_placement from public.bet_legs$$, '2.5:0.1:9.5000');
select t.err('M-1: placing over 1.96 is refused and stores nothing', $$select public.place_bet(gen_random_uuid(), null, jsonb_build_array(t.leg(t.f(1), 'total_goals', 'over', 1.96)), null, 2.375)$$, 'INVALID_REQUEST');
select t.is('...still one bet', $$select count(*) from public.bets$$, '1');
select t.err('M-1: over 2.5 twice written as 2.5 and 2.50 is one leg (DUPLICATE_LEG)', $$select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'total_goals', 'over', 2.5), t.leg(t.f(1), 'total_goals', 'over', 2.50)), null)$$, 'DUPLICATE_LEG');
select t.err('M-1: a line on a market that has none is refused', $$select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'btts', 'yes', 2.5)), null)$$, 'INVALID_REQUEST');

-- L-1: five legs at 300 with cap 500
select t.is('L-1: five legs at 300 each place at the cap (500), no overflow error', $$select (r->>'odds') || ':' || (r->>'odds_capped') from (select public.place_bet(gen_random_uuid(), t.tn(1), (select jsonb_agg(t.leg(t.f(n), 'match_result', '1')) from generate_series(1, 5) n), 10, 500) r offset 0) x$$, '500.0000:true');
select t.is('L-1: ...the stored uncapped odds are limited to what the column holds', $$select uncapped_odds || ':' || odds_at_placement from public.bets where tournament_id = t.tn(1)$$, '9999999999.0000:500.0000');
select t.is('...the ledger shows the stake', $$select sum(amount) from public.ledger_entries$$, '990.00');
select t.is('L-1: 20 legs at 300 (product 3.5e49) also place at the cap', $$select (public.price_builder((select jsonb_agg(t.leg(t.f(1 + (n % 6)), 'match_result', '1')) from generate_series(1, 6) n), null)->'price'->>'odds')$$, '500.0000');

-- L-3: ledger columns
select t.refused('L-3: idempotency_key is not readable', $$select idempotency_key from public.ledger_entries$$);
select t.refused('L-3: settlement_id is not readable', $$select settlement_id from public.ledger_entries$$);
select t.refused('L-3: correction_id is not readable', $$select correction_id from public.ledger_entries$$);
select t.is('L-3: the useful ledger columns still are', $$select count(*) from (select tournament_id, user_id, entry_type, amount, bet_id, created_at from public.ledger_entries) x$$, '2');
reset role;

select 'FAILED: ' || label || ' (' || note || ')' from t.results where not ok order by id;
select 'RESULT: passed ' || count(*) filter (where ok) || ', failed ' || count(*) filter (where not ok) from t.results;
do $$ begin if exists (select 1 from t.results where not ok) then raise exception 'some checks failed'; end if; end $$;
rollback;
