-- LOCAL TESTING ONLY. Migration 0003: accept_terms, create_tournament, create_invite / revoke_invite / get_invite, preview_invite, correct_bet,
-- the terms switch. Callers are real roles (SET ROLE authenticated / service_role). Load 0001, 0002 and 0003 first.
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


insert into auth.users (id) values (t.u('a')), (t.u('b')), (t.u('c')), (t.u('d'));
insert into public.competitions (name) values ('League One'), ('League Two');
create function t.cids() returns int[] language sql stable as $$ select array_agg(id order by id) from public.competitions $$;
grant execute on function t.cids() to authenticated, service_role;
create function t.mk(req text, name text default 'Winter Cup') returns jsonb language sql stable as $$
  select public.create_tournament(req::uuid, name, now() + interval '1 hour', now() + interval '30 days', t.cids(), 100, array['match_result','btts'],
    '{"type":"none"}', 500, '[{"final_rank":1,"title":"Golden Boot"}]') $$;
grant execute on function t.mk(text, text) to authenticated, service_role;

-- ---- accept_terms
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.err('accept_terms: age not confirmed', $$select public.accept_terms(false, '1')$$, 'AGE_NOT_CONFIRMED');
select t.err('accept_terms: wrong version', $$select public.accept_terms(true, '9')$$, 'TERMS_VERSION_MISMATCH');
select t.is('accept_terms: records age and terms, version 1', $$select (r->>'terms_version') || ':' || (r->>'age_confirmed_at' is not null) || ':' || (r->>'terms_accepted_at' is not null) from (select public.accept_terms(true, '1') r offset 0) x$$, '1:true:true');
create temp table first_ts as select age_confirmed_at a, terms_accepted_at b from public.profile_settings;
select t.is('accept_terms: a repeat keeps the first timestamps (once)', $$select (select (age_confirmed_at = a and terms_accepted_at = b)::text from public.profile_settings, first_ts) from (select public.accept_terms(true, '1')) x$$, 'true');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
set local role anon;
select t.refused('anon cannot accept terms', $$select public.accept_terms(true, '1')$$);
reset role;

-- ---- the terms switch works when off, and when on (0006 made on the default: switched off explicitly here)
update public.app_config set terms_enforced = false;
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.is('terms switch off (set explicitly): B (no terms accepted) can create a tournament', $$select (t.mk('40000000-0000-0000-0000-0000000000b1', 'B cup')->>'name')$$, 'B cup');
reset role;
update public.app_config set terms_enforced = true;
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000c';
select t.err('terms switch on: create_tournament refused until accepted', $$select t.mk('40000000-0000-0000-0000-0000000000c1')$$, 'TERMS_REQUIRED');
select t.err('terms switch on: create_invite refused', $$select public.create_invite(gen_random_uuid())$$, 'TERMS_REQUIRED');
select t.err('terms switch on: join_tournament refused', $$select public.join_tournament('AAAAAAA2')$$, 'TERMS_REQUIRED');
select t.err('terms switch on: place_bet refused', $$select public.place_bet(gen_random_uuid(), null, '[]', null, 1)$$, 'TERMS_REQUIRED');
select t.is('...after accept_terms, create works', $$select public.accept_terms(true, '1') is not null and (t.mk('40000000-0000-0000-0000-0000000000c1', 'C cup')->>'name') = 'C cup'$$, 'true');
reset role;
update public.app_config set terms_enforced = false;

-- ---- create_tournament
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.is('create: returns the tournament with creator, rules, prizes, one member',
  $$select (r->>'name') || ':' || (r->>'status') || ':' || (r->>'member_count') || ':' || (r->>'odds_cap') || ':' || (r->'prizes'->0->>'title') || ':' || (r->>'replayed') || ':' || (r->>'creator_id' = t.u('a')::text) from (select t.mk('40000000-0000-0000-0000-0000000000a1') r offset 0) x$$, 'Winter Cup:open:1:500.0000:Golden Boot:false:true');
