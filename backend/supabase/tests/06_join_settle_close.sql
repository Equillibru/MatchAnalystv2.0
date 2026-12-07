-- LOCAL TESTING ONLY. join_tournament, settle_fixture, settle_bets and close_tournament (round 3, tasks 2 to 4).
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
create function t.b(n int) returns uuid language sql immutable as $$ select ('20000000-0000-0000-0000-00000000000' || n)::uuid $$;
create function t.refused2(label text, stmt text) returns void language plpgsql as $$
begin
  begin execute stmt;
  exception when unique_violation or restrict_violation or check_violation then
    insert into t.results (label, ok, note) values (label, true, 'refused: ' || sqlerrm); return;
  end;
  insert into t.results (label, ok, note) values (label, false, 'statement ran');
end $$;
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

insert into auth.users (id) values (t.u('a')), (t.u('b')), (t.u('c')), (t.u('d')), (t.u('e'));
insert into public.competitions (name) values ('Test League');
insert into public.teams (name) values ('Home FC'), ('Away FC');
insert into public.fixtures (competition_id, home_team_id, away_team_id, kickoff_at)
  select (select min(id) from public.competitions), (select min(id) from public.teams), (select max(id) from public.teams), now() + k.d
  from (values (1, interval '1 day'), (2, interval '2 days'), (3, interval '3 days'), (4, interval '4 days'), (5, interval '5 days')) k(n, d) order by k.n;
create table t.fx as select array_agg(id order by kickoff_at) f from public.fixtures;
grant select on t.fx to authenticated, service_role;
create function t.f(n int) returns bigint language sql stable as $$ select f[n] from t.fx $$;
grant execute on function t.f(int) to authenticated, service_role;
insert into public.model_params (version, params) values ('p1', '{"blend_weight":0.7,"rho":-0.05,"max_goals":10,"freshness_hours":36}');
insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities, basis, blend_weight, params_version)
  select t.f(n), 'blend', 'm1', t.grid('[[1,0,400000000],[1,1,300000000],[0,0,200000000],[2,3,100000000]]'),
         private.grid_markets(t.grid('[[1,0,400000000],[1,1,300000000],[0,0,200000000],[2,3,100000000]]')), 'blend', 0.7, 'p1'
  from generate_series(1, 5) n;
insert into public.odds_snapshots (fixture_id, source, bookmaker, prices, prices_hash, basis)
  select t.f(n), 'derived', 'market', '{"match_result":{"1":2.5,"X":3.0,"2":8.0},"total_goals":{"2.5":{"over":6.0,"under":1.2}}}', 'h' || n, 'pinnacle'
  from generate_series(1, 5) n;
insert into public.tournaments (id, creator_id, name, starts_at, ends_at, starting_balance, allowed_markets) values
  (t.tn(1), t.u('a'), 'Main', now() - interval '1 day', now() + interval '30 days', 1000, '{match_result,double_chance,btts,total_goals}');
insert into public.tournament_competitions (tournament_id, competition_id) values (t.tn(1), (select min(id) from public.competitions));
insert into public.tournament_members (tournament_id, user_id, role) values (t.tn(1), t.u('a'), 'creator'), (t.tn(1), t.u('b'), 'member');
insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, idempotency_key) values
  (t.tn(1), t.u('a'), 'starting_balance', 1000, 'start:a'), (t.tn(1), t.u('b'), 'starting_balance', 1000, 'start:b');
insert into public.invites (tournament_id, code, created_by) values (t.tn(1), 'ABCDEFGH', t.u('a'));

