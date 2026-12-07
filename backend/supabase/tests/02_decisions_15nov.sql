-- LOCAL TESTING ONLY. Checks for the owner's decisions of 15 Nov and review findings B-1, B-2, B-3:
-- hidden stakes and the leaderboard, leg-by-leg reveal at the kickoff moment, postponed fixtures,
-- cancel before kickoff, and account deletion that keeps and anonymises tournament history.
-- Run after the stub and the migration (01_rls_smoke.sql may run before it; both roll back):
--   psql -v ON_ERROR_STOP=1 -f 00_local_supabase_stub.sql -f ../migrations/0001_init.sql -f 01_rls_smoke.sql -f 02_decisions_15nov.sql
-- Unlike 01, a failed check does not stop the run: every check is recorded, the failed ones are
-- listed, the line "RESULT: passed N, failed M" is printed, and the run ends with an error if M > 0.
-- That makes it possible to run this file against the phase 0 draft and count what it catches.
-- "Time passing" is imitated by moving a fixture's kickoff_at relative to now(); now() is constant
-- inside this transaction, so kickoff_at = now() is the kickoff moment itself.
-- It proves the rules on plain Postgres only; nothing here exercises a real Supabase project.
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

-- runs a query that returns one value and compares it, as text, with the expected value
create function t.is(label text, stmt text, want text) returns void language plpgsql as $$
declare got text;
begin
  begin
    execute stmt into got;
  exception when others then
    insert into t.results (label, ok, note) values (label, false, 'error: ' || sqlerrm);
    return;
  end;
  insert into t.results (label, ok, note)
  values (label, got is not distinct from want, 'got ' || coalesce(got, 'null') || ', want ' || coalesce(want, 'null'));
end $$;
-- runs a statement that must be refused: by privilege, row rules, a guard, or by touching no row
create function t.refused(label text, stmt text) returns void language plpgsql as $$
declare n bigint;
begin
  begin
    execute stmt;
    get diagnostics n = row_count;
  exception
    when insufficient_privilege or restrict_violation or check_violation or no_data_found then
      insert into t.results (label, ok, note) values (label, true, 'refused: ' || sqlerrm);
      return;
    when others then
      insert into t.results (label, ok, note) values (label, false, 'unexpected error: ' || sqlerrm);
      return;
  end;
  insert into t.results (label, ok, note) values (label, n = 0, 'statement ran, rows: ' || n);
end $$;
-- Everything the current role can read: every table and view in public it has SELECT on, plus the
-- read functions. Returned as one checksum, so two worlds can be compared.
create function t.snapshot() returns text language plpgsql as $$
declare r record; part jsonb; acc text := '';
begin
  for r in select c.oid::regclass as rel from pg_class c join pg_namespace n on n.oid = c.relnamespace
           where n.nspname = 'public' and c.relkind in ('r', 'v')
             and has_any_column_privilege(c.oid, 'SELECT') order by c.relname loop
    -- only the columns the role may read (since review F-11 bet_legs and ledger_entries have no readable id)
    execute format('select coalesce(jsonb_agg(to_jsonb(x) order by to_jsonb(x)::text), ''[]'') from (select %s from %s) x',
      (select string_agg(format('%I', a.attname), ', ' order by a.attnum) from pg_attribute a
        where a.attrelid = r.rel and a.attnum > 0 and not a.attisdropped and has_column_privilege(r.rel, a.attnum, 'SELECT')),
      r.rel) into part;
    acc := acc || r.rel::text || part::text;
  end loop;
  select coalesce(jsonb_agg(to_jsonb(x) order by to_jsonb(x)::text), '[]') into part from public.get_leaderboard(t.tn(1)) x;
  acc := acc || 'leaderboard' || part::text;
  if to_regprocedure('public.get_visible_bets(uuid, uuid[])') is not null then
    execute 'select coalesce(jsonb_agg(to_jsonb(x) order by to_jsonb(x)::text), ''[]'') from public.get_visible_bets() x' into part;
    acc := acc || 'visible' || part::text;
  end if;
  return md5(acc);
end $$;
grant execute on all functions in schema t to authenticated, anon;

