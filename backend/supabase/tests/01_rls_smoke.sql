-- LOCAL TESTING ONLY. A smoke test of the access rules in 0001_init.sql against a plain Postgres
-- loaded with 00_local_supabase_stub.sql. It proves the policies behave as intended on Postgres;
-- it does NOT prove anything about a real Supabase project (real auth schema, API gateway, JWTs).
-- Run:  psql -v ON_ERROR_STOP=1 -f 00_local_supabase_stub.sql -f ../migrations/0001_init.sql -f 01_rls_smoke.sql
-- Every check raises an exception on failure; the last line printed is "ALL CHECKS PASSED".
begin;
-- 0010: these checks predate the access gate; turn it off for this run (13_access_gate.sql tests the gate itself).
do $g$ begin if exists (select 1 from information_schema.columns where table_schema = 'public' and table_name = 'app_config' and column_name = 'access_gate_enforced') then update public.app_config set access_gate_enforced = false; end if; end $g$;
create schema t;
grant usage on schema t to authenticated, anon;
create table t.passed (n int);
grant insert, select on t.passed to authenticated, anon;

create function t.eq(label text, got bigint, want bigint) returns void language plpgsql as $$
begin
  if got is distinct from want then raise exception 'FAIL %: got %, want %', label, got, want; end if;
  insert into t.passed values (1);
end $$;
-- runs a statement that must be refused (insufficient privilege, row-level security, or append-only trigger)
create function t.refused(label text, stmt text) returns void language plpgsql as $$
declare n bigint;
begin
  begin
    execute stmt;
    get diagnostics n = row_count;
  exception when insufficient_privilege or restrict_violation or check_violation then
    insert into t.passed values (1);
    return;
  end;
  if n = 0 then insert into t.passed values (1); return; end if;  -- silently filtered by RLS: also a refusal
  raise exception 'FAIL %: statement was allowed and changed % row(s)', label, n;
end $$;
grant execute on all functions in schema t to authenticated, anon;

-- ---- fixtures of the test (as the server) ----------------------------------------------------
insert into auth.users (id) values
  ('00000000-0000-0000-0000-00000000000a'), ('00000000-0000-0000-0000-00000000000b'),
  ('00000000-0000-0000-0000-00000000000c'), ('00000000-0000-0000-0000-00000000000d');
select t.eq('signup trigger creates profiles', (select count(*) from public.profiles), 4);
select t.eq('signup trigger creates settings', (select count(*) from public.profile_settings), 4);

insert into public.competitions (name) values ('Test League');
insert into public.teams (name, image_url) values ('Home FC', 'https://example.invalid/h.png'), ('Away FC', null);
insert into public.fixtures (competition_id, home_team_id, away_team_id, kickoff_at)
  values (1, 1, 2, now() + interval '2 days'),   -- fixture 1: not kicked off
         (1, 1, 2, now() - interval '1 hour');   -- fixture 2: kicked off

-- T1: A creates, B is a member. T2: A and C. D is in nothing.
insert into public.tournaments (id, creator_id, name, starts_at, ends_at, starting_balance, allowed_markets)
  values ('10000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-00000000000a', 'One',
          now() - interval '1 day', now() + interval '30 days', 1000, '{match_result}'),
         ('10000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-00000000000a', 'Two',
          now() - interval '1 day', now() + interval '30 days', 1000, '{match_result}');
insert into public.tournament_prizes values ('10000000-0000-0000-0000-000000000001', 1, 'Champion');
insert into public.tournament_members (tournament_id, user_id, role) values
  ('10000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-00000000000a', 'creator'),
  ('10000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-00000000000b', 'member'),
  ('10000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-00000000000a', 'creator'),
  ('10000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-00000000000c', 'member');
insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, idempotency_key) values
  ('10000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-00000000000a', 'starting_balance', 1000, 'start:t1:a'),
  ('10000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-00000000000b', 'starting_balance', 1000, 'start:t1:b');

-- A's bets: b1 tournament bet on the future fixture, b2 tournament bet on the started fixture,
-- b3 practice bet (future fixture), b4 practice bet shared to the feed.
insert into public.bets (id, user_id, tournament_id, client_request_id, stake, odds_at_placement) values
  ('20000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-00000000000a', '10000000-0000-0000-0000-000000000001', gen_random_uuid(), 100, 2.0),
  ('20000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-00000000000a', '10000000-0000-0000-0000-000000000001', gen_random_uuid(), 100, 2.0),
  ('20000000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-00000000000a', null, gen_random_uuid(), null, 2.0),
  ('20000000-0000-0000-0000-000000000004', '00000000-0000-0000-0000-00000000000a', null, gen_random_uuid(), null, 2.0);
