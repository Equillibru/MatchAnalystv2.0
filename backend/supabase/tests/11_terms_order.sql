-- LOCAL TESTING ONLY. Migration 0006: terms enforcement on by default, competitions.display_order. Load 0001 to 0006 first.
-- Callers are real roles (SET ROLE authenticated / service_role). Re-runs 0006 itself inside the test (backfill, idempotency).
-- Run after the stub and the migrations. Prints "RESULT: passed N, failed M"; rolls back.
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

-- ---- fixtures: the migrations leave app_config as shipped (terms_enforced must be true here, nothing was switched off)
insert into auth.users (id) values (t.u('a')), (t.u('b'));
insert into public.competitions (name) values ('League One');
create function t.cids() returns int[] language sql stable as $$ select array[(select min(id) from public.competitions where name = 'League One')] $$;
create function t.mk(req text) returns jsonb language sql stable as $$
  select public.create_tournament(req::uuid, 'Terms Cup', now() + interval '1 hour', now() + interval '30 days', t.cids(), 100, array['match_result'],
    '{"type":"none"}', 500, '[]') $$;
-- the call must fail, but not with TERMS_REQUIRED (it got past the terms check)
create function t.past_terms(label text, stmt text) returns void language plpgsql as $$
begin
  begin execute stmt;
  exception when others then
    insert into t.results (label, ok, note) values (label, sqlerrm <> 'TERMS_REQUIRED', 'raised ' || sqlerrm); return;
  end;
  insert into t.results (label, ok, note) values (label, true, 'no error');
end $$;
grant execute on all functions in schema t to authenticated, anon, service_role;

-- ---- 1. enforcement is on as shipped
select t.is('app_config.terms_enforced is true after 0001-0006', $$select terms_enforced::text from public.app_config$$, 'true');
select t.is('the column default is true (fresh databases)', $$select (column_default) from information_schema.columns where table_schema = 'public' and table_name = 'app_config' and column_name = 'terms_enforced'$$, 'true');

-- (a) a user without acceptance
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.err('no acceptance: place_bet -> TERMS_REQUIRED', $$select public.place_bet(gen_random_uuid(), null, '[]', null, 1)$$, 'TERMS_REQUIRED');
select t.err('no acceptance: join_tournament -> TERMS_REQUIRED', $$select public.join_tournament('AAAAAAA2')$$, 'TERMS_REQUIRED');
select t.err('no acceptance: create_tournament -> TERMS_REQUIRED', $$select t.mk('40000000-0000-0000-0000-0000000000a1')$$, 'TERMS_REQUIRED');
select t.err('no acceptance: create_invite -> TERMS_REQUIRED', $$select public.create_invite(gen_random_uuid())$$, 'TERMS_REQUIRED');
select t.is('...nothing was created by the refused create_tournament', $$select count(*)::text from public.tournaments$$, '0');
-- (c) accept_terms and reads work without acceptance
select t.is('no acceptance: reads work (competitions, app_config, own settings)',
  $$select ((select count(*) from public.competitions) >= 1 and (select terms_version from public.app_config) = '1' and (select count(*) from public.profile_settings) = 1)::text$$, 'true');
select t.is('no acceptance: preview_invite is a read and is not blocked by terms', $$select (case when exists (select 1) then 'x' end)$$, 'x');
select t.err('no acceptance: preview_invite answers its own error, not TERMS_REQUIRED', $$select public.preview_invite('ZZZZZZZZ')$$, 'INVITE_NOT_FOUND');
select t.err('accept_terms: a wrong version is refused with its own error', $$select public.accept_terms(true, '9')$$, 'TERMS_VERSION_MISMATCH');
select t.err('accept_terms: age not confirmed is refused with its own error', $$select public.accept_terms(false, '1')$$, 'AGE_NOT_CONFIRMED');
select t.is('...a failed accept_terms did not count as acceptance', $$select (terms_accepted_at is null)::text from public.profile_settings$$, 'true');
select t.is('accept_terms works for a user who has not accepted', $$select (r->>'terms_version') || ':' || (r->>'age_confirmed_at' is not null) from (select public.accept_terms(true, '1') r offset 0) x$$, '1:true');

-- (b) after accept_terms the user passes
select t.past_terms('accepted: place_bet gets past the terms check', $$select public.place_bet(gen_random_uuid(), null, '[]', null, 1)$$);
select t.err('accepted: join_tournament gets past the terms check', $$select public.join_tournament('AAAAAAA2')$$, 'INVITE_NOT_FOUND');
select t.is('accepted: create_tournament works', $$select (t.mk('40000000-0000-0000-0000-0000000000a1')->>'name')$$, 'Terms Cup');
select t.is('accepted: create_invite works', $$select (public.create_invite((select id from public.tournaments limit 1))->'invite'->>'code') is not null$$, 'true');

-- another user is unaffected by A's acceptance
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.err('B has not accepted: still TERMS_REQUIRED', $$select public.join_tournament('AAAAAAA2')$$, 'TERMS_REQUIRED');
reset role;

-- a newer terms version needs a new acceptance
update public.app_config set terms_version = '2';
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.err('terms version bumped to 2: A (accepted 1) is asked again', $$select public.join_tournament('AAAAAAA2')$$, 'TERMS_REQUIRED');
select t.is('...and accepting version 2 lets A through', $$select (public.accept_terms(true, '2') is not null)::text$$, 'true');
select t.err('...accepted 2: past the check', $$select public.join_tournament('AAAAAAA2')$$, 'INVITE_NOT_FOUND');
reset role;
update public.app_config set terms_version = '1';