select t.is('create: the creator is a member with role creator and the starting balance in the ledger', $$select (select role::text from public.tournament_members where user_id = t.u('a')) || ':' || (select sum(amount) from public.ledger_entries where user_id = t.u('a'))$$, 'creator:100.00');
select t.is('create: competitions and prizes are stored', $$select (select count(*) from public.tournament_competitions) || ':' || (select count(*) from public.tournament_prizes)$$, '2:1');
select t.is('create: a retry with the same client_request_id returns the same tournament, writes nothing', $$select (r->>'replayed') || ':' || (select count(*) from public.tournaments where creator_id = t.u('a')) || ':' || (select count(*) from public.ledger_entries where user_id = t.u('a')) from (select t.mk('40000000-0000-0000-0000-0000000000a1') r offset 0) x$$, 'true:1:1');
select t.is('create: staking rule min share until threshold', $$select (r->'staking_rule'->>'type') || ':' || (r->'staking_rule'->>'min_stake_share') from (select public.create_tournament('40000000-0000-0000-0000-0000000000a2', 'Staked', now(), now() + interval '10 days', t.cids(), 1000, array['match_result'], '{"type":"min_share_until_threshold","min_stake_share":0.5,"stake_threshold":2000}', 10, '[]') r offset 0) x$$, 'min_share_until_threshold:0.5000');
select t.err('create: name too short', $$select t.mk('40000000-0000-0000-0000-0000000000a3', 'ab')$$, 'INVALID_REQUEST');
select t.err('create: end before start', $$select public.create_tournament(gen_random_uuid(), 'Bad dates', now() + interval '2 days', now() + interval '1 day', t.cids(), 100, array['btts'])$$, 'INVALID_REQUEST');
select t.err('create: start more than a day in the past', $$select public.create_tournament(gen_random_uuid(), 'Past start', now() - interval '3 days', now() + interval '1 day', t.cids(), 100, array['btts'])$$, 'INVALID_REQUEST');
select t.err('create: longer than 366 days', $$select public.create_tournament(gen_random_uuid(), 'Too long', now(), now() + interval '400 days', t.cids(), 100, array['btts'])$$, 'INVALID_REQUEST');
select t.err('create: no competition', $$select public.create_tournament(gen_random_uuid(), 'No comps', now(), now() + interval '9 days', '{}', 100, array['btts'])$$, 'INVALID_REQUEST');
select t.err('create: unknown competition', $$select public.create_tournament(gen_random_uuid(), 'Bad comp', now(), now() + interval '9 days', array[99999], 100, array['btts'])$$, 'INVALID_REQUEST');
select t.err('create: starting balance zero', $$select public.create_tournament(gen_random_uuid(), 'Zero bal', now(), now() + interval '9 days', t.cids(), 0, array['btts'])$$, 'INVALID_REQUEST');
select t.err('create: starting balance with three decimals', $$select public.create_tournament(gen_random_uuid(), 'Dec bal', now(), now() + interval '9 days', t.cids(), 10.123, array['btts'])$$, 'INVALID_REQUEST');
select t.err('create: no market', $$select public.create_tournament(gen_random_uuid(), 'No market', now(), now() + interval '9 days', t.cids(), 100, '{}')$$, 'INVALID_REQUEST');
select t.err('create: a market that does not exist', $$select public.create_tournament(gen_random_uuid(), 'Bad market', now(), now() + interval '9 days', t.cids(), 100, array['corners'])$$, 'INVALID_REQUEST');
select t.err('create: staking share above 1', $$select public.create_tournament(gen_random_uuid(), 'Bad share', now(), now() + interval '9 days', t.cids(), 100, array['btts'], '{"type":"min_share_until_threshold","min_stake_share":1.5,"stake_threshold":10}')$$, 'INVALID_REQUEST');
select t.err('create: unknown staking type', $$select public.create_tournament(gen_random_uuid(), 'Bad rule', now(), now() + interval '9 days', t.cids(), 100, array['btts'], '{"type":"x"}')$$, 'INVALID_REQUEST');
select t.err('create: odds cap 1', $$select public.create_tournament(gen_random_uuid(), 'Bad cap', now(), now() + interval '9 days', t.cids(), 100, array['btts'], '{"type":"none"}', 1)$$, 'INVALID_REQUEST');
select t.err('create: duplicate prize rank', $$select public.create_tournament(gen_random_uuid(), 'Bad prizes', now(), now() + interval '9 days', t.cids(), 100, array['btts'], '{"type":"none"}', 500, '[{"final_rank":1,"title":"A"},{"final_rank":1,"title":"B"}]')$$, 'INVALID_REQUEST');
select t.err('create: prize title longer than 40', $$select public.create_tournament(gen_random_uuid(), 'Bad title', now(), now() + interval '9 days', t.cids(), 100, array['btts'], '{"type":"none"}', 500, jsonb_build_array(jsonb_build_object('final_rank', 1, 'title', repeat('x', 41))))$$, 'INVALID_REQUEST');
select t.is('create: no tournament was written by the refused calls', $$select count(*) from public.tournaments where creator_id = t.u('a')$$, '2');
select t.refused('create: a client cannot update a tournament', $$update public.tournaments set odds_cap = 2$$);
select t.is('create: 5 open tournaments is the limit (3 more, then refused)', $$select count(r) from (select t.mk(('40000000-0000-0000-0000-0000000000a' || i)::text, 'Cup ' || i) r from generate_series(4, 6) i offset 0) x$$, '3');
select t.err('create: the sixth open tournament', $$select t.mk('40000000-0000-0000-0000-0000000000a7', 'Cup seven')$$, 'TOO_MANY_TOURNAMENTS');
reset role;
update public.tournaments set status = 'closed' where name in ('Cup 4', 'Cup 5', 'Cup 6');   -- frees the five-open limit for later checks