insert into public.bet_legs (bet_id, leg_no, fixture_id, fixture_label, kickoff_at_placement, market, selection, price_group, pricing_source, odds_at_placement)
  select b.id, 1, case when b.id = '20000000-0000-0000-0000-000000000002' then 2 else 1 end, 'Home FC v Away FC',
         now(), 'match_result', '1', 1, 'bookmaker', 2.0
  from public.bets b;
insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, bet_id, idempotency_key) values
  ('10000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-00000000000a', 'stake', -100, '20000000-0000-0000-0000-000000000001', 'stake:b1'),
  ('10000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-00000000000a', 'stake', -100, '20000000-0000-0000-0000-000000000002', 'stake:b2');
insert into public.shares (bet_id, user_id, audience) values
  ('20000000-0000-0000-0000-000000000004', '00000000-0000-0000-0000-00000000000a', 'feed');
insert into public.corrections (tournament_id, bet_id, actor_id, action, reason) values
  ('10000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-00000000000a', 'void_bet', 'test correction');

-- ---- server-side guards (they bind every role) ----------------------------------------------
select t.refused('ledger UPDATE refused even for the server', $$update public.ledger_entries set amount = 5 where idempotency_key = 'start:t1:a'$$);
select t.refused('ledger DELETE refused even for the server', $$delete from public.ledger_entries where idempotency_key = 'start:t1:a'$$);
select t.refused('ledger TRUNCATE refused', $$truncate public.ledger_entries$$);
select t.refused('tournament rules frozen (T2)', $$update public.tournaments set starting_balance = 5 where name = 'One'$$);
select t.refused('prizes frozen after creation (T2)', $$update public.tournament_prizes set title = 'x'$$);
select t.refused('corrections append-only (T7)', $$update public.corrections set reason = 'changed'$$);
select t.refused('forecast after kickoff refused', $$insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities) values (2, 'model', 'v', '{}', '{}')$$);
create function t.grid() returns jsonb language sql as $$ select jsonb_build_object('max_goals', 10, 'unit', 0.000000001, 'tail_mass', 0,
  'n', (select jsonb_agg(case when i = 0 then (select jsonb_agg(case when j = 0 then 1000000000 else 0 end) from generate_series(0, 10) j) else (select jsonb_agg(0) from generate_series(0, 10)) end) from generate_series(0, 10) i)) $$;
insert into public.forecasts (fixture_id, kind, model_version, scoreline_table, market_probabilities) values (1, 'model', 'v', t.grid(), private.grid_markets(t.grid())), (1, 'shadow', 'v', t.grid(), private.grid_markets(t.grid()));
select t.refused('forecast immutable', $$update public.forecasts set market_probabilities = '{"a":1}'$$);
do $$ begin
  begin
    insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, idempotency_key)
    values ('10000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-00000000000a', 'starting_balance', 1000, 'start:t1:a');
    raise exception 'FAIL duplicate idempotency key accepted';
  exception when unique_violation then insert into t.passed values (1);
  end;
end $$;

-- ---- as A (owner) -----------------------------------------------------------------------------
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.eq('A sees all own bets', (select count(*) from public.bets), 4);
select t.eq('A balance derived from ledger', (select balance from public.my_balances where tournament_id = '10000000-0000-0000-0000-000000000001')::bigint, 800);
select t.eq('A sees only own ledger rows', (select count(*) from public.ledger_entries), 3);
select t.eq('A reads own settings', (select count(*) from public.profile_settings), 1);
select t.eq('shadow forecast hidden (M5)', (select count(*) from public.forecasts), 1);
select t.refused('A cannot insert ledger rows (T3)', $$insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, idempotency_key) values ('10000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-00000000000a', 'starting_balance', 9999, 'cheat')$$);
select t.refused('A cannot update own ledger rows (T3)', $$update public.ledger_entries set amount = 9999$$);
select t.refused('A cannot delete own ledger rows (T3)', $$delete from public.ledger_entries$$);
select t.refused('A cannot insert a bet directly (T4)', $$insert into public.bets (user_id, client_request_id, odds_at_placement) values ('00000000-0000-0000-0000-00000000000a', gen_random_uuid(), 50)$$);
select t.refused('A cannot edit a bet (T4)', $$update public.bets set odds_at_placement = 50$$);
select t.refused('A cannot set own age confirmation (A1)', $$update public.profile_settings set age_confirmed_at = now()$$);
select t.refused('A cannot edit B profile', $$update public.profiles set display_name = 'Hacked' where id = '00000000-0000-0000-0000-00000000000b'$$);
select t.refused('A cannot create a tournament directly', $$insert into public.tournaments (name, starts_at, ends_at, starting_balance, allowed_markets) values ('Zed', now(), now() + interval '1 day', 1, '{btts}')$$);
select t.refused('A cannot read the spend log', $$select 1 from public.api_spend_log$$);
update public.profiles set display_name = 'Alice' where id = '00000000-0000-0000-0000-00000000000a';
select t.eq('A edits own display name', (select count(*) from public.profiles where display_name = 'Alice'), 1);

