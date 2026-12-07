-- LOCAL TESTING ONLY. 0009: update_tournament, delete_tournament, leave_tournament, list_my_tournaments and re-join.
-- Run after the stub and the migrations. Prints "RESULT: passed N, failed M"; rolls back.
begin;
-- 0010: these checks predate the access gate; turn it off for this run (13_access_gate.sql tests the gate itself).
do $g$ begin if exists (select 1 from information_schema.columns where table_schema = 'public' and table_name = 'app_config' and column_name = 'access_gate_enforced') then update public.app_config set access_gate_enforced = false; end if; end $g$;
update public.app_config set terms_enforced = false;
create schema t;
grant usage on schema t to authenticated, anon, service_role;
create table t.results (id serial, label text, ok boolean, note text);
grant insert, select on t.results to authenticated, anon, service_role;
grant usage on sequence t.results_id_seq to authenticated, anon, service_role;
create function t.u(x text) returns uuid language sql immutable as $$ select ('00000000-0000-0000-0000-00000000000' || x)::uuid $$;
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
create function t.err(label text, stmt text, code text) returns void language plpgsql as $$
begin
  begin execute stmt;
  exception when others then
    insert into t.results (label, ok, note) values (label, sqlerrm = code, 'raised ' || sqlerrm || ', want ' || code); return;
  end;
  insert into t.results (label, ok, note) values (label, false, 'no error, want ' || code);
end $$;
create function t.refused(label text, stmt text) returns void language plpgsql as $$
begin
  begin execute stmt;
  exception when others then
    insert into t.results (label, ok, note) values (label, true, 'refused: ' || sqlerrm); return;
  end;
  insert into t.results (label, ok, note) values (label, false, 'statement ran');
end $$;
grant execute on all functions in schema t to authenticated, anon, service_role;

insert into auth.users (id) values (t.u('a')), (t.u('b')), (t.u('c'));
insert into public.competitions (name) values ('League One'), ('League Two'), ('League Three');
create table t.c as select array_agg(id order by id) ids from public.competitions where name like 'League %';
grant select on t.c to authenticated;
create table t.tid (id uuid);
grant select, insert on t.tid to authenticated;

-- ==== a creates a tournament (rules editable while no bets) ======================================================
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
insert into t.tid select ((public.create_tournament(gen_random_uuid(), 'One K', now(), now() + interval '30 days',
  (select ids[1:1] from t.c), 1000, '{match_result,double_chance}'))->>'id')::uuid;
select t.is('list shows it with has_bets false',
  $$select (x->>'name') || ':' || (x->>'has_bets') from public.list_my_tournaments() x$$, 'One K:false');
select t.is('creator edits name, competitions, balance, markets, odds cap, prizes before any bet',
  $$select (r->>'name') || ':' || (r->>'starting_balance') || ':' || jsonb_array_length(r->'competition_ids') || ':' || (r->>'rules_locked')
    from (select public.update_tournament((select id from t.tid), '10K Cup', now(), now() + interval '40 days', (select ids[1:2] from t.c), 10000,
          '{match_result,btts}', '{"type":"none"}', 300, '[{"final_rank":1,"title":"Gold"}]') r) x$$, '10K Cup:10000.00:2:false');
select t.is('the new starting balance reaches the creator as one adjustment row',
  $$select sum(amount)::text || ':' || count(*) filter (where entry_type = 'balance_adjustment') from public.ledger_entries where tournament_id = (select id from t.tid)$$,
  '10000.00:1');
select t.is('prize was replaced', $$select string_agg(title, ',') from public.tournament_prizes where tournament_id = (select id from t.tid)$$, 'Gold');
select t.err('validation as create: name too short',
  $$select public.update_tournament((select id from t.tid), 'X', now(), now() + interval '40 days', (select ids[1:2] from t.c), 10000, '{match_result}')$$, 'INVALID_REQUEST');
reset role;

-- rules stay frozen outside update_tournament (even for the server role)
select t.refused('a direct rule change is still refused', $$update public.tournaments set odds_cap = 2 where id = (select id from t.tid)$$);
select t.refused('a direct competition change is still refused', $$delete from public.tournament_competitions where tournament_id = (select id from t.tid)$$);

-- b joins; then a bet exists
insert into public.invites (tournament_id, code, created_by) select id, 'ABCDEFGH', t.u('a') from t.tid;
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.is('b joins with the new balance', $$select public.join_tournament('ABCDEFGH')->>'balance'$$, '10000.00');
select t.err('b is not the creator: no edit', $$select public.update_tournament((select id from t.tid), 'Mine', now(), now() + interval '40 days', (select ids[1:2] from t.c), 10000, '{match_result,btts}')$$, 'NOT_CREATOR');
select t.err('b is not the creator: no delete', $$select public.delete_tournament((select id from t.tid))$$, 'NOT_CREATOR');
reset role;
insert into public.bets (id, user_id, tournament_id, client_request_id, stake, odds_at_placement, status)
  select '30000000-0000-0000-0000-000000000001', t.u('b'), id, gen_random_uuid(), 10, 2, 'pending' from t.tid;

set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.is('list says has_bets true now', $$select x->>'has_bets' from public.list_my_tournaments() x$$, 'true');
select t.is('with a bet: the name and a later end still change',
  $$select (r->>'name') || ':' || (r->>'rules_locked') from (select public.update_tournament((select id from t.tid), 'Big Cup',
     (select starts_at from public.tournaments where id = (select id from t.tid)), (select ends_at + interval '5 days' from public.tournaments where id = (select id from t.tid)),
     (select ids[1:2] from t.c), 10000, '{match_result,btts}', '{"type":"none"}', 300, '[{"final_rank":1,"title":"Gold"}]') r) x$$, 'Big Cup:true');