-- ---- the scene (as the server; nothing here uses anything new, so it also loads on the draft) ----
insert into auth.users (id) values (t.u('a')), (t.u('b')), (t.u('c')), (t.u('d'));
insert into public.competitions (name) values ('Test League');
insert into public.teams (name) values ('Home FC'), ('Away FC');
insert into public.fixtures (competition_id, home_team_id, away_team_id, kickoff_at)
  select c.id, min(tm.id), max(tm.id), now() + k.d
  from public.competitions c cross join public.teams tm
  cross join (values (interval '1 hour', 1), (interval '2 days', 2), (interval '3 days', 3)) k(d, o)
  group by c.id, k.d, k.o order by k.o;
create function t.f(n int) returns bigint language sql stable as $$
  select id from public.fixtures order by kickoff_at, id offset n - 1 limit 1 $$;
create table t.fx as select t.f(1) as f1, t.f(2) as f2, t.f(3) as f3;   -- fixed ids: kickoff times will move
grant select on t.fx to authenticated, anon;

-- Tournament 1: A (creator) and B. Tournament 2: A and C, so C is feed audience only. D is in nothing.
insert into public.tournaments (id, creator_id, name, starts_at, ends_at, starting_balance, allowed_markets) values
  (t.tn(1), t.u('a'), 'One', now() - interval '1 day', now() + interval '30 days', 1000, '{match_result}'),
  (t.tn(2), t.u('a'), 'Two', now() - interval '1 day', now() + interval '30 days', 1000, '{match_result}');
insert into public.tournament_members (tournament_id, user_id, role) values
  (t.tn(1), t.u('a'), 'creator'), (t.tn(1), t.u('b'), 'member'),
  (t.tn(2), t.u('a'), 'creator'), (t.tn(2), t.u('c'), 'member');
insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, idempotency_key) values
  (t.tn(1), t.u('a'), 'starting_balance', 1000, 'start:1:a'), (t.tn(1), t.u('b'), 'starting_balance', 1000, 'start:1:b'),
  (t.tn(2), t.u('a'), 'starting_balance', 1000, 'start:2:a'), (t.tn(2), t.u('c'), 'starting_balance', 1000, 'start:2:c');

-- B's own bet (bet 9) on fixture 2, stake 50; A's bets 2 and 3 (single legs, fixtures 2 and 3);
-- A's practice bet 5 with a settlement, shared; A's report and learned profile (for deletion).
insert into public.bets (id, user_id, tournament_id, client_request_id, stake, odds_at_placement) values
  (t.b(9), t.u('b'), t.tn(1), gen_random_uuid(), 50, 2.0),
  (t.b(2), t.u('a'), t.tn(1), gen_random_uuid(), 120, 2.0),
  (t.b(3), t.u('a'), t.tn(1), gen_random_uuid(), 60, 2.0),
  (t.b(5), t.u('a'), null, gen_random_uuid(), null, 2.0);
insert into public.bet_legs (bet_id, leg_no, fixture_id, fixture_label, kickoff_at_placement, market, selection, price_group, pricing_source, odds_at_placement)
  select v.bet, 1, v.fx, 'Home FC v Away FC', f.kickoff_at, 'match_result', '1', 1, 'bookmaker', 2.0
  from (values (t.b(9), (select f2 from t.fx)), (t.b(2), (select f2 from t.fx)),
               (t.b(3), (select f3 from t.fx)), (t.b(5), (select f2 from t.fx))) v(bet, fx)
  join public.fixtures f on f.id = v.fx;
insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, bet_id, idempotency_key) values
  (t.tn(1), t.u('b'), 'stake', -50, t.b(9), 'stake:9'),
  (t.tn(1), t.u('a'), 'stake', -120, t.b(2), 'stake:2'),
  (t.tn(1), t.u('a'), 'stake', -60, t.b(3), 'stake:3');
insert into public.settlements (bet_id, version, trigger, outcome, final_odds, payout, leg_results)
  values (t.b(5), 1, 'auto', 'lost', 2.0, 0, '[]');
insert into public.shares (bet_id, user_id, audience) values (t.b(5), t.u('a'), 'feed');
insert into public.reports (reporter_id, reported_user_id, reason) values (t.u('a'), t.u('b'), 'other'), (t.u('b'), t.u('a'), 'other');
insert into public.assistant_profiles (user_id) values (t.u('a'));
insert into public.blocks (blocker_id, blocked_id) values (t.u('d'), t.u('a'));