-- ---- as B (fellow member of tournament One) ---------------------------------------------------
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.eq('B, a fellow member, sees A''s tournament bet before kickoff (decision of 23 Nov, 0007)', (select count(*) from public.bets where id = '20000000-0000-0000-0000-000000000001'), 1);
select t.eq('B sees its legs too, so it can copy the bet (0007)', (select count(*) from public.bet_legs where bet_id = '20000000-0000-0000-0000-000000000001'), 1);
select t.eq('B sees A''s tournament bet after kickoff (S2)', (select count(*) from public.bets where id = '20000000-0000-0000-0000-000000000002'), 1);
select t.eq('B does not see A''s unshared practice bet', (select count(*) from public.bets where id = '20000000-0000-0000-0000-000000000003'), 0);
select t.eq('B sees A''s shared practice bet (S1)', (select count(*) from public.bets where id = '20000000-0000-0000-0000-000000000004'), 1);
select t.eq('B feed has one share', (select count(*) from public.shares), 1);
select t.eq('B sees no ledger rows of A (T3)', (select count(*) from public.ledger_entries where user_id <> '00000000-0000-0000-0000-00000000000b'), 0);
select t.eq('B cannot read A''s settings', (select count(*) from public.profile_settings where user_id <> '00000000-0000-0000-0000-00000000000b'), 0);
select t.eq('B sees only tournament One', (select count(*) from public.tournaments), 1);
select t.eq('B sees corrections of One (T7)', (select count(*) from public.corrections), 1);
select t.eq('B sees no invites (creator only)', (select count(*) from public.invites), 0);
select t.eq('B leaderboard has two rows (T6)', (select count(*) from public.get_leaderboard('10000000-0000-0000-0000-000000000001')), 2);
select t.eq('B leaderboard shows A at 900: the open stake of 100 is left out (S2)', (select balance from public.get_leaderboard('10000000-0000-0000-0000-000000000001') where display_name = 'Alice')::bigint, 900);
select t.eq('B leaderboard shows that A has one open bet, nothing more (S2)', (select open_bets from public.get_leaderboard('10000000-0000-0000-0000-000000000001') where display_name = 'Alice'), 1);
select t.eq('B gets nothing from tournament Two leaderboard', (select count(*) from public.get_leaderboard('10000000-0000-0000-0000-000000000002')), 0);

-- ---- as C (in tournament Two with A; not in One) ----------------------------------------------
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000c';
select t.eq('C does not see A''s tournament-One bets', (select count(*) from public.bets where tournament_id is not null), 0);
select t.eq('C sees A''s shared practice bet', (select count(*) from public.bets), 1);
insert into public.blocks (blocker_id, blocked_id) values ('00000000-0000-0000-0000-00000000000c', '00000000-0000-0000-0000-00000000000a');
select t.eq('after C blocks A, C sees no shared bet (A4)', (select count(*) from public.bets), 0);
select t.eq('after C blocks A, C feed is empty (A4)', (select count(*) from public.shares), 0);
select t.refused('C cannot block on behalf of B', $$insert into public.blocks (blocker_id, blocked_id) values ('00000000-0000-0000-0000-00000000000b', '00000000-0000-0000-0000-00000000000a')$$);

-- ---- as D (member of nothing) -----------------------------------------------------------------
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000d';
select t.eq('D sees no tournaments', (select count(*) from public.tournaments), 0);
select t.eq('D sees no members', (select count(*) from public.tournament_members), 0);
select t.eq('D sees no prizes', (select count(*) from public.tournament_prizes), 0);
select t.eq('D sees no corrections', (select count(*) from public.corrections), 0);
select t.eq('D sees no bets', (select count(*) from public.bets), 0);
select t.eq('D sees no legs', (select count(*) from public.bet_legs), 0);
select t.eq('D sees no shares', (select count(*) from public.shares), 0);
select t.eq('D sees only own profile', (select count(*) from public.profiles), 1);
select t.eq('D leaderboard empty', (select count(*) from public.get_leaderboard('10000000-0000-0000-0000-000000000001')), 0);
select t.eq('D sees fixtures (M1)', (select count(*) from public.fixtures), 2);
select t.eq('D sees team images (M6)', (select count(*) from public.teams where image_url is not null), 1);