-- ---- invites
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
create temp table main_t as select id from public.tournaments where name = 'Winter Cup';
select t.is('create_invite: code is 8 characters from the allowed alphabet, with a link', $$select (i->>'code' ~ '^[A-HJ-NP-Z2-9]{8}$')::text || ':' || (i->>'link' = 'betanalyst://join/' || (i->>'code')) from (select public.create_invite((select id from main_t))->'invite' i offset 0) x$$, 'true:true');
reset role;
select t.is('code generator: 500 codes, all valid, no duplicate (40 bits)', $$select count(distinct c) || ':' || bool_and(c ~ '^[A-HJ-NP-Z2-9]{8}$') from (select private.new_invite_code() c from generate_series(1, 500)) q$$, '500:true');
select t.is('code generator: every position uses many symbols (not a fixed alphabet slice)', $$select (count(distinct substr(c, p, 1)) >= 20)::text from (select private.new_invite_code() c from generate_series(1, 400)) q cross join generate_series(1, 8) p group by p order by 1 limit 1$$, 'true');
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.is('get_invite: a member reads the newest usable code', $$select (public.get_invite((select id from main_t))->'invite'->>'code') ~ '^[A-HJ-NP-Z2-9]{8}$'$$, 'true');
select t.is('create_invite with expiry and use limit', $$select (i->>'max_uses') || ':' || ((i->>'expires_at') is not null) from (select public.create_invite((select id from main_t), now() + interval '1 day', 3)->'invite' i offset 0) x$$, '3:true');
select t.err('create_invite: expiry in the past', $$select public.create_invite((select id from main_t), now() - interval '1 minute')$$, 'INVALID_REQUEST');
select t.err('create_invite: use limit 0', $$select public.create_invite((select id from main_t), null, 0)$$, 'INVALID_REQUEST');
select public.create_invite((select id from main_t), null, null, true) is not null as made \g /dev/null
select t.is('create_invite "New code": the older codes stop working', $$select count(*) from public.invites where tournament_id = (select id from main_t) and revoked_at is null$$, '1');
select t.is('...and get_invite returns the new one', $$select (public.get_invite((select id from main_t))->'invite'->>'created_at') is not null$$, 'true');
create temp table inv_code as select (public.get_invite((select id from main_t))->'invite'->>'code') code, (public.get_invite((select id from main_t))->'invite'->>'id')::uuid id;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.err('create_invite: a non-member gets NOT_FOUND', $$select public.create_invite((select id from main_t))$$, 'NOT_FOUND');
select t.err('get_invite: a non-member gets NOT_FOUND', $$select public.get_invite((select id from main_t))$$, 'NOT_FOUND');
select t.err('revoke_invite: a non-member gets NOT_FOUND', $$select public.revoke_invite((select id from inv_code))$$, 'NOT_FOUND');
select t.is('...a non-member reads no invite rows', $$select count(*) from public.invites$$, '0');

