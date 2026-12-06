-- LOCAL TESTING ONLY. Checks for QA review P1 R1 findings F-1..F-14 (see docs/v2/qa/REVIEW_P1_R1.md).
-- Run after the stub and the migration. Records every check, prints "RESULT: passed N, failed M", rolls back.
begin;
-- 0010: these checks predate the access gate; turn it off for this run (13_access_gate.sql tests the gate itself).
do $g$ begin if exists (select 1 from information_schema.columns where table_schema = 'public' and table_name = 'app_config' and column_name = 'access_gate_enforced') then update public.app_config set access_gate_enforced = false; end if; end $g$;
create schema t;
grant usage on schema t to authenticated, anon;
create table t.results (id serial, label text, ok boolean, note text);
grant insert, select on t.results to authenticated, anon;
grant usage on sequence t.results_id_seq to authenticated, anon;
create function t.u(x text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-00000000000' || x)::uuid $$;
create function t.tn(n int) returns uuid language sql immutable as $$ select ('10000000-0000-0000-0000-00000000000' || n)::uuid $$;
create function t.b(n int) returns uuid language sql immutable as $$ select ('20000000-0000-0000-0000-00000000000' || n)::uuid $$;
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
    when insufficient_privilege or restrict_violation or check_violation or no_data_found then
      insert into t.results (label, ok, note) values (label, true, 'refused: ' || sqlerrm); return;
    when others then
      insert into t.results (label, ok, note) values (label, false, 'unexpected error: ' || sqlerrm); return;
  end;
  insert into t.results (label, ok, note) values (label, n = 0, 'statement ran, rows: ' || n);
end $$;
grant execute on all functions in schema t to authenticated, anon;

-- Scene. Tournament 1 (Main): A creator, B member. Tournament 2 (Other): B creator, A and X members.
-- X is not in Main. Fixtures: f1 +1h, f2 +2d, f3 +3d.
insert into auth.users (id) values (t.u('a')), (t.u('b')), (t.u('e'));
insert into public.competitions (name) values ('Test League');
insert into public.teams (name) values ('Home FC'), ('Away FC');
insert into public.fixtures (competition_id, home_team_id, away_team_id, kickoff_at)
  select c.id, min(tm.id), max(tm.id), now() + k.d
  from public.competitions c cross join public.teams tm
  cross join (values (interval '1 hour', 1), (interval '2 days', 2), (interval '3 days', 3)) k(d, o)
  group by c.id, k.d, k.o order by k.o;
create table t.fx as select
  (select id from public.fixtures order by kickoff_at offset 0 limit 1) f1,
  (select id from public.fixtures order by kickoff_at offset 1 limit 1) f2,
  (select id from public.fixtures order by kickoff_at offset 2 limit 1) f3;
grant select on t.fx to authenticated, anon;
insert into public.tournaments (id, creator_id, name, starts_at, ends_at, starting_balance, allowed_markets) values
  (t.tn(1), t.u('a'), 'Main', now() - interval '1 day', now() + interval '30 days', 1000, '{match_result}'),
  (t.tn(2), t.u('b'), 'Other', now() - interval '1 day', now() + interval '30 days', 1000, '{match_result}');
insert into public.tournament_members (tournament_id, user_id, role) values
  (t.tn(1), t.u('a'), 'creator'), (t.tn(1), t.u('b'), 'member'),
  (t.tn(2), t.u('b'), 'creator'), (t.tn(2), t.u('a'), 'member'), (t.tn(2), t.u('e'), 'member');
insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, idempotency_key)
  select tn, u, 'starting_balance', 1000, 'start:' || tn || u from (values (t.tn(1), t.u('a')), (t.tn(1), t.u('b')), (t.tn(2), t.u('a')), (t.tn(2), t.u('b')), (t.tn(2), t.u('e'))) v(tn, u);
-- bet 1: A, Main, one leg on f1; bet 2: A, Main, leg on f2; bet 3: A practice, leg on f2
insert into public.bets (id, user_id, tournament_id, client_request_id, stake, odds_at_placement) values
  (t.b(1), t.u('a'), t.tn(1), gen_random_uuid(), 100, 2.0),
  (t.b(2), t.u('a'), t.tn(1), gen_random_uuid(), 50, 2.0),
  (t.b(3), t.u('a'), null, gen_random_uuid(), null, 2.0);
insert into public.bet_legs (bet_id, leg_no, fixture_id, fixture_label, kickoff_at_placement, market, selection, price_group, pricing_source, odds_at_placement)
  select v.bet, 1, v.fx, 'Home FC v Away FC', f.kickoff_at, 'match_result', '1', 1, 'bookmaker', 2.0
  from (values (t.b(1), (select f1 from t.fx)), (t.b(2), (select f2 from t.fx)), (t.b(3), (select f2 from t.fx))) v(bet, fx)
  join public.fixtures f on f.id = v.fx;
insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, bet_id, idempotency_key) values
  (t.tn(1), t.u('a'), 'stake', -100, t.b(1), 'stake:1'), (t.tn(1), t.u('a'), 'stake', -50, t.b(2), 'stake:2');