-- ---- as A again: block is mutual, sharing switch (S4) ----------------------------------------
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.eq('A does not see who blocked them', (select count(*) from public.blocks), 0);
update public.profile_settings set sharing_enabled = false where user_id = '00000000-0000-0000-0000-00000000000a';
select t.eq('sharing off revokes A''s shares (S4)', (select count(*) from public.shares where revoked_at is null), 0);
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.eq('sharing off: B loses the shared practice bet (S4)', (select count(*) from public.bets where id = '20000000-0000-0000-0000-000000000004'), 0);
select t.eq('sharing off: B still sees the tournament bet after kickoff', (select count(*) from public.bets where id = '20000000-0000-0000-0000-000000000002'), 1);

-- ---- anonymous (not signed in) ----------------------------------------------------------------
set local role anon;
set local request.jwt.claim.sub = '';
select t.refused('anon cannot read fixtures', $$select 1 from public.fixtures$$);
select t.refused('anon cannot read bets', $$select 1 from public.bets$$);
select t.refused('anon cannot call the leaderboard', $$select * from public.get_leaderboard('10000000-0000-0000-0000-000000000001')$$);

-- ---- account deletion (A3, decision of 15 Nov) as the server -----------------------------------
reset role;
-- The draft had a session flag that opened the ledger to UPDATE and DELETE (review B-3). It must do nothing now.
select set_config('betanalyst.account_deletion', 'on', true);
select t.refused('B-3: ledger UPDATE refused with the old deletion flag set', $$update public.ledger_entries set amount = -1 where idempotency_key = 'stake:b1'$$);
select t.refused('B-3: ledger DELETE refused with the old deletion flag set', $$delete from public.ledger_entries where idempotency_key = 'stake:b1'$$);
select t.refused('B-3: corrections UPDATE refused with the old deletion flag set', $$update public.corrections set reason = 'rewritten'$$);
select t.refused('A3: a tournament bet cannot be deleted', $$delete from public.bets where id = '20000000-0000-0000-0000-000000000001'$$);
delete from auth.users where id = '00000000-0000-0000-0000-00000000000a';   -- A: creator of both tournaments
delete from auth.users where id = '00000000-0000-0000-0000-00000000000d';   -- D: never in a tournament
select t.eq('A3: A''s profile is kept as an anonymous placeholder', (select count(*) from public.profiles where id = '00000000-0000-0000-0000-00000000000a' and display_name = 'Deleted user' and avatar_id = 1 and deleted_at is not null), 1);
select t.eq('A3: A''s switches and confirmations are gone', (select count(*) from public.profile_settings where user_id = '00000000-0000-0000-0000-00000000000a'), 0);
select t.eq('A3: A''s assistant settings are gone', (select count(*) from public.assistant_settings where user_id = '00000000-0000-0000-0000-00000000000a'), 0);
select t.eq('A3: A''s practice bets are gone', (select count(*) from public.bets where tournament_id is null), 0);
select t.eq('A3: A''s tournament bets are kept', (select count(*) from public.bets where user_id = '00000000-0000-0000-0000-00000000000a' and tournament_id is not null), 2);
select t.eq('A3: their legs are kept', (select count(*) from public.bet_legs), 2);
select t.eq('A3: every ledger row is kept', (select count(*) from public.ledger_entries), 4);
select t.eq('A3: the correction is kept', (select count(*) from public.corrections), 1);
select t.eq('A3: A''s shares are gone', (select count(*) from public.shares), 0);
select t.eq('A3: blocks involving A are gone', (select count(*) from public.blocks), 0);
select t.eq('A3: memberships are kept', (select count(*) from public.tournament_members where user_id = '00000000-0000-0000-0000-00000000000a'), 2);
select t.eq('A3: both tournaments carry on', (select count(*) from public.tournaments where status = 'open'), 2);
select t.eq('A3: a user who was never in a tournament is removed entirely', (select count(*) from public.profiles where id = '00000000-0000-0000-0000-00000000000d'), 0);
select t.refused('A3: a live user cannot call themselves Deleted user', $$update public.profiles set display_name = 'deleted User' where id = '00000000-0000-0000-0000-00000000000b'$$);
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.eq('A3: B''s leaderboard still has two rows', (select count(*) from public.get_leaderboard('10000000-0000-0000-0000-000000000001')), 2);
select t.eq('A3: A is shown as Deleted user with the same balance', (select balance from public.get_leaderboard('10000000-0000-0000-0000-000000000001') where display_name = 'Deleted user' and is_deleted)::bigint, 900);
select t.eq('A3: B still sees A''s kicked-off tournament bet', (select count(*) from public.bets where id = '20000000-0000-0000-0000-000000000002'), 1);
select t.refused('A3: a client cannot call erase_user', $$select public.erase_user('00000000-0000-0000-0000-00000000000b')$$);
reset role;

select 'ALL CHECKS PASSED: ' || count(*) || ' checks' as result from t.passed;
rollback;