-- A's two-leg bet 1: leg 1 on fixture 1 (odds 2.0), leg 2 on fixture 2 (odds 3.0), combined 6.0.
create function t.place_bet1(p_stake numeric) returns void language sql as $$
  insert into public.bets (id, user_id, tournament_id, client_request_id, stake, odds_at_placement, description)
    values (t.b(1), t.u('a'), t.tn(1), '30000000-0000-0000-0000-000000000001', p_stake, 6.0, 'two legs');
  insert into public.bet_legs (bet_id, leg_no, fixture_id, fixture_label, kickoff_at_placement, market, selection, price_group, pricing_source, odds_at_placement)
    select t.b(1), v.n, v.fx, 'Home FC v Away FC', now() + interval '1 hour', 'match_result', v.sel, v.n, 'bookmaker', v.o
    from (values (1, (select f1 from t.fx), '1', 2.0), (2, (select f2 from t.fx), 'X', 3.0)) v(n, fx, sel, o);
  insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, bet_id, idempotency_key)
    values (t.tn(1), t.u('a'), 'stake', -p_stake, t.b(1), 'stake:1');
  insert into public.shares (bet_id, user_id, audience) values (t.b(1), t.u('a'), 'feed');
$$;

-- ==== 1. B-1: nothing B can read depends on A's hidden stake =====================================
-- Two worlds that differ only in the stake of A's hidden bet 1 (400 or 250). B's whole readable
-- world must have the same checksum in both; A's own must differ (which shows the snapshot can see a stake).
savepoint world;
select t.place_bet1(400);
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.snapshot() as b400 \gset
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000c';
select t.snapshot() as c400 \gset
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.snapshot() as a400 \gset
reset role;
rollback to savepoint world;
select t.place_bet1(250);
insert into public.settlements (bet_id, version, trigger, outcome, final_odds, payout, leg_results)
  values (t.b(1), 1, 'auto', 'lost', 6.0, 0, '[{"leg_no":1},{"leg_no":2,"selection":"X"}]');   -- early loss; lists every leg
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.is('control: A''s own readable world does change with A''s stake', $$select (t.snapshot() <> '$$ || :'a400' || $$')::text$$, 'true');
select t.is('[0007: tournament bets visible to members from placement] A sees all four of their own bets', $$select count(*) from public.bets$$, '5');
select t.is('A''s spendable balance has all open stakes deducted (1000-250-120-60)', $$select balance from public.my_balances where tournament_id = t.tn(1)$$, '570.00');

set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.is('[0007: tournament bets visible to members from placement] B-1: B''s whole readable world is identical whether A''s hidden stake is 250 or 400', $$select (t.snapshot() = '$$ || :'b400' || $$')::text$$, 'false');
select t.is('B-1: leaderboard shows A at 1000, open stakes left out', $$select balance from public.get_leaderboard(t.tn(1)) where user_id = t.u('a')$$, '1000.00');
select t.is('S2: the only thing shown is the count: A has 3 open bets', $$select open_bets from public.get_leaderboard(t.tn(1)) where user_id = t.u('a')$$, '3');
select t.is('B-1: the leaderboard is the same for everyone: B''s own open stake is left out too', $$select balance from public.get_leaderboard(t.tn(1)) where user_id = t.u('b')$$, '1000.00');
select t.is('B''s own spendable balance is in my_balances (1000-50)', $$select balance from public.my_balances where tournament_id = t.tn(1)$$, '950.00');
select t.is('[0007: tournament bets visible to members from placement] S2 before any kickoff: B reads no bet row of A', $$select count(*) from public.bets where user_id = t.u('a') and tournament_id is not null$$, '3');
select t.is('[0007: tournament bets visible to members from placement] S2 before any kickoff: B reads no leg of A', $$select count(*) from public.bet_legs l where l.bet_id in (t.b(1), t.b(2), t.b(3))$$, '4');
select t.is('[0007: tournament bets visible to members from placement] S2 before any kickoff: no summary of A''s bets', $$select count(*) from public.get_visible_bets(t.tn(1)) where user_id = t.u('a')$$, '3');
select t.is('S2 before any kickoff: no ledger row of A', $$select count(*) from public.ledger_entries where user_id = t.u('a')$$, '0');
select t.is('[0007: tournament bets visible to members from placement] S2 before any kickoff: no settlement of A''s tournament bet', $$select count(*) from public.settlements where bet_id = t.b(1)$$, '1');
select t.is('[0007: tournament bets visible to members from placement] S2 before any kickoff: the feed share of the tournament bet is not listed', $$select count(*) from public.shares where bet_id = t.b(1)$$, '1');
select t.is('B-4: the helper that answered whether two other people have a block between them is gone', $$select (to_regprocedure('private.is_blocked_between(uuid, uuid)') is null)::text$$, 'true');
select t.is('B-4: its replacement answers only about the caller (D blocked A, not B)', $$select private.is_blocked_with(t.u('a'))::text$$, 'false');