-- ---- preview_invite and join by the same code
select t.is('preview: shows name, creator name, dates, member count, rules, without joining',
  $$select (r->'tournament'->>'name') || ':' || (r->>'creator_display_name' is not null) || ':' || (r->'tournament'->>'member_count') || ':' || (r->>'already_member') || ':' || (r->'tournament'->'prizes'->0->>'title') || ':' || jsonb_array_length(r->'tournament'->'competitions') from (select public.preview_invite((select code from inv_code)) r) x$$, 'Winter Cup:true:1:false:Golden Boot:2');
select t.is('preview: lower case and spaces are ignored', $$select (public.preview_invite(' ' || lower(substr((select code from inv_code), 1, 4)) || ' ' || substr((select code from inv_code), 5))->'tournament'->>'name')$$, 'Winter Cup');
select t.is('preview wrote nothing: B is still not a member', $$select count(*) from public.tournament_members where user_id = t.u('b') and tournament_id = (select id from main_t)$$, '0');
select t.err('preview: a wrong code', $$select public.preview_invite('ZZZZZZZZ')$$, 'INVITE_NOT_FOUND');
select t.err('preview: null code', $$select public.preview_invite(null)$$, 'INVITE_NOT_FOUND');
select t.is('join with the previewed code', $$select (public.join_tournament((select code from inv_code))->>'balance')$$, '100.00');
select t.is('preview as a member says already_member', $$select (public.preview_invite((select code from inv_code))->>'already_member')$$, 'true');
select t.is('get_invite works for a plain member (they can share the code)', $$select (public.get_invite((select id from main_t))->'invite'->>'code') = (select code from inv_code)$$, 'true');
select t.err('...but a plain member cannot create invites', $$select public.create_invite((select id from main_t))$$, 'NOT_CREATOR');
select t.err('...or revoke them', $$select public.revoke_invite((select id from inv_code))$$, 'NOT_CREATOR');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.is('revoke_invite: the creator revokes; a repeat keeps the time', $$select (public.revoke_invite((select id from inv_code))->>'revoked_at') = (public.revoke_invite((select id from inv_code))->>'revoked_at')$$, 'true');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000c';
select t.err('preview: a revoked code looks like a wrong one', $$select public.preview_invite((select code from inv_code))$$, 'INVITE_NOT_FOUND');
select t.err('join: a revoked code too', $$select public.join_tournament((select code from inv_code))$$, 'INVITE_NOT_FOUND');
reset role;
-- expired, used up, closed, ended, full, blocked, creator deleted
insert into public.invites (tournament_id, code, created_by, expires_at) select id, 'AAAAAAA2', t.u('a'), now() - interval '1 minute' from main_t;
insert into public.invites (tournament_id, code, created_by, max_uses, use_count) select id, 'AAAAAAA3', t.u('a'), 1, 1 from main_t;
insert into public.invites (tournament_id, code, created_by) select id, 'AAAAAAA4', t.u('a') from main_t;
insert into public.blocks (blocker_id, blocked_id) values (t.u('a'), t.u('c'));
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000c';
select t.err('preview: expired code', $$select public.preview_invite('AAAAAAA2')$$, 'INVITE_NOT_FOUND');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000d';
select t.err('preview: used-up code', $$select public.preview_invite('AAAAAAA3')$$, 'INVITE_USED_UP');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000c';
select t.err('preview: creator blocked the caller looks like a wrong code', $$select public.preview_invite('AAAAAAA4')$$, 'INVITE_NOT_FOUND');
select t.err('join: the same block rule', $$select public.join_tournament('AAAAAAA4')$$, 'INVITE_NOT_FOUND');
reset role;
delete from public.blocks;
update public.tournaments set status = 'closed' where id = (select id from main_t);
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000c';
select t.err('preview: closed tournament', $$select public.preview_invite('AAAAAAA4')$$, 'TOURNAMENT_CLOSED');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.err('create_invite: closed tournament', $$select public.create_invite((select id from main_t))$$, 'TOURNAMENT_CLOSED');
reset role;
update public.tournaments set status = 'open' where id = (select id from main_t);
select public.erase_user(t.u('a')) \g /dev/null
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000c';
select t.err('preview: creator deleted their account looks like a wrong code', $$select public.preview_invite('AAAAAAA4')$$, 'INVITE_NOT_FOUND');
reset role;