-- ==== JOIN (task 2) ================================================================================
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000c';
select t.is('join with a valid code: member, balance 1000', $$select (r->>'already_member') || ':' || (r->>'balance') from (select public.join_tournament('ABCDEFGH') r) x$$, 'false:1000.00');
select t.is('...one membership as member, one starting_balance ledger row', $$select (select count(*) from public.tournament_members where user_id = t.u('c') and role = 'member') || ':' || (select count(*) from public.ledger_entries where user_id = t.u('c') and entry_type = 'starting_balance')$$, '1:1');
select t.is('joining again returns the membership and credits nothing', $$select (r->>'already_member') || ':' || (select count(*) from public.ledger_entries where user_id = t.u('c')) from (select public.join_tournament('ABCDEFGH') r) x$$, 'true:1');
reset role;
select t.is('use_count counts the first join only', $$select use_count from public.invites where code = 'ABCDEFGH'$$, '1');
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000d';
select t.is('the code is case-insensitive and trimmed', $$select (public.join_tournament('  abcdefgh ')->>'already_member')$$, 'false');
select t.err('a wrong code', $$select public.join_tournament('ZZZZZZZZ')$$, 'INVITE_NOT_FOUND');
select t.err('a null code', $$select public.join_tournament(null)$$, 'INVITE_NOT_FOUND');
reset role;
insert into public.invites (tournament_id, code, created_by, max_uses) values (t.tn(1), 'JKLMNPQR', t.u('a'), 1);
insert into public.invites (tournament_id, code, created_by, revoked_at) values (t.tn(1), 'STUVWXYZ', t.u('a'), now());
insert into public.invites (tournament_id, code, created_by, expires_at) values (t.tn(1), 'ABCDEFG2', t.u('a'), now() - interval '1 minute');
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000e';
select t.err('a revoked code looks like a wrong one', $$select public.join_tournament('STUVWXYZ')$$, 'INVITE_NOT_FOUND');
select t.err('an expired code looks like a wrong one', $$select public.join_tournament('ABCDEFG2')$$, 'INVITE_NOT_FOUND');
reset role;
-- a single-use code: d joined with ABCDEFGH above; use JKLMNPQR for e, then nobody else
set local role authenticated;
select t.is('a single-use code works once', $$select (public.join_tournament('JKLMNPQR')->>'already_member')$$, 'false');
reset role;
insert into auth.users (id) values (t.u('f'));
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000f';
select t.err('...and then it is used up', $$select public.join_tournament('JKLMNPQR')$$, 'INVITE_USED_UP');
reset role;
-- ended, closed, full
insert into public.tournaments (id, creator_id, name, starts_at, ends_at, starting_balance, allowed_markets, status) values
  (t.tn(2), t.u('a'), 'Over', now() - interval '10 days', now() - interval '1 day', 1000, '{match_result}', 'open'),
  (t.tn(3), t.u('a'), 'Closed', now() - interval '10 days', now() + interval '1 day', 1000, '{match_result}', 'closed'),
  (t.tn(4), t.u('a'), 'Full', now() - interval '1 day', now() + interval '10 days', 1000, '{match_result}', 'open');
insert into public.invites (tournament_id, code, created_by) values (t.tn(2), 'AAAAAAA2', t.u('a')), (t.tn(3), 'AAAAAAA3', t.u('a')), (t.tn(4), 'AAAAAAA4', t.u('a'));
insert into auth.users (id) select ('90000000-0000-0000-0000-' || lpad(i::text, 12, '0'))::uuid from generate_series(1, 100) i;
insert into public.tournament_members (tournament_id, user_id) select t.tn(4), ('90000000-0000-0000-0000-' || lpad(i::text, 12, '0'))::uuid from generate_series(1, 100) i;
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000f';
select t.err('TOURNAMENT_ENDED', $$select public.join_tournament('AAAAAAA2')$$, 'TOURNAMENT_ENDED');
select t.err('TOURNAMENT_CLOSED', $$select public.join_tournament('AAAAAAA3')$$, 'TOURNAMENT_CLOSED');
select t.err('TOURNAMENT_FULL at 100 members', $$select public.join_tournament('AAAAAAA4')$$, 'TOURNAMENT_FULL');
reset role;
set local role anon;
select t.refused('anon cannot join', $$select public.join_tournament('ABCDEFGH')$$);
reset role;
-- F-4: the creator deletes the account; old codes stop working, even one not revoked by hand
insert into auth.users (id) values (t.u('9'));
insert into public.tournaments (id, creator_id, name, starts_at, ends_at, starting_balance, allowed_markets) values
  (t.tn(5), t.u('9'), 'Orphan', now() - interval '1 day', now() + interval '10 days', 1000, '{match_result}');
insert into public.tournament_members (tournament_id, user_id, role) values (t.tn(5), t.u('9'), 'creator');
insert into public.invites (tournament_id, code, created_by) values (t.tn(5), 'AAAAAAA5', t.u('9'));
select public.erase_user(t.u('9')) \g /dev/null
update public.invites set revoked_at = null where code = 'AAAAAAA5';       -- as if the revoke had been missed
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000f';
select t.err('F-4: a code of a tournament whose creator deleted their account is refused', $$select public.join_tournament('AAAAAAA5')$$, 'INVITE_NOT_FOUND');
reset role;

