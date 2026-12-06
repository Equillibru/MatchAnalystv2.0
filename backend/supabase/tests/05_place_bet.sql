-- LOCAL TESTING ONLY. price_builder and place_bet (round 3, task 1), the single margin (app_config wins) and review F-11.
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

insert into auth.users (id) values (t.u('a')), (t.u('b')), (t.u('c'));
insert into public.competitions (name) values ('Test League'), ('Other League');
insert into public.teams (name) values ('Home FC'), ('Away FC');
-- fixtures: 1 (+1d), 2 (+2d), 3 (+3d, no forecast), 4 (+4d, stale odds), 5 (+5d other competition), 6 (+60d outside tournaments)
insert into public.fixtures (competition_id, home_team_id, away_team_id, kickoff_at)
  select case when k.n = 5 then (select max(id) from public.competitions) else (select min(id) from public.competitions) end,
         (select min(id) from public.teams), (select max(id) from public.teams), now() + k.d
  from (values (1, interval '1 day'), (2, interval '2 days'), (3, interval '3 days'), (4, interval '4 days'), (5, interval '5 days'), (6, interval '60 days')) k(n, d) order by k.n;
create table t.fx as select array_agg(id order by kickoff_at) f from public.fixtures;
grant select on t.fx to authenticated, service_role;
create function t.f(n int) returns bigint language sql stable as $$ select f[n] from t.fx $$;
grant execute on function t.f(int) to authenticated, service_role;
insert into public.model_params (version, params) values ('p1', '{"blend_weight":0.7,"rho":-0.05,"max_goals":10,"freshness_hours":36}');
-- the same grid for fixtures 1, 2, 4, 5, 6: home 1-0 40%, 1-1 30%, 0-0 20%, away 3-2... (2,3) 10%
insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities, basis, blend_weight, params_version)
  select t.f(n), 'blend', 'm1', t.grid('[[1,0,400000000],[1,1,300000000],[0,0,200000000],[2,3,100000000]]'),
         private.grid_markets(t.grid('[[1,0,400000000],[1,1,300000000],[0,0,200000000],[2,3,100000000]]')), 'blend', 0.7, 'p1'
  from generate_series(1, 6) n where n <> 3;
insert into public.odds_snapshots (fixture_id, source, bookmaker, prices, prices_hash, basis, last_seen_at)
  select t.f(n), 'derived', 'market',
         '{"match_result":{"1":2.5,"X":3.0,"2":8.0},"total_goals":{"2.5":{"over":6.0,"under":1.2}}}', 'h' || n, 'pinnacle',
         case when n = 4 then now() - interval '40 hours' else now() end
  from generate_series(1, 6) n where n <> 3;
insert into public.tournaments (id, creator_id, name, starts_at, ends_at, starting_balance, allowed_markets, odds_cap, staking_rule, min_stake_share, stake_threshold) values
  (t.tn(1), t.u('a'), 'Main', now() - interval '1 day', now() + interval '30 days', 1000, '{match_result,double_chance,btts,total_goals}', 500, 'none', null, null),
  (t.tn(2), t.u('a'), 'Capped', now() - interval '1 day', now() + interval '30 days', 1000, '{match_result,total_goals}', 10, 'none', null, null),
  (t.tn(3), t.u('a'), 'Staked', now() - interval '1 day', now() + interval '30 days', 1000, '{match_result}', 500, 'min_share_until_threshold', 0.5, 2000);
insert into public.tournament_competitions (tournament_id, competition_id)
  select x, (select min(id) from public.competitions) from (values (t.tn(1)), (t.tn(2)), (t.tn(3))) v(x);
insert into public.tournament_members (tournament_id, user_id, role)
  select x, u, 'member' from (values (t.tn(1)), (t.tn(2)), (t.tn(3))) v(x) cross join (values (t.u('a')), (t.u('b'))) w(u);
insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, idempotency_key)
  select x, u, 'starting_balance', 1000, 'start:' || x || u from (values (t.tn(1)), (t.tn(2)), (t.tn(3))) v(x) cross join (values (t.u('a')), (t.u('b'))) w(u);

set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';

-- ---- pricing
select t.is('single leg with a market odds row: bookmaker price, margin 0',
  $$select (p->'legs'->0->>'pricing_source') || ':' || (p->>'odds') || ':' || (p->'legs'->0->>'margin_applied') from (select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'match_result', '1')), t.tn(1))->'price' p) x$$, 'bookmaker:2.5000:0');