select t.err('with a bet: competitions are locked',
  $$select public.update_tournament((select id from t.tid), 'Big Cup', (select starts_at from public.tournaments where id = (select id from t.tid)),
     (select ends_at from public.tournaments where id = (select id from t.tid)), (select ids[1:3] from t.c), 10000, '{match_result,btts}', '{"type":"none"}', 300, '[{"final_rank":1,"title":"Gold"}]')$$, 'RULES_LOCKED');
select t.err('with a bet: the balance is locked',
  $$select public.update_tournament((select id from t.tid), 'Big Cup', (select starts_at from public.tournaments where id = (select id from t.tid)),
     (select ends_at from public.tournaments where id = (select id from t.tid)), (select ids[1:2] from t.c), 5, '{match_result,btts}', '{"type":"none"}', 300, '[{"final_rank":1,"title":"Gold"}]')$$, 'RULES_LOCKED');
select t.err('with a bet: an earlier end is locked',
  $$select public.update_tournament((select id from t.tid), 'Big Cup', (select starts_at from public.tournaments where id = (select id from t.tid)),
     (select ends_at - interval '1 day' from public.tournaments where id = (select id from t.tid)), (select ids[1:2] from t.c), 10000, '{match_result,btts}', '{"type":"none"}', 300, '[{"final_rank":1,"title":"Gold"}]')$$, 'RULES_LOCKED');
select t.err('delete refused while a bet is open', $$select public.delete_tournament((select id from t.tid))$$, 'PENDING_BETS');
select t.err('the creator cannot leave', $$select public.leave_tournament((select id from t.tid))$$, 'CREATOR_CANNOT_LEAVE');
reset role;

set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.err('b cannot leave with an open bet', $$select public.leave_tournament((select id from t.tid))$$, 'PENDING_BETS');
reset role;
update public.bets set status = 'lost', settled_at = now() where id = '30000000-0000-0000-0000-000000000001';

set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.err('delete refused once another member has bet', $$select public.delete_tournament((select id from t.tid))$$, 'OTHERS_HAVE_BETS');
reset role;

set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.is('b leaves once the bet is settled', $$select public.leave_tournament((select id from t.tid))->>'left'$$, 'true');
select t.is('...and no longer lists it', $$select count(*) from public.list_my_tournaments()$$, '0');
select t.is('...the bet is kept', $$select count(*) from public.bets where id = '30000000-0000-0000-0000-000000000001'$$, '1');
select t.is('joining again brings it back', $$select public.join_tournament('ABCDEFGH')->>'already_member'$$, 'true');
select t.is('...listed again', $$select count(*) from public.list_my_tournaments()$$, '1');
reset role;

-- ==== the One K case: creator alone, own bets settled -> delete works =============================================
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000c';
create temp table t_solo on commit drop as select (public.create_tournament(gen_random_uuid(), 'Solo', now(), now() + interval '10 days',
  (select ids[1:1] from t.c), 1000, '{match_result}'))->>'id' as id;
reset role;
insert into public.bets (id, user_id, tournament_id, client_request_id, stake, odds_at_placement, status, settled_at)
  select '30000000-0000-0000-0000-000000000002', t.u('c'), id::uuid, gen_random_uuid(), 5, 2, 'lost', now() from t_solo;
insert into public.invites (tournament_id, code, created_by) select id::uuid, 'JKLMNPQR', t.u('c') from t_solo;
grant select on t_solo to authenticated;
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000c';
select t.is('the creator alone with settled bets deletes it', $$select public.delete_tournament((select id::uuid from t_solo))->>'deleted'$$, 'true');
select t.is('...it leaves the list', $$select count(*) from public.list_my_tournaments()$$, '0');
select t.err('...a second delete answers NOT_FOUND', $$select public.delete_tournament((select id::uuid from t_solo))$$, 'NOT_FOUND');
select t.err('...it cannot be edited', $$select public.update_tournament((select id::uuid from t_solo), 'Solo', now(), now() + interval '10 days', (select ids[1:1] from t.c), 1000, '{match_result}')$$, 'NOT_FOUND');
reset role;
select t.is('...closed, codes revoked, bet and ledger kept',
  $$select t.status || ':' || (select count(*) from public.invites i where i.tournament_id = t.id and i.revoked_at is null)
     || ':' || (select count(*) from public.bets b where b.tournament_id = t.id) || ':' || (select count(*) from public.ledger_entries l where l.tournament_id = t.id)
    from public.tournaments t where t.id = (select id::uuid from t_solo)$$, 'closed:0:1:1');
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.err('a code of a deleted tournament looks like a wrong one', $$select public.join_tournament('JKLMNPQR')$$, 'INVITE_NOT_FOUND');
reset role;
set local role anon;
select t.refused('anon cannot delete', $$select public.delete_tournament((select id::uuid from t_solo))$$);
reset role;

select 'FAILED: ' || label || ' (' || note || ')' from t.results where not ok order by id;
select 'RESULT: passed ' || count(*) filter (where ok) || ', failed ' || count(*) filter (where not ok) from t.results;
do $$ begin if exists (select 1 from t.results where not ok) then raise exception 'some checks failed'; end if; end $$;
rollback;