insert into public.shares (bet_id, user_id, audience) values (t.b(1), t.u('a'), 'feed'), (t.b(2), t.u('a'), 'feed'), (t.b(3), t.u('a'), 'feed');

insert into public.bets (id, user_id, tournament_id, client_request_id, stake, odds_at_placement) values (t.b(6), t.u('a'), t.tn(1), gen_random_uuid(), 77, 2.0);
insert into public.bet_legs (bet_id, leg_no, fixture_id, fixture_label, kickoff_at_placement, market, selection, price_group, pricing_source, odds_at_placement)
  select t.b(6), 1, (select f3 from t.fx), 'x', now() + interval '3 days', 'match_result', '1', 1, 'bookmaker', 2.0;
insert into public.fixtures (competition_id, home_team_id, away_team_id, kickoff_at)
  select competition_id, home_team_id, away_team_id, now() + interval '9 days' from public.fixtures limit 1;
insert into public.bets (id, user_id, tournament_id, client_request_id, stake, odds_at_placement) values (t.b(7), t.u('a'), t.tn(1), gen_random_uuid(), 33, 2.0);
insert into public.bet_legs (bet_id, leg_no, fixture_id, fixture_label, kickoff_at_placement, market, selection, price_group, pricing_source, odds_at_placement)
  select t.b(7), 1, max(id), 'y', now() + interval '9 days', 'match_result', '1', 1, 'bookmaker', 2.0 from public.fixtures;

-- ==== F-1: a feed share does not carry a tournament bet outside its tournament ====================
update public.fixtures set kickoff_at = now() where id = (select f1 from t.fx);
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.is('F-1 control: B (member of Main) reads the started leg', $$select count(*) from public.bet_legs where bet_id = t.b(1)$$, '1');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000e';
select t.is('F-1: X (not in Main, shares Other with A) reads no leg of the started tournament bet', $$select count(*) from public.bet_legs where bet_id = t.b(1)$$, '0');
select t.is('F-1: X reads no share of it', $$select count(*) from public.shares where bet_id = t.b(1)$$, '0');
select t.is('F-1: X gets no summary of it', $$select count(*) from public.get_visible_bets(null, array[t.b(1)])$$, '0');
select t.is('F-1: X still sees the shared practice bet (feed shares work for practice bets)', $$select count(*) from public.bets where id = t.b(3)$$, '1');

-- ==== F-2: "started" is permanent ================================================================
reset role;
update public.fixtures set kickoff_at = now() + interval '30 minutes' where id = (select f1 from t.fx);
select t.is('F-2: moving a started fixture later keeps started_at', $$select (started_at is not null)::text from public.fixtures where id = (select f1 from t.fx)$$, 'true');
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.is('F-2: B still reads the leg after the kickoff was moved later', $$select count(*) from public.bet_legs where bet_id = t.b(1)$$, '1');
select t.is('F-2: stake stays off the leaderboard', $$select balance from public.get_leaderboard(t.tn(1)) where user_id = t.u('a')$$, '900.00');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.refused('F-2: A cannot cancel the bet after the kickoff was moved later', $$select * from public.cancel_bet(t.b(1))$$);
reset role;
update public.fixtures set status = 'postponed' where id = (select f1 from t.fx);
select t.is('F-2: flagging it postponed keeps the latch', $$select (started_at is not null)::text from public.fixtures where id = (select f1 from t.fx)$$, 'true');
select t.refused('F-2: started_at cannot be cleared', $$update public.fixtures set started_at = null where id = (select f1 from t.fx) and false$$);
update public.fixtures set started_at = null where id = (select f1 from t.fx);
select t.is('F-2: an UPDATE trying to clear started_at changes nothing', $$select (started_at is not null)::text from public.fixtures where id = (select f1 from t.fx)$$, 'true');
select t.is('F-2: a fixture that never started and is moved later is not latched', $$with u as (update public.fixtures set kickoff_at = kickoff_at + interval '1 day' where id = (select f3 from t.fx) returning started_at) select (started_at is null)::text from u$$, 'true');
select t.is('F-2: a fixture inserted as live is latched', $$with i as (insert into public.fixtures (competition_id, home_team_id, away_team_id, kickoff_at, status) select competition_id, home_team_id, away_team_id, now() + interval '1 day', 'live' from public.fixtures limit 1 returning started_at) select (started_at is not null)::text from i$$, 'true');