-- ==== SETTLEMENT (task 3) ==========================================================================
-- bets are placed through place_bet while the fixtures are still in the future
\o /dev/null
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select public.place_bet('30000000-0000-0000-0000-00000000000a', t.tn(1), jsonb_build_array(t.leg(t.f(1), 'match_result', 'X')), 100, 3.0);      -- A1: will win
select public.place_bet('30000000-0000-0000-0000-00000000000b', t.tn(1), jsonb_build_array(t.leg(t.f(1), 'match_result', 'X'), t.leg(t.f(1), 'btts', 'yes'), t.leg(t.f(2), 'match_result', '1')), 40, 7.9168);   -- A2: reprice
select public.place_bet('30000000-0000-0000-0000-00000000000c', t.tn(1), jsonb_build_array(t.leg(t.f(3), 'match_result', '1')), 20, 2.5);       -- A3: cancelled fixture
select public.place_bet('30000000-0000-0000-0000-00000000000d', t.tn(1), jsonb_build_array(t.leg(t.f(4), 'match_result', '1')), 30, 2.5);       -- A4: postponed
select public.place_bet('30000000-0000-0000-0000-00000000000e', null, jsonb_build_array(t.leg(t.f(1), 'match_result', 'X')), null, 3.0);        -- A5: practice
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select public.place_bet('30000000-0000-0000-0000-0000000000b1', t.tn(1), jsonb_build_array(t.leg(t.f(1), 'match_result', '1')), 50, 2.5);       -- B1: will lose
select public.place_bet('30000000-0000-0000-0000-0000000000b2', t.tn(1), jsonb_build_array(t.leg(t.f(1), 'match_result', '1'), t.leg(t.f(2), 'match_result', '2')), 10, 20.0);   -- B2: early loss
select public.place_bet('30000000-0000-0000-0000-0000000000b3', t.tn(1), jsonb_build_array(t.leg(t.f(5), 'match_result', '1')), 5, 2.5);       -- B3: stays pending
\o
reset role;
create function t.bid(c text) returns uuid language sql stable as $$ select id from public.bets where client_request_id::text = '30000000-0000-0000-0000-' || c $$;
-- a leg voided by hand (as a count-market leg would be) to test re-pricing inside a group
update public.bet_legs set result = 'void', void_reason = 'test' where bet_id = t.bid('00000000000b') and market = 'btts';

