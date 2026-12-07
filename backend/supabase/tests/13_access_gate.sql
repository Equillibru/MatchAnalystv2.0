-- LOCAL TESTING ONLY. 0010: sign-up allowlist and approved-only reads of shared data.
-- Run after the stub and the migrations. Prints "RESULT: passed N, failed M"; rolls back.
begin;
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

-- ==== the switch is on by default ==============================================================================
select t.is('gate is on after the migration', $$select access_gate_enforced::text from public.app_config$$, 'true');

-- ==== sign-up ===================================================================================================
insert into private.approved_users (email, note) values ('friend@example.com', 'test');
select t.is('an approved e-mail can create an account (case and spaces ignored)',
  $$with i as (insert into auth.users (id, email) values ('00000000-0000-0000-0000-00000000000a', '  Friend@Example.com ') returning 1) select count(*)::text from i$$, '1');
select t.err('an unknown e-mail cannot create an account',
  $$insert into auth.users (id, email) values ('00000000-0000-0000-0000-00000000000b', 'stranger@example.com')$$, 'SIGNUP_NOT_ALLOWED');
select t.err('an account with no e-mail (anonymous or phone sign-in) is refused',
  $$insert into auth.users (id) values ('00000000-0000-0000-0000-00000000000c')$$, 'SIGNUP_NOT_ALLOWED');
select t.is('the refused sign-ups left no profile behind',
  $$select count(*)::text from public.profiles where id in ('00000000-0000-0000-0000-00000000000b', '00000000-0000-0000-0000-00000000000c')$$, '0');
select t.refused('the allowlist e-mail check rejects junk', $$insert into private.approved_users (email) values ('Not-Lower@x.com')$$);

-- an account that existed before the gate but is not on the list (simulated: created with the gate off)
update public.app_config set access_gate_enforced = false;
insert into auth.users (id, email) values ('00000000-0000-0000-0000-00000000000d', 'old@example.com');
update public.app_config set access_gate_enforced = true;

-- ==== shared data ===============================================================================================
insert into public.competitions (name) values ('Gate League');
insert into public.teams (name) values ('Gate Home'), ('Gate Away');
insert into public.fixtures (competition_id, home_team_id, away_team_id, kickoff_at)
  select c.id, min(tm.id), max(tm.id), now() + interval '1 day'
  from public.competitions c cross join public.teams tm where c.name = 'Gate League' and tm.name like 'Gate %' group by c.id;
insert into public.model_params (version, params) values ('g1', '{"blend_weight":0.7,"rho":-0.05,"max_goals":10,"freshness_hours":36}');

set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.is('approved: is_approved()', $$select private.is_approved()::text$$, 'true');
select t.is('approved: reads fixtures', $$select (count(*) > 0)::text from public.fixtures$$, 'true');
select t.is('approved: reads teams', $$select (count(*) >= 2)::text from public.teams$$, 'true');
select t.is('approved: reads competitions', $$select (count(*) > 0)::text from public.competitions$$, 'true');
select t.is('approved: reads app_config', $$select count(*)::text from public.app_config$$, '1');
select t.refused('approved: still no model_params (server-side IP)', $$select count(*) from public.model_params$$);
select t.refused('approved: no match_analyses', $$select count(*) from public.match_analyses$$);
reset role;

set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000d';
select t.is('not approved: is_approved() false', $$select private.is_approved()::text$$, 'false');
select t.is('not approved: sees no fixtures', $$select count(*)::text from public.fixtures$$, '0');
select t.is('not approved: sees no teams', $$select count(*)::text from public.teams$$, '0');
select t.is('not approved: sees no competitions', $$select count(*)::text from public.competitions$$, '0');
select t.is('not approved: sees no odds', $$select count(*)::text from public.odds_snapshots$$, '0');
select t.is('not approved: sees no forecasts', $$select count(*)::text from public.current_forecasts$$, '0');
select t.is('not approved: sees no app_config', $$select count(*)::text from public.app_config$$, '0');
reset role;

-- taking someone off the list cuts their reads at once
delete from private.approved_users where email = 'friend@example.com';
set local role authenticated;
set local request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.is('removed from the list: reads stop immediately', $$select count(*)::text from public.fixtures$$, '0');
reset role;

-- ==== nobody but the owner reaches the list =====================================================================
set local role authenticated;
select t.refused('authenticated cannot read the allowlist', $$select count(*) from private.approved_users$$);
select t.refused('authenticated cannot add to the allowlist', $$insert into private.approved_users (email) values ('me@example.com')$$);
select t.refused('authenticated cannot switch the gate off', $$update public.app_config set access_gate_enforced = false$$);
reset role;
set local role anon;
select t.refused('anon cannot call is_approved', $$select private.is_approved()$$);
select t.refused('anon cannot read fixtures', $$select count(*) from public.fixtures$$);
reset role;
set local role service_role;
select t.refused('service_role has no route into schema private either', $$select count(*) from private.approved_users$$);
reset role;

select 'FAILED: ' || label || ' (' || note || ')' from t.results where not ok order by id;
select 'RESULT: passed ' || count(*) filter (where ok) || ', failed ' || count(*) filter (where not ok) from t.results;
do $$ begin if exists (select 1 from t.results where not ok) then raise exception 'some checks failed'; end if; end $$;
rollback;