set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000c';
select t.is('B-1: C''s readable world (feed audience) is identical too', $$select (t.snapshot() = '$$ || :'c400' || $$')::text$$, 'true');
select t.is('S2: C, feed audience, sees nothing of the hidden tournament bet', $$select (select count(*) from public.bets where id = t.b(1)) + (select count(*) from public.bet_legs where bet_id = t.b(1)) + (select count(*) from public.shares where bet_id = t.b(1))$$, '0');

-- ==== 2. B-2: the kickoff moment, leg by leg =====================================================
reset role;
update public.fixtures set kickoff_at = now() + interval '1 microsecond' where id = (select f1 from t.fx);
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.is('[0007: tournament bets visible to members from placement] one microsecond before the first kickoff: still no leg', $$select count(*) from public.bet_legs where bet_id = t.b(1)$$, '2');
select t.is('one microsecond before the first kickoff: stake still off the leaderboard', $$select balance from public.get_leaderboard(t.tn(1)) where user_id = t.u('a')$$, '1000.00');
reset role;
update public.fixtures set kickoff_at = now() where id = (select f1 from t.fx);     -- the first kickoff, exactly
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.is('[0007: tournament bets visible to members from placement] at the first kickoff: B reads exactly one leg of the two-leg bet', $$select count(*) from public.bet_legs where bet_id = t.b(1)$$, '2');
select t.is('at the first kickoff: it is leg 1, with its own selection and odds', $$select leg_no || ':' || selection || ':' || odds_at_placement from public.bet_legs where bet_id = t.b(1)$$, '1:1:2.0000');
select t.is('[0007: tournament bets visible to members from placement] B-2: the leg on the later match is not readable', $$select count(*) from public.bet_legs where bet_id = t.b(1) and leg_no = 2$$, '1');
select t.is('[0007: tournament bets visible to members from placement] B-2: the bet row (combined odds, description) is not readable yet', $$select count(*) from public.bets where id = t.b(1)$$, '1');
select t.is('[0007: tournament bets visible to members from placement] B-2: the settlement, which lists every leg, is not readable yet', $$select count(*) from public.settlements where bet_id = t.b(1)$$, '1');
select t.is('[0007: tournament bets visible to members from placement] at the first kickoff: the summary gives stake and number of hidden legs', $$select visibility || ':' || stake || ':' || legs_total || ':' || legs_hidden from public.get_visible_bets(t.tn(1)) where bet_id = t.b(1)$$, 'full:250.00:2:0');
select t.is('[0007: tournament bets visible to members from placement] B-2: the summary withholds the combined odds while a leg is hidden', $$select (odds_at_placement is null and payout is null and placed_at is null)::text from public.get_visible_bets(t.tn(1)) where bet_id = t.b(1)$$, 'false');
select t.is('at the first kickoff: the stake of that bet, and only that one, comes off the leaderboard', $$select balance from public.get_leaderboard(t.tn(1)) where user_id = t.u('a')$$, '750.00');
select t.is('at the first kickoff: A has 2 open bets left', $$select open_bets from public.get_leaderboard(t.tn(1)) where user_id = t.u('a')$$, '2');
select t.is('at the first kickoff: the feed share is listed', $$select count(*) from public.shares where bet_id = t.b(1)$$, '1');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000c';
select t.is('feed audience C (not in tournament 1): nothing, since review F-1 a feed share does not carry tournament bets', $$select (select count(*) from public.bet_legs where bet_id = t.b(1)) || ':' || (select count(*) from public.bets where id = t.b(1)) || ':' || (select count(*) from public.get_visible_bets(null, array[t.b(1)]))$$, '0:0:0');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000d';
select t.is('outsider D: nothing at all', $$select (select count(*) from public.bet_legs) + (select count(*) from public.bets) + (select count(*) from public.get_visible_bets()) + (select count(*) from public.get_leaderboard(t.tn(1)))$$, '0');