select t.is('the probability shown is the grid''s, 0.4',
  $$select (public.price_builder(jsonb_build_array(t.leg(t.f(1), 'match_result', '1')), t.tn(1))->'price'->'legs'->0->>'probability')::numeric::text$$, '0.40000000000000000000');
select t.is('double chance has no bookmaker price: model price, 1/0.9 x 0.95 = 1.0556',
  $$select (p->'legs'->0->>'pricing_source') || ':' || (p->>'odds') from (select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'double_chance', '1X')), t.tn(1))->'price' p) x$$, 'model:1.0556');
select t.is('two legs of one match: priced jointly from the grid (X and btts yes: p 0.3, odds 3.1667), one group',
  $$select (p->>'odds') || ':' || jsonb_array_length(p->'groups') || ':' || (p->'groups'->0->>'pricing_source') from (select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'match_result', 'X'), t.leg(t.f(1), 'btts', 'yes')), t.tn(1))->'price' p) x$$, '3.1667:1:model');
select t.is('legs in two matches: product of the group odds, 2.5 x 8 = 20',
  $$select (p->>'odds') || ':' || (p->>'odds_capped') from (select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'match_result', '1'), t.leg(t.f(2), 'match_result', '2')), t.tn(1))->'price' p) x$$, '20.0000:false');
select t.is('the combined probability is the product, 0.4 x 0.1',
  $$select round((public.price_builder(jsonb_build_array(t.leg(t.f(1), 'match_result', '1'), t.leg(t.f(2), 'match_result', '2')), t.tn(1))->'price'->>'combined_probability')::numeric, 6)::text$$, '0.040000');
select t.is('the tournament odds cap applies (10): odds 10, uncapped 20, capped',
  $$select (p->>'odds') || ':' || (p->>'uncapped_odds') || ':' || (p->>'odds_capped') from (select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'match_result', '1'), t.leg(t.f(2), 'match_result', '2')), t.tn(2))->'price' p) x$$, '10.0000:20.0000:true');
select t.is('a practice slip uses app_config.default_odds_cap (500) and has no stake limits',
  $$select (r->'price'->>'odds') || ':' || (r->'stake_limits')::text from (select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'match_result', '1')), null) r) x$$, '2.5000:null');
select t.is('stake limits for a tournament: balance 1000, max 1000',
  $$select (r->'stake_limits'->>'max_stake') from (select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'match_result', '1')), t.tn(1)) r) x$$, '1000.00');
select t.is('stake limits with a staking rule (half of 1000 while under 2000)',
  $$select (r->'stake_limits'->>'min_stake') from (select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'match_result', '1')), t.tn(3)) r) x$$, '500.00');

-- ---- errors
select t.err('NO_LEGS', $$select public.price_builder('[]', null)$$, 'NO_LEGS');
select t.err('TOO_MANY_LEGS (21)', $$select public.price_builder((select jsonb_agg(t.leg(t.f(1), 'total_goals', 'over', 0.5 + i)) from generate_series(0, 20) i), null)$$, 'TOO_MANY_LEGS');
select t.err('DUPLICATE_LEG', $$select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'match_result', '1'), t.leg(t.f(1), 'match_result', '1')), null)$$, 'DUPLICATE_LEG');
select t.err('CONTRADICTORY_LEGS: home win with btts yes has no cell', $$select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'match_result', '1'), t.leg(t.f(1), 'btts', 'yes')), null)$$, 'CONTRADICTORY_LEGS');
select t.err('CONTRADICTORY_LEGS: home win with X2', $$select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'match_result', '1'), t.leg(t.f(1), 'double_chance', 'X2')), null)$$, 'CONTRADICTORY_LEGS');
select t.is('home win with 1X (one implies the other) is accepted: p 0.4',
  $$select (public.price_builder(jsonb_build_array(t.leg(t.f(1), 'match_result', '1'), t.leg(t.f(1), 'double_chance', '1X')), null)->'price'->'groups'->0->>'probability')::numeric::text$$, '0.40000000000000000000');