-- ---- correct_bet (T7), as the creator D, with bets settled by the server
insert into public.competitions (name) values ('Cup League');
insert into public.teams (name) values ('Home FC'), ('Away FC');
insert into public.fixtures (competition_id, home_team_id, away_team_id, kickoff_at, status, home_goals, away_goals, started_at)
  select (select min(id) from public.competitions), (select min(id) from public.teams), (select max(id) from public.teams), now() - interval '3 hours', 'finished', 1, 0, now() - interval '3 hours';
insert into public.tournaments (id, creator_id, name, starts_at, ends_at, starting_balance, allowed_markets) values
  (t.tn(2), t.u('d'), 'Corrections', now() - interval '3 days', now() + interval '30 days', 1000, '{match_result}');
insert into public.tournament_members (tournament_id, user_id, role) values (t.tn(2), t.u('d'), 'creator'), (t.tn(2), t.u('b'), 'member');
insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, idempotency_key) values (t.tn(2), t.u('d'), 'starting_balance', 1000, 'sd'), (t.tn(2), t.u('b'), 'starting_balance', 1000, 'sb');
insert into public.bets (id, user_id, tournament_id, client_request_id, stake, odds_at_placement, status, settled_odds, payout, settled_at)
  select b.id, b.u, t.tn(2), gen_random_uuid(), 100, 2.0, b.st::public.bet_status, 2.0, b.pay, now() from (values
    ('20000000-0000-0000-0000-000000000001'::uuid, t.u('b'), 'won', 200), ('20000000-0000-0000-0000-000000000002'::uuid, t.u('b'), 'lost', 0),
    ('20000000-0000-0000-0000-000000000003'::uuid, t.u('b'), 'pending', null), ('20000000-0000-0000-0000-000000000004'::uuid, t.u('d'), 'lost', 0)) b(id, u, st, pay);
insert into public.bet_legs (bet_id, leg_no, fixture_id, fixture_label, kickoff_at_placement, market, selection, price_group, pricing_source, odds_at_placement, result)
  select b, 1, (select max(id) from public.fixtures), 'x', now() - interval '3 hours', 'match_result', '1', 1, 'bookmaker', 2.0, case when b::text like '%3' then 'pending'::public.leg_result else 'won'::public.leg_result end
  from (values ('20000000-0000-0000-0000-000000000001'::uuid), ('20000000-0000-0000-0000-000000000002'::uuid), ('20000000-0000-0000-0000-000000000003'::uuid), ('20000000-0000-0000-0000-000000000004'::uuid)) v(b);