select t.is('before results nothing is settled', $$select public.settle_bets()->>'bets_settled'$$, '0');
update public.fixtures set kickoff_at = now() - interval '2 hours', status = 'finished', home_goals = 1, away_goals = 1 where id = t.f(1);
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.refused('a client cannot settle', $$select public.settle_fixture(1)$$);
select t.refused('a client cannot close', $$select public.close_tournament(t.tn(1))$$);
reset role;
select t.is('settle_fixture(f1) settles legs and the bets decided by it (A1 won, B1 lost, B2 lost early)', $$select (r->>'legs_settled') || ':' || (r->>'bets_settled') from (select public.settle_fixture(t.f(1)) r) x$$, '5:4');
select t.is('A1 won at 3.0 with payout 300', $$select status || ':' || settled_odds || ':' || payout from public.bets where id = t.bid('00000000000a')$$, 'won:3.0000:300.00');
select t.is('A1 has one settlement (version 1, auto) and one payout ledger row', $$select (select count(*) from public.settlements where bet_id = t.bid('00000000000a') and version = 1 and trigger = 'auto') || ':' || (select string_agg(amount::text, ',') from public.ledger_entries where bet_id = t.bid('00000000000a') and entry_type = 'payout')$$, '1:300.00');
select t.is('B1 lost, payout 0, no payout ledger row', $$select status || ':' || payout || ':' || (select count(*) from public.ledger_entries where bet_id = t.bid('0000000000b1') and entry_type = 'payout') from public.bets where id = t.bid('0000000000b1')$$, 'lost:0.00:0');
select t.is('B2 lost at once although its second match has no result', $$select status from public.bets where id = t.bid('0000000000b2')$$, 'lost');
select t.is('...its settlement lists the pending leg too', $$select jsonb_array_length(leg_results) || ':' || (leg_results->1->>'result') from public.settlements where bet_id = t.bid('0000000000b2')$$, '2:pending');
select t.is('A2 waits for fixture 2', $$select status from public.bets where id = t.bid('00000000000b')$$, 'pending');
select t.is('the practice bet settled as won, payout 0 (no stake), no ledger row', $$select status || ':' || payout || ':' || (select count(*) from public.ledger_entries where bet_id = t.bid('00000000000e')) from public.bets where id = t.bid('00000000000e')$$, 'won:0.00:0');
select t.is('settling the same fixture again changes nothing', $$select (r->>'legs_settled') || ':' || (r->>'bets_settled') from (select public.settle_fixture(t.f(1)) r) x$$, '0:0');
update public.fixtures set kickoff_at = now() - interval '2 hours', status = 'finished', home_goals = 1, away_goals = 0 where id = t.f(2);
select t.is('settle_fixture(f2) settles one bet (A2)', $$select public.settle_fixture(t.f(2))->>'bets_settled'$$, '1');
select t.is('A2: re-priced without the void btts leg, X alone p 0.5 -> 1.9, times 2.5 = 4.75, payout 190', $$select status || ':' || settled_odds || ':' || payout from public.bets where id = t.bid('00000000000b')$$, 'won:4.7500:190.00');
select t.is('...the settlement records the re-pricing', $$select reprice_detail->0->>'reason' || ',' || (reprice_detail->1->>'reason') from public.settlements where bet_id = t.bid('00000000000b')$$, 'repriced,unchanged');
update public.fixtures set status = 'cancelled' where id = t.f(3);
select t.is('a cancelled fixture voids the bet', $$select public.settle_fixture(t.f(3))->>'bets_settled'$$, '1');
select t.is('...stake back as a payout row', $$select (select status || ':' || payout from public.bets where id = t.bid('00000000000c')) || ':' || (select string_agg(amount::text, ',') from public.ledger_entries where bet_id = t.bid('00000000000c') and entry_type = 'payout')$$, 'void:20.00:20.00');
select t.is('...void_reason fixture_cancelled', $$select void_reason from public.bet_legs where bet_id = t.bid('00000000000c')$$, 'fixture_cancelled');
-- postponed rule: no result 48 h after the kickoff recorded at placement -> void
update public.fixtures set status = 'postponed' where id = t.f(4);
select t.is('postponed and still inside 48 h: nothing happens', $$select public.settle_bets()->>'bets_settled'$$, '0');
update public.bet_legs set kickoff_at_placement = now() - interval '49 hours' where bet_id = t.bid('00000000000d');
select t.is('postponed and 49 h past the recorded kickoff: one bet settled', $$select public.settle_bets()->>'bets_settled'$$, '1');
select t.is('...voided, stake back, trigger auto_void_48h', $$select (select status || ':' || payout from public.bets where id = t.bid('00000000000d')) || ':' || (select trigger::text from public.settlements where bet_id = t.bid('00000000000d'))$$, 'void:30.00:auto_void_48h');
select t.is('a bet on a match still to come stays pending', $$select status from public.bets where id = t.bid('0000000000b3')$$, 'pending');
select t.is('a full run again settles nothing', $$select public.settle_bets()->>'bets_settled'$$, '0');
select t.is('settlements: one per settled bet, none duplicated', $$select count(*) || ':' || count(distinct bet_id) from public.settlements$$, '7:7');
select t.is('A''s balance: 1000 - 100 - 40 - 20 - 30 + 300 + 190 + 20 + 30 = 1350', $$select sum(amount) from public.ledger_entries where tournament_id = t.tn(1) and user_id = t.u('a')$$, '1350.00');
select t.is('B''s balance: 1000 - 50 - 10 - 5 = 935', $$select sum(amount) from public.ledger_entries where tournament_id = t.tn(1) and user_id = t.u('b')$$, '935.00');
select t.refused2('a payout cannot be written twice for one settlement', $$insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, bet_id, settlement_id, idempotency_key) select tournament_id, user_id, 'payout', 300, bet_id, settlement_id, idempotency_key from public.ledger_entries where entry_type = 'payout' limit 1$$);

-- ==== CLOSE (task 4) ===============================================================================
select t.is('an open tournament that has not ended is not closed', $$select public.close_tournament(t.tn(1))$$, 'not_ended');
select t.is('an unknown tournament', $$select public.close_tournament(gen_random_uuid())$$, 'not_found');
insert into public.tournaments (id, creator_id, name, starts_at, ends_at, starting_balance, allowed_markets) values
  (t.tn(9), t.u('a'), 'Finished', now() - interval '10 days', now() - interval '1 hour', 1000, '{match_result}');