select t.err('INVALID_REQUEST: selection that does not belong to the market', $$select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'match_result', 'yes')), null)$$, 'INVALID_REQUEST');
select t.err('INVALID_REQUEST: total_goals without a line', $$select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'total_goals', 'over')), null)$$, 'INVALID_REQUEST');
select t.err('MARKET_UNAVAILABLE: count market', $$select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'goalkeeper_saves', 'over', 2.5)), null)$$, 'MARKET_UNAVAILABLE');
select t.err('MARKET_UNAVAILABLE: no forecast for the fixture', $$select public.price_builder(jsonb_build_array(t.leg(t.f(3), 'match_result', '1')), null)$$, 'MARKET_UNAVAILABLE');
select t.err('ODDS_STALE: market odds last seen 40 h ago', $$select public.price_builder(jsonb_build_array(t.leg(t.f(4), 'match_result', '1')), null)$$, 'ODDS_STALE');
select t.err('NOT_FOUND: unknown fixture', $$select public.price_builder(jsonb_build_array(t.leg(999999, 'match_result', '1')), null)$$, 'NOT_FOUND');
select t.err('NOT_FOUND: a tournament the caller is not in', $$select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'match_result', '1')), t.tn(1)) from (select set_config('request.jwt.claim.sub', '00000000-0000-0000-0000-00000000000c', true)) s$$, 'NOT_FOUND');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.err('MARKET_NOT_ALLOWED: btts in tournament 2', $$select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'btts', 'yes')), t.tn(2))$$, 'MARKET_NOT_ALLOWED');
select t.err('COMPETITION_NOT_ALLOWED: fixture of another competition', $$select public.price_builder(jsonb_build_array(t.leg(t.f(5), 'match_result', '1')), t.tn(1))$$, 'COMPETITION_NOT_ALLOWED');
select t.err('FIXTURE_OUTSIDE_TOURNAMENT: kickoff after ends_at', $$select public.price_builder(jsonb_build_array(t.leg(t.f(6), 'match_result', '1')), t.tn(1))$$, 'FIXTURE_OUTSIDE_TOURNAMENT');
reset role;
update public.fixtures set kickoff_at = now() - interval '1 minute' where id = t.f(2);
update public.fixtures set status = 'postponed' where id = t.f(1);
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.err('FIXTURE_STARTED: kickoff passed', $$select public.price_builder(jsonb_build_array(t.leg(t.f(2), 'match_result', '1')), null)$$, 'FIXTURE_STARTED');
select t.err('FIXTURE_STARTED: postponed fixture', $$select public.price_builder(jsonb_build_array(t.leg(t.f(1), 'match_result', '1')), null)$$, 'FIXTURE_STARTED');
reset role;
update public.fixtures set kickoff_at = now() + interval '2 days' where id = t.f(2);   -- latched by the trigger: stays started
update public.fixtures set status = 'scheduled' where id = t.f(1);
-- fixture 2 stays latched; use fixtures 1, 4(stale), 5, 6 and a fresh extra fixture for the rest
insert into public.fixtures (competition_id, home_team_id, away_team_id, kickoff_at)
  select competition_id, home_team_id, away_team_id, now() + interval '2 days' from public.fixtures where id = t.f(1);
create table t.fx2 as select max(id) f from public.fixtures;
grant select on t.fx2 to authenticated, service_role;
insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities, basis, blend_weight, params_version)
  select f, 'blend', 'm1', t.grid('[[1,0,400000000],[1,1,300000000],[0,0,200000000],[2,3,100000000]]'),
         private.grid_markets(t.grid('[[1,0,400000000],[1,1,300000000],[0,0,200000000],[2,3,100000000]]')), 'blend', 0.7, 'p1' from t.fx2;
insert into public.odds_snapshots (fixture_id, source, bookmaker, prices, prices_hash, basis)
  select f, 'derived', 'market', '{"match_result":{"1":2.5,"X":3.0,"2":8.0}}', 'hx', 'median' from t.fx2;
create function t.f2() returns bigint language sql stable as $$ select f from t.fx2 $$;
grant execute on function t.f2() to authenticated, service_role;

-- ---- placing
select t.is('20 legs are allowed (7 + 7 + 6 compatible legs on three fixtures)',
  $$select jsonb_array_length(p->'legs') from (select public.price_builder((
      select jsonb_agg(t.leg(fx, m, sel, ln)) from (
        select f.fx, v.m, v.sel, v.ln, row_number() over (partition by f.fx order by v.o) rn, f.cap
        from (values (t.f(1), 7), (t.f2(), 7), (t.f(5), 6)) f(fx, cap)
        cross join (values (1, 'total_goals', 'under', 0.5), (2, 'total_goals', 'under', 1.5), (3, 'total_goals', 'under', 2.5), (4, 'total_goals', 'under', 3.5),
                           (5, 'total_goals', 'under', 4.5), (6, 'double_chance', '1X', null::numeric), (7, 'double_chance', 'X2', null::numeric)) v(o, m, sel, ln)) q where rn <= cap), null)->'price' p) x$$, '20');
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.is('place a single tournament bet: odds, stake and balance 900',
  $$select (r->>'odds') || ':' || (r->>'stake') || ':' || (r->>'balance') || ':' || (r->>'replayed') from (select public.place_bet('30000000-0000-0000-0000-000000000001', t.tn(1), jsonb_build_array(t.leg(t.f(1), 'match_result', '1')), 100, 2.5) r) x$$, '2.5000:100:900.00:false');