insert into public.settlements (bet_id, version, trigger, outcome, final_odds, payout, leg_results)
  select id, 1, 'auto', status, 2.0, payout, '[]' from public.bets where tournament_id = t.tn(2) and status in ('won', 'lost');
insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, bet_id, idempotency_key)
  select tournament_id, user_id, 'stake', -100, id, 'stake:' || id from public.bets where tournament_id = t.tn(2);
insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, bet_id, settlement_id, idempotency_key)
  select b.tournament_id, b.user_id, 'payout', 200, b.id, s.id, 'payout:' || s.id from public.bets b join public.settlements s on s.bet_id = b.id where b.id = '20000000-0000-0000-0000-000000000001';
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.err('correct_bet: a plain member is not the creator', $$select public.correct_bet('20000000-0000-0000-0000-000000000001', 'void_bet', 'wrong score')$$, 'NOT_CREATOR');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000c';
select t.err('correct_bet: a non-member gets NOT_FOUND', $$select public.correct_bet('20000000-0000-0000-0000-000000000001', 'void_bet', 'wrong score')$$, 'NOT_FOUND');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000d';
select t.err('correct_bet: unknown action', $$select public.correct_bet('20000000-0000-0000-0000-000000000001', 'resettle', 'wrong score')$$, 'INVALID_REQUEST');
select t.err('correct_bet: reason too short', $$select public.correct_bet('20000000-0000-0000-0000-000000000001', 'void_bet', 'x')$$, 'INVALID_REQUEST');
select t.err('correct_bet: a pending bet cannot be corrected', $$select public.correct_bet('20000000-0000-0000-0000-000000000003', 'void_bet', 'not settled yet')$$, 'NOT_CORRECTABLE');
select t.is('correct_bet: void a won bet: balance effect = stake - payout = -100', $$select (r->>'balance_change') || ':' || (r->>'new_status') || ':' || (r->>'already_corrected') from (select public.correct_bet('20000000-0000-0000-0000-000000000001', 'void_bet', 'Result was entered for the wrong match') r) x$$, '-100.00:void:false');
reset role;
select t.is('...B''s balance is now 1000 (stake 100 back, payout 200 removed)', $$select sum(amount) from public.ledger_entries where user_id = t.u('b') and tournament_id = t.tn(2) and bet_id in ('20000000-0000-0000-0000-000000000001') or (user_id = t.u('b') and entry_type = 'starting_balance' and tournament_id = t.tn(2))$$, '1000.00');
select t.is('...the bet is void with payout = stake, a version-2 correction settlement exists', $$select (select status || ':' || payout from public.bets where id = '20000000-0000-0000-0000-000000000001') || ':' || (select max(version) || ':' || (array_agg(trigger::text order by version desc))[1] from public.settlements where bet_id = '20000000-0000-0000-0000-000000000001')$$, 'void:100.00:2:correction');
select t.is('...one corrections row with actor and reason', $$select actor_id = t.u('d') and reason like 'Result%' and balance_change = -100 from public.corrections$$, 'true');
select t.refused('...the corrections log cannot be edited', $$update public.corrections set reason = 'changed'$$);
select t.refused('...or the new settlement', $$update public.settlements set payout = 0 where version = 2$$);
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000d';
select t.is('correct_bet: repeating reports the first correction and writes nothing', $$select (r->>'already_corrected') || ':' || (select count(*) from public.corrections) from (select public.correct_bet('20000000-0000-0000-0000-000000000001', 'void_bet', 'again please') r) x$$, 'true:1');
select t.is('correct_bet: void a lost bet: stake comes back (+100)', $$select (public.correct_bet('20000000-0000-0000-0000-000000000002', 'void_bet', 'Match was abandoned')->>'balance_change')$$, '100.00');
select t.is('correct_bet: the creator may correct their own bet (logged like any other)', $$select (public.correct_bet('20000000-0000-0000-0000-000000000004', 'void_bet', 'Own bet, wrong result')->>'balance_change')$$, '100.00');
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.is('every member reads the corrections log (bets they may see: settled, so started)', $$select count(*) from public.corrections$$, '3');
select t.refused('a client cannot write corrections', $$insert into public.corrections (tournament_id, bet_id, action, reason) values (t.tn(2), '20000000-0000-0000-0000-000000000001', 'void_bet', 'abc')$$);
reset role;
update public.tournaments set status = 'closed' where id = t.tn(2);
insert into public.bets (id, user_id, tournament_id, client_request_id, stake, odds_at_placement, status, settled_odds, payout, settled_at) values ('20000000-0000-0000-0000-000000000005', t.u('b'), t.tn(2), gen_random_uuid(), 10, 2, 'lost', 2, 0, now());
insert into public.bet_legs (bet_id, leg_no, fixture_id, fixture_label, kickoff_at_placement, market, selection, price_group, pricing_source, odds_at_placement, result)
  select '20000000-0000-0000-0000-000000000005', 1, max(id), 'x', now() - interval '3 hours', 'match_result', '1', 1, 'bookmaker', 2.0, 'lost' from public.fixtures;