-- ==== F-3 and F-5: cancel refuses a closed or ended tournament, uses the real clock ================
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
reset role;
update public.tournaments set status = 'closed', closed_at = now() where id = t.tn(1);
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.refused('F-3: cancel in a closed tournament is refused', $$select * from public.cancel_bet(t.b(2))$$);
select t.is('F-3: nothing was refunded', $$select count(*) from public.ledger_entries where bet_id = t.b(2) and entry_type::text = 'stake_refund'$$, '0');
reset role;
update public.tournaments set status = 'open', closed_at = null where id = t.tn(1);
alter table public.tournaments disable trigger tournaments_freeze_rules;
update public.tournaments set ends_at = now() - interval '1 second', starts_at = now() - interval '2 days' where id = t.tn(1);
alter table public.tournaments enable trigger tournaments_freeze_rules;
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.refused('F-3: cancel after ends_at is refused', $$select * from public.cancel_bet(t.b(2))$$);
reset role;
alter table public.tournaments disable trigger tournaments_freeze_rules;
update public.tournaments set ends_at = now() + interval '30 days' where id = t.tn(1);
alter table public.tournaments enable trigger tournaments_freeze_rules;
-- F-5: transaction time vs real time. Kickoff 1 ms after the transaction started; sleep 50 ms; cancel must be refused.
update public.fixtures set kickoff_at = now() + interval '1 millisecond' where id = (select f3 from t.fx);
select pg_sleep(0.05);
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.refused('F-5: cancel after a kickoff that is in the future by now() but past by the real clock is refused', $$select * from public.cancel_bet(t.b(6))$$);
reset role;
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.is('F-5/F-10 control: a genuinely open bet cancels, refund 50', $$select status || ':' || refunded from public.cancel_bet(t.b(2))$$, 'cancelled:50.00');
select t.is('F-10: a repeated cancel reports no refund', $$select coalesce(refunded::text, 'null') || ':' || already_cancelled from public.cancel_bet(t.b(2))$$, 'null:true');

-- ==== F-13: refund rows tied to a cancelled bet ===================================================
reset role;
select t.refused('F-13: refund on a live bet refused', $$insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, bet_id, idempotency_key) values (t.tn(1), t.u('a'), 'stake_refund', 100, t.b(1), 'x:1')$$);
select t.refused('F-13: second refund on a cancelled bet refused', $$insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, bet_id, idempotency_key) values (t.tn(1), t.u('a'), 'stake_refund', 50, t.b(2), 'x:2')$$);
-- ==== F-14: a bet needs a leg ======================================================================
savepoint nolegs;
insert into public.bets (user_id, tournament_id, client_request_id, stake, odds_at_placement) values (t.u('b'), t.tn(1), gen_random_uuid(), 10, 2.0);
select t.refused('F-14: a bet with no leg cannot commit', $$set constraints all immediate$$);
rollback to savepoint nolegs;
-- ==== F-6: corrections on hidden bets ==================================================================
insert into public.corrections (tournament_id, bet_id, action, reason, balance_change) values (t.tn(1), t.b(7), 'void_bet', 'server bug', 77);
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.is('[0007: tournament bets visible to members from placement] F-6: B cannot read a correction about A''s hidden bet', $$select count(*) from public.corrections$$, '1');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.is('F-6: A can read it (own bet)', $$select count(*) from public.corrections$$, '1');
reset role;

-- ==== F-9: look-alike placeholder names ================================================================
select t.refused('F-9: "Deleted  user" (two spaces) refused', $$update public.profiles set display_name = 'Deleted  user' where id = t.u('b')$$);
select t.refused('F-9: "deleted-user 2" refused', $$update public.profiles set display_name = 'deleted-user 2' where id = t.u('b')$$);
select t.is('F-9: an ordinary name is fine', $$with u as (update public.profiles set display_name = 'Dela Ted' where id = t.u('b') returning 1) select count(*) from u$$, '1');

-- ==== F-4 and F-7: erase_user ====================================================================
insert into public.invites (tournament_id, code, created_by) values (t.tn(1), 'ABCDEFGH', t.u('a')), (t.tn(2), 'JKLMNPQR', t.u('b'));
insert into public.api_spend_log (provider, purpose, user_id) values ('anthropic', 'assistant', t.u('a'));
insert into public.reports (reporter_id, reported_user_id, share_id, reason, content_snapshot)
  select t.u('b'), null, s.id, 'other', '{"name":"A"}' from public.shares s where s.bet_id = t.b(1);
update public.profiles set created_at = '2020-01-01' where id = t.u('a');
select t.is('erase_user runs', $$select public.erase_user(t.u('a'))$$, 'anonymised');
select t.is('F-4: invite codes of the deleted creator are revoked', $$select (revoked_at is not null)::text from public.invites where code = 'ABCDEFGH'$$, 'true');
select t.is('F-4: a living creator''s invite (tournament Other) is untouched', $$select (revoked_at is null)::text from public.invites where code = 'JKLMNPQR'$$, 'true');
select t.is('F-7: invites.created_by cleared', $$select (created_by is null)::text from public.invites where code = 'ABCDEFGH'$$, 'true');
select t.is('F-7: api_spend_log no longer names the user', $$select count(*) from public.api_spend_log where user_id = t.u('a')$$, '0');
select t.is('F-7: report snapshot about the deleted user''s share is gone', $$select count(*) from public.reports where content_snapshot is not null$$, '0');
select t.is('F-7: sign-up time is no longer the original', $$select (created_at > '2021-01-01')::text from public.profiles where id = t.u('a')$$, 'true');

select 'FAILED: ' || label || ' (' || note || ')' from t.results where not ok order by id;
select 'RESULT: passed ' || count(*) filter (where ok) || ', failed ' || count(*) filter (where not ok) from t.results;
do $$ begin if exists (select 1 from t.results where not ok) then raise exception 'some checks failed'; end if; end $$;
rollback;