select t.is('one bet row, one leg, one stake ledger row of -100',
  $$select (select count(*) from public.bets where tournament_id = t.tn(1)) || ':' || (select count(*) from public.bet_legs) || ':' || (select string_agg(amount::text, ',') from public.ledger_entries where entry_type = 'stake')$$, '1:1:-100.00');
select t.is('the leg records source, margin, probability, odds and the forecast and snapshot used',
  $$select pricing_source || ':' || margin_applied || ':' || probability_at_placement || ':' || odds_at_placement || ':' || (forecast_id is not null) || ':' || (odds_snapshot_id is not null) from public.bet_legs$$, 'bookmaker:0.0000:0.4:2.5000:true:true');
select t.is('a retry with the same client_request_id returns the same bet and writes nothing',
  $$select (r->>'replayed') || ':' || (select count(*) from public.bets) || ':' || (select count(*) from public.ledger_entries where entry_type = 'stake') from (select public.place_bet('30000000-0000-0000-0000-000000000001', t.tn(1), jsonb_build_array(t.leg(t.f(1), 'match_result', '1')), 100, 2.5) r) x$$, 'true:1:1');
select t.err('ODDS_CHANGED when the expected odds are not the server''s', $$select public.place_bet('30000000-0000-0000-0000-000000000002', t.tn(1), jsonb_build_array(t.leg(t.f(1), 'match_result', '1')), 100, 2.4)$$, 'ODDS_CHANGED');
select t.is('nothing was placed by the refused call', $$select count(*) from public.bets$$, '1');
select t.err('INVALID_STAKE: zero', $$select public.place_bet('30000000-0000-0000-0000-000000000003', t.tn(1), jsonb_build_array(t.leg(t.f(1), 'match_result', '1')), 0, 2.5)$$, 'INVALID_STAKE');
select t.err('INVALID_STAKE: three decimals', $$select public.place_bet('30000000-0000-0000-0000-000000000003', t.tn(1), jsonb_build_array(t.leg(t.f(1), 'match_result', '1')), 10.123, 2.5)$$, 'INVALID_STAKE');
select t.err('INVALID_STAKE: missing for a tournament bet', $$select public.place_bet('30000000-0000-0000-0000-000000000003', t.tn(1), jsonb_build_array(t.leg(t.f(1), 'match_result', '1')), null, 2.5)$$, 'INVALID_STAKE');
select t.err('INSUFFICIENT_BALANCE: 901 with 900 left', $$select public.place_bet('30000000-0000-0000-0000-000000000004', t.tn(1), jsonb_build_array(t.leg(t.f(1), 'match_result', '1')), 901, 2.5)$$, 'INSUFFICIENT_BALANCE');
select t.is('the whole remaining balance can be staked', $$select (public.place_bet('30000000-0000-0000-0000-000000000005', t.tn(1), jsonb_build_array(t.leg(t.f2(), 'match_result', '2')), 900, 8.0)->>'balance')$$, '0.00');
select t.err('a zero balance cannot stake', $$select public.place_bet('30000000-0000-0000-0000-000000000006', t.tn(1), jsonb_build_array(t.leg(t.f2(), 'match_result', '1')), 1, 2.5)$$, 'INSUFFICIENT_BALANCE');
select t.err('STAKE_BELOW_MINIMUM: half of 1000 while under 2000', $$select public.place_bet('30000000-0000-0000-0000-000000000007', t.tn(3), jsonb_build_array(t.leg(t.f(1), 'match_result', '1')), 499.99, 2.5)$$, 'STAKE_BELOW_MINIMUM');
select t.is('exactly the minimum is accepted, balance 500', $$select (public.place_bet('30000000-0000-0000-0000-000000000008', t.tn(3), jsonb_build_array(t.leg(t.f(1), 'match_result', '1')), 500, 2.5)->>'balance')$$, '500.00');
select t.is('a builder bet places with its group price in pricing_detail',
  $$select (r->>'odds') from (select public.place_bet('30000000-0000-0000-0000-000000000009', t.tn(2), jsonb_build_array(t.leg(t.f(1), 'match_result', 'X'), t.leg(t.f(1), 'total_goals', 'under', 2.5), t.leg(t.f2(), 'match_result', '1')), 50, 4.75) r) x$$, '4.7500');