insert into public.settlements (bet_id, version, trigger, outcome, final_odds, payout, leg_results) values ('20000000-0000-0000-0000-000000000005', 1, 'auto', 'lost', 2, 0, '[]');
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000d';
select t.err('correct_bet: not after the tournament is closed (final balances are frozen)', $$select public.correct_bet('20000000-0000-0000-0000-000000000005', 'void_bet', 'too late now')$$, 'TOURNAMENT_CLOSED');
reset role;

-- ---- service_role and anon cannot use the client functions as users; private stays closed
set local role anon;
select t.refused('anon cannot create a tournament', $$select t.mk('40000000-0000-0000-0000-0000000000e1')$$);
select t.refused('anon cannot preview', $$select public.preview_invite('AAAAAAA4')$$);
reset role;
set local role service_role;
set local request.jwt.claim.sub = '';
select t.err('service_role has no user: create_tournament answers NOT_SIGNED_IN', $$select t.mk('40000000-0000-0000-0000-0000000000e2')$$, 'NOT_SIGNED_IN');
reset role;
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.refused('authenticated cannot call private.require_terms', $$select private.require_terms(t.u('b'))$$);
select t.refused('authenticated cannot call private.new_invite_code', $$select private.new_invite_code()$$);
select t.refused('authenticated cannot call private.tournament_json', $$select private.tournament_json(t.tn(2))$$);
reset role;
select t.is('private: exactly ten functions executable by authenticated (nine helpers + 0010 is_approved), none by anon or service_role',
  $$select (select count(*) from pg_proc p join pg_namespace n on n.oid = p.pronamespace where n.nspname = 'private' and has_function_privilege('authenticated', p.oid, 'EXECUTE'))
    || ':' || (select count(*) from pg_proc p join pg_namespace n on n.oid = p.pronamespace where n.nspname = 'private' and (has_function_privilege('anon', p.oid, 'EXECUTE') or has_function_privilege('service_role', p.oid, 'EXECUTE')))$$, '10:0');
select t.is('service_role still has no USAGE on schema private', $$select has_schema_privilege('service_role', 'private', 'USAGE')::text$$, 'false');

select 'FAILED: ' || label || ' (' || note || ')' from t.results where not ok order by id;
select 'RESULT: passed ' || count(*) filter (where ok) || ', failed ' || count(*) filter (where not ok) from t.results;
do $$ begin if exists (select 1 from t.results where not ok) then raise exception 'some checks failed'; end if; end $$;
rollback;