insert into public.tournament_prizes (tournament_id, final_rank, title) values (t.tn(9), 1, 'Gold'), (t.tn(9), 2, 'Silver'), (t.tn(9), 3, 'Wood');
insert into public.tournament_members (tournament_id, user_id, role) values (t.tn(9), t.u('a'), 'creator'), (t.tn(9), t.u('b'), 'member'), (t.tn(9), t.u('c'), 'member'), (t.tn(9), t.u('d'), 'member');
insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, idempotency_key) values
  (t.tn(9), t.u('a'), 'starting_balance', 1200, 'c:a'), (t.tn(9), t.u('b'), 'starting_balance', 1200, 'c:b'),
  (t.tn(9), t.u('c'), 'starting_balance', 800, 'c:c'), (t.tn(9), t.u('d'), 'starting_balance', 500, 'c:d');
insert into public.bets (id, user_id, tournament_id, client_request_id, stake, odds_at_placement) values (t.b(7), t.u('a'), t.tn(9), gen_random_uuid(), 10, 2.0);
insert into public.bet_legs (bet_id, leg_no, fixture_id, fixture_label, kickoff_at_placement, market, selection, price_group, pricing_source, odds_at_placement)
  values (t.b(7), 1, t.f(5), 'x', now() - interval '1 day', 'match_result', '1', 1, 'bookmaker', 2.0);
select t.is('a pending bet keeps the tournament open', $$select public.close_tournament(t.tn(9))$$, 'pending_bets');
update public.bets set status = 'void' where id = t.b(7);
select public.erase_user(t.u('d')) \g /dev/null
select public.erase_user(t.u('c')) \g /dev/null
select count(*) as ledger_before from public.ledger_entries \gset
select t.is('closing: status closed', $$select public.close_tournament(t.tn(9))$$, 'closed');
select t.is('equal balances share a rank (A and B rank 1, C rank 3, D rank 4)', $$select string_agg(final_rank || ':' || final_balance, ' ' order by final_rank, user_id) from public.tournament_members where tournament_id = t.tn(9)$$, '1:1200.00 1:1200.00 3:800.00 4:500.00');
select t.is('Gold for both rank-1 members; nothing for the deleted member at rank 3 (Wood)', $$select string_agg(title || ':' || user_id, ' ' order by user_id) from public.trophies where tournament_id = t.tn(9)$$, 'Gold:00000000-0000-0000-0000-00000000000a Gold:00000000-0000-0000-0000-00000000000b');
select t.is('no balance was credited', $$select (count(*) = $$ || :ledger_before || $$)::text from public.ledger_entries$$, 'true');
select t.is('status and closed_at set', $$select status || ':' || (closed_at is not null) from public.tournaments where id = t.tn(9)$$, 'closed:true');
select t.is('closing again is harmless', $$select public.close_tournament(t.tn(9))$$, 'already_closed');
select t.is('the trophy count did not change', $$select count(*) from public.trophies$$, '2');
insert into public.tournaments (id, creator_id, name, starts_at, ends_at, starting_balance, allowed_markets) values
  (t.tn(8), t.u('a'), 'Finished too', now() - interval '10 days', now() - interval '1 hour', 1000, '{match_result}'),
  (t.tn(7), t.u('a'), 'Not yet', now() - interval '10 days', now() + interval '1 hour', 1000, '{match_result}');
select t.is('close_due_tournaments closes the two ended ones not yet closed (Finished too, and Over from the join tests)', $$select public.close_due_tournaments()$$, '2');
select t.is('...and does it once', $$select public.close_due_tournaments()$$, '0');
select t.is('...the tournament that has not ended is still open', $$select status::text from public.tournaments where id = t.tn(7)$$, 'open');
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.is('a member reads the final rank of the closed tournament', $$select final_rank from public.tournament_members where tournament_id = t.tn(9) and user_id = t.u('b')$$, '1');
reset role;

select 'FAILED: ' || label || ' (' || note || ')' from t.results where not ok order by id;
select 'RESULT: passed ' || count(*) filter (where ok) || ', failed ' || count(*) filter (where not ok) from t.results;
do $$ begin if exists (select 1 from t.results where not ok) then raise exception 'some checks failed'; end if; end $$;
rollback;