-- ==== 4. T4: cancel until the first kickoff ======================================================
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.refused('T4: A cannot cancel bet 1, its first leg has kicked off', $$select * from public.cancel_bet(t.b(1))$$);
select t.is('T4: the refused cancel wrote nothing', $$select count(*) || ':' || sum(amount) from public.ledger_entries where bet_id = t.b(1)$$, '1:-250.00');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.refused('T4: B cannot cancel A''s bet', $$select * from public.cancel_bet(t.b(2))$$);
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.is('T4: A cancels open bet 2 and gets the stake back', $$select status || ':' || refunded || ':' || balance || ':' || already_cancelled from public.cancel_bet(t.b(2))$$, 'cancelled:120.00:690.00:false');
select t.is('T4: the bet is marked cancelled', $$select status::text from public.bets where id = t.b(2)$$, 'cancelled');
select t.is('T4: the refund is a new ledger row; the stake row is untouched', $$select string_agg(entry_type || ' ' || amount, ', ' order by amount) from public.ledger_entries where bet_id = t.b(2)$$, 'stake -120.00, stake_refund 120.00');
select t.is('T4: A''s spendable balance is 1000-250-60', $$select balance from public.my_balances where tournament_id = t.tn(1)$$, '690.00');
select t.is('T4: cancelling again reports it and refunds nothing more', $$select already_cancelled::text from public.cancel_bet(t.b(2))$$, 'true');
select t.is('T4: still exactly one refund row', $$select count(*) from public.ledger_entries where bet_id = t.b(2) and entry_type::text = 'stake_refund'$$, '1');
select t.refused('T4: A cannot mark a bet cancelled by writing the table', $$update public.bets set status = 'cancelled' where id = t.b(3)$$);
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.is('T4: for B the leaderboard balance of A is unchanged by the cancel', $$select balance from public.get_leaderboard(t.tn(1)) where user_id = t.u('a')$$, '750.00');
select t.is('T4: A''s open-bet count drops to 1', $$select open_bets from public.get_leaderboard(t.tn(1)) where user_id = t.u('a')$$, '1');

-- ==== 2b. Postponed fixtures =====================================================================
reset role;
update public.fixtures set status = 'postponed', kickoff_at = now() - interval '1 hour' where id = (select f3 from t.fx);
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.is('[0007: tournament bets visible to members from placement] postponed: old kickoff time has passed, the leg stays hidden', $$select count(*) from public.bet_legs where bet_id = t.b(3)$$, '1');
select t.is('postponed: its stake stays off the leaderboard', $$select balance || ':' || open_bets from public.get_leaderboard(t.tn(1)) where user_id = t.u('a')$$, '750.00:1');
reset role;
update public.bet_legs set result = 'void', void_reason = 'no_result_48h' where bet_id = t.b(3);
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.is('postponed then voided by settlement: the leg is revealed', $$select count(*) from public.bet_legs where bet_id = t.b(3)$$, '1');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.refused('T4: a bet with a settled leg can no longer be cancelled', $$select * from public.cancel_bet(t.b(3))$$);
reset role;
update public.bet_legs set result = 'pending', void_reason = null where bet_id = t.b(3);
update public.fixtures set status = 'scheduled', kickoff_at = now() where id = (select f3 from t.fx);
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.is('rescheduled and kicked off: single-leg bet fully visible, stake deducted', $$select (select count(*) from public.bets where id = t.b(3)) || ':' || (select balance from public.get_leaderboard(t.tn(1)) where user_id = t.u('a'))$$, '1:690.00');

-- ==== 2c. The second kickoff =====================================================================
reset role;
update public.fixtures set kickoff_at = now() where id = (select f2 from t.fx);
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.is('at the second kickoff: both legs readable', $$select count(*) from public.bet_legs where bet_id = t.b(1)$$, '2');
select t.is('at the second kickoff: the bet row with its combined odds is readable', $$select odds_at_placement from public.bets where id = t.b(1)$$, '6.0000');
select t.is('at the second kickoff: the summary is full', $$select visibility || ':' || legs_hidden || ':' || odds_at_placement from public.get_visible_bets(t.tn(1)) where bet_id = t.b(1)$$, 'full:0:6.0000');
select t.is('at the second kickoff: the settlement is readable', $$select count(*) from public.settlements where bet_id = t.b(1)$$, '1');
select t.is('T4: a cancelled bet is never shown to others, even after its match kicks off', $$select (select count(*) from public.bets where id = t.b(2)) + (select count(*) from public.bet_legs where bet_id = t.b(2)) + (select count(*) from public.get_visible_bets(null, array[t.b(2)]))$$, '0');
select t.is('all open bets locked: leaderboard equals the true balances', $$select string_agg(balance::text || '/' || open_bets, ' ' order by display_name desc) from public.get_leaderboard(t.tn(1))$$, '950.00/0 690.00/0');