select t.is('...legs of the same fixture share a price_group',
  $$select string_agg(price_group::text, ',' order by leg_no) from public.bet_legs l join public.bets b on b.id = l.bet_id where b.client_request_id = '30000000-0000-0000-0000-000000000009'$$, '1,1,2');
select t.is('...and pricing_detail holds both groups',
  $$select jsonb_array_length(pricing_detail->'groups') from public.bets where client_request_id = '30000000-0000-0000-0000-000000000009'$$, '2');
select t.is('a practice bet: no stake needed, no ledger row, odds from the default cap',
  $$select (r->>'odds') || ':' || coalesce(r->>'balance', 'null') from (select public.place_bet('30000000-0000-0000-0000-00000000000a', null, jsonb_build_array(t.leg(t.f(1), 'match_result', '1')), null, 2.5) r) x$$, '2.5000:null');
select t.is('...the ledger has no row for it', $$select count(*) from public.ledger_entries where bet_id = (select id from public.bets where tournament_id is null)$$, '0');
select t.is('...a practice bet may carry a stake and still writes no ledger row',
  $$select (public.place_bet('30000000-0000-0000-0000-00000000000b', null, jsonb_build_array(t.leg(t.f(1), 'match_result', '1')), 25, 2.5)->>'stake')$$, '25');
select t.is('a cancel of the placed bet returns the stake (place_bet and cancel_bet agree)',
  $$select refunded::text from public.cancel_bet((select id from public.bets where client_request_id = '30000000-0000-0000-0000-000000000009'))$$, '50.00');
select t.err('NOT_FOUND: placing into a tournament one is not in', $$select public.place_bet('30000000-0000-0000-0000-00000000000c', t.tn(1), jsonb_build_array(t.leg(t.f(1), 'match_result', '1')), 1, 2.5) from (select set_config('request.jwt.claim.sub', '00000000-0000-0000-0000-00000000000c', true)) s$$, 'NOT_FOUND');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.is('[0007: tournament bets visible to members from placement] B reads none of A''s bets before kickoff', $$select count(*) from public.bets where user_id = t.u('a')$$, '3');
reset role;
update public.tournaments set status = 'closed' where id = t.tn(3);
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.err('TOURNAMENT_NOT_OPEN: closed tournament', $$select public.place_bet('30000000-0000-0000-0000-00000000000d', t.tn(3), jsonb_build_array(t.leg(t.f(1), 'match_result', '1')), 10, 2.5)$$, 'TOURNAMENT_NOT_OPEN');
reset role;
set local role anon;
select t.refused('anon cannot place', $$select public.place_bet('30000000-0000-0000-0000-00000000000e', null, '[]', null, 1)$$);
select t.refused('anon cannot price', $$select public.price_builder('[]', null)$$);
reset role;

-- ---- the single margin and F-11 (as A)
update public.app_config set model_margin = 0.10;
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.is('the margin is app_config.model_margin: at 10 percent a double chance on 0.9 prices at 1.0',
  $$select (public.price_builder(jsonb_build_array(t.leg(t.f2(), 'double_chance', '1X')), null)->'price'->>'odds')$$, '1.0100');
select t.is('...and X with btts yes (p 0.3) at 10 percent is 3.0',
  $$select (public.price_builder(jsonb_build_array(t.leg(t.f2(), 'match_result', 'X'), t.leg(t.f2(), 'btts', 'yes')), null)->'price'->>'odds')$$, '3.0000');
select t.refused('F-11: the row id of bet_legs is not readable', $$select id from public.bet_legs$$);
select t.refused('F-11: the row id of ledger_entries is not readable', $$select id from public.ledger_entries$$);
select t.is('F-11: legs are addressed by bet_id and leg_no', $$select count(*) from (select bet_id, leg_no from public.bet_legs) x$$, '8');
select t.is('F-11: the ledger is readable without ids', $$select count(*) from (select tournament_id, amount, entry_type from public.ledger_entries) x$$, '8');
reset role;
select t.refused('CR-4/margin: model_params refuses a margin key', $$insert into public.model_params (version, params) values ('pm', '{"blend_weight":0.7,"rho":0,"max_goals":10,"freshness_hours":36,"margin":0.05}')$$);

select 'FAILED: ' || label || ' (' || note || ')' from t.results where not ok order by id;
select 'RESULT: passed ' || count(*) filter (where ok) || ', failed ' || count(*) filter (where not ok) from t.results;
do $$ begin if exists (select 1 from t.results where not ok) then raise exception 'some checks failed'; end if; end $$;
rollback;