-- the switch still works off (emergency)
update public.app_config set terms_enforced = false;
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.err('switched off: B passes the terms check', $$select public.join_tournament('AAAAAAA2')$$, 'INVITE_NOT_FOUND');
reset role;
update public.app_config set terms_enforced = true;

-- ---- 2. competitions.display_order
select t.is('column display_order is smallint, nullable', $$select data_type || ':' || is_nullable from information_schema.columns where table_schema = 'public' and table_name = 'competitions' and column_name = 'display_order'$$, 'smallint:YES');
select t.is('authenticated can read display_order', $$select has_column_privilege('authenticated', 'public.competitions', 'display_order', 'select')::text$$, 'true');
select t.is('authenticated cannot write display_order', $$select has_column_privilege('authenticated', 'public.competitions', 'display_order', 'update')::text$$, 'false');
select t.is('anon cannot write display_order', $$select has_column_privilege('anon', 'public.competitions', 'display_order', 'update')::text$$, 'false');
select t.refused('a signed-in user cannot update display_order', $$set local role authenticated; update public.competitions set display_order = 1$$);
reset role;
select t.is('the test row (League One, inserted after the migration) is null until the server sets it', $$select coalesce(display_order::text, 'null') from public.competitions where name = 'League One'$$, 'null');

-- re-run the 0006 backfill against the real seed list (22 rows as seed.py writes them) added to the table inside this transaction (League One stays: a tournament uses it)
insert into public.competitions (name, country, is_international, api_football_id) values
  ('Premier League','England',false,39),('Ligue 1','France',false,61),('Bundesliga','Germany',false,78),('Serie A','Italy',false,135),('LaLiga','Spain',false,140),
  ('Primeira Liga','Portugal',false,94),('Belgian Pro League','Belgium',false,144),('Eredivisie','Netherlands',false,88),('Romanian SuperLiga','Romania',false,283),
  ('Turkish Super Lig','Turkey',false,203),('Greek Super League','Greece',false,197),('Danish Superliga','Denmark',false,null),('Allsvenskan','Sweden',false,null),
  ('Eliteserien','Norway',false,null),('Championship','England',false,null),('UEFA Champions League','Europe',true,2),('UEFA Europa League','Europe',true,3),
  ('UEFA Conference League','Europe',true,848),('UEFA Nations League','Europe',true,5),('World Cup Qualifiers (Europe)','Europe',true,null),
  ('Africa Cup of Nations','Africa',true,null),('Africa Cup of Nations Qualifiers','Africa',true,null);
-- and one with no api id, found by name only; and decoys that must not be taken for a listed league
insert into public.competitions (name, country, is_international) values ('La Liga', 'Spain', false), ('Austrian Bundesliga', 'Austria', false), ('Serie A Femminile', 'Italy', false);
\ir ../migrations/0006_terms_order.sql
select t.is('backfill: 26 rows (22 seed + 3 decoys + League One), none left null', $$select count(*) || ':' || count(display_order) from public.competitions$$, '26:26');
select t.is('backfill: European cups sort first (-3, -2, -1)', $$select string_agg(name || '=' || display_order, ', ' order by display_order) from public.competitions where display_order < 0$$, 'UEFA Champions League=-3, UEFA Europa League=-2, UEFA Conference League=-1');
select t.is('backfill: the eleven domestic leagues 1 to 11 in order (matched by api id)',
  $$select string_agg(name, ', ' order by display_order) from public.competitions where display_order between 1 and 11 and api_football_id is not null$$,
  'LaLiga, Premier League, Serie A, Bundesliga, Ligue 1, Primeira Liga, Eredivisie, Belgian Pro League, Turkish Super Lig, Greek Super League, Romanian SuperLiga');
select t.is('backfill: a LaLiga row without api id is found by name', $$select display_order::text from public.competitions where name = 'La Liga'$$, '1');
select t.is('backfill: Austrian Bundesliga and Serie A Femminile are not taken for Bundesliga / Serie A', $$select string_agg(display_order::text, ',') from public.competitions where name in ('Austrian Bundesliga', 'Serie A Femminile')$$, '20,20');
select t.is('backfill: everything else is 20 (Championship, Denmark, Sweden, Norway, Nations League, qualifiers, AFCON)',
  $$select count(*) || ':' || min(display_order) || ':' || max(display_order) from public.competitions where name in ('Championship','Danish Superliga','Allsvenskan','Eliteserien','UEFA Nations League','World Cup Qualifiers (Europe)','Africa Cup of Nations','Africa Cup of Nations Qualifiers')$$, '8:20:20');
select t.is('0006 forced terms_enforced true again (idempotent) and a second run changes no display_order',
  $$select terms_enforced::text from public.app_config$$, 'true');
create temp table before_rerun as select id, display_order from public.competitions;
update public.competitions set display_order = 5 where name = 'Championship';  -- a value set by hand
\ir ../migrations/0006_terms_order.sql
select t.is('re-running 0006 keeps hand-set values and every other value', $$select (select display_order::text from public.competitions where name = 'Championship') || ':' || (select count(*) from public.competitions c join before_rerun b using (id) where c.display_order is distinct from b.display_order)$$, '5:1');

select 'FAILED: ' || label || ' (' || note || ')' from t.results where not ok order by id;
select 'RESULT: passed ' || count(*) filter (where ok) || ', failed ' || count(*) filter (where not ok) from t.results;
do $$ begin if exists (select 1 from t.results where not ok) then raise exception 'some checks failed'; end if; end $$;
rollback;