-- ==== 3. B-3 and A3: deletion keeps the ledger untouched =========================================
reset role;
select set_config('betanalyst.account_deletion', 'on', true);    -- the draft's escape hatch
select t.refused('B-3: ledger UPDATE refused with the old flag set', $$update public.ledger_entries set amount = -1 where idempotency_key = 'stake:1'$$);
select t.refused('B-3: ledger DELETE refused with the old flag set', $$delete from public.ledger_entries where idempotency_key = 'stake:1'$$);
select t.refused('B-3: settlement UPDATE refused with the old flag set', $$update public.settlements set payout = 999 where bet_id = t.b(1)$$);
select t.refused('B-3: settlement DELETE of a tournament bet refused with the old flag set', $$delete from public.settlements where bet_id = t.b(1)$$);
select t.refused('A3: a tournament bet cannot be deleted, flag or not', $$delete from public.bets where id = t.b(1)$$);
select coalesce(md5(string_agg(l::text, '|' order by l.id)), 'none') as ledger_before from public.ledger_entries l \gset
select coalesce(md5(string_agg(s::text, '|' order by s.id)), 'none') as settle_before from public.settlements s where bet_id = t.b(1) \gset
select coalesce(md5(string_agg(b::text, '|' order by b.id)), 'none') as bets_before from public.bets b where tournament_id is not null \gset
select t.is('A3: deleting the sign-in account of A (creator, with history) succeeds',
  $$with d as (delete from auth.users where id = t.u('a') returning 1) select count(*) from d$$, '1');
select t.is('A3: every ledger row is byte-for-byte what it was', $$select (md5(string_agg(l::text, '|' order by l.id)) = '$$ || :'ledger_before' || $$')::text from public.ledger_entries l$$, 'true');
select t.is('A3: tournament bets are unchanged', $$select (md5(string_agg(b::text, '|' order by b.id)) = '$$ || :'bets_before' || $$')::text from public.bets b where tournament_id is not null$$, 'true');
select t.is('A3: their settlement is unchanged', $$select (md5(string_agg(s::text, '|' order by s.id)) = '$$ || :'settle_before' || $$')::text from public.settlements s where bet_id = t.b(1)$$, 'true');
select t.is('A3: the profile is an anonymous placeholder', $$select display_name || ':' || avatar_id || ':' || (deleted_at is not null) from public.profiles where id = t.u('a')$$, 'Deleted user:1:true');
select t.is('A3: practice bet, its legs, settlement and share are gone', $$select (select count(*) from public.bets where tournament_id is null) + (select count(*) from public.bet_legs where bet_id = t.b(5)) + (select count(*) from public.settlements where bet_id = t.b(5)) + (select count(*) from public.shares)$$, '0');
select t.is('A3: settings, assistant data, reports by and about A, blocks are gone', $$select (select count(*) from public.profile_settings where user_id = t.u('a')) + (select count(*) from public.assistant_settings where user_id = t.u('a')) + (select count(*) from public.assistant_profiles) + (select count(*) from public.reports) + (select count(*) from public.blocks)$$, '0');
select t.is('A3: both tournaments are still open', $$select count(*) from public.tournaments where status = 'open'$$, '2');
select t.is('A3: running the erasure again changes nothing', $$select public.erase_user(t.u('a')) || ':' || (select count(*) from public.ledger_entries)$$, 'anonymised:9');
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.is('A3: B''s leaderboard keeps the row, as Deleted user, same balance', $$select display_name || ':' || is_deleted || ':' || balance from public.get_leaderboard(t.tn(1)) where user_id = t.u('a')$$, 'Deleted user:true:690.00');
select t.is('A3: B still reads the deleted user''s revealed bets', $$select count(*) from public.bets where user_id = t.u('a')$$, '2');
select t.is('A3: nobody is creator of the tournament any more (open question)', $$select private.is_creator(t.tn(1))::text$$, 'false');
select t.refused('A3: a client cannot run the erasure', $$select public.erase_user(t.u('b'))$$);
reset role;

select 'FAILED: ' || label || ' (' || note || ')' from t.results where not ok order by id;
select 'RESULT: passed ' || count(*) filter (where ok) || ', failed ' || count(*) filter (where not ok) from t.results;
do $$ begin
  if exists (select 1 from t.results where not ok) then raise exception 'some checks failed'; end if;
end $$;
rollback;
