-- 0010: access gate (hardening against cloning, priority 1 of the teardown report).
--
-- Problem it closes: Google sign-in is open, so ANY Google account could create a session and then read every
-- forecast grid, the odds, model_params and match_analyses, and use price_builder as a free pricing oracle.
-- The access rules in 0001 were written for "signed in = a friend"; that assumption is only true if sign-up is
-- restricted. This migration makes it true in the database itself, without relying on a dashboard setting.
--
-- 1. private.approved_users: the allowlist (lower-case e-mail). Only the service role / SQL editor writes it.
--    Every account that exists when this migration runs is added, so nobody already playing is locked out.
-- 2. A BEFORE INSERT trigger on auth.users refuses to create an account whose e-mail is not on the list.
--    Fail closed: no e-mail (anonymous sign-in, phone sign-in) is refused too.
-- 3. private.is_approved(): the caller's account is on the list. The shared reference data (config, competitions,
--    teams, fixtures, odds, forecasts) is readable only when it is true, so taking someone off the list cuts their
--    reads at once, even with a valid session.
-- 4. model_params and match_analyses: the app never reads them (checked against app/src/main/java on 6 Dec), so
--    the client loses SELECT on both. Model hyper-parameters and the written analysis are IP; they stay server-side.
--
-- Switch: app_config.access_gate_enforced (default true). Local test suites written before 0010 turn it off the same
-- way they turn off terms_enforced. Only the service role can change app_config.
--
-- Manual steps for the owner (not doable from SQL):
--   * Add a friend:     insert into private.approved_users (email, note) values ('friend@gmail.com', 'who');
--   * Remove a friend:  delete from private.approved_users where email = '...';  then Authentication > Users > Ban
--                       (or delete) the account in the dashboard, which also ends their sessions and RPC access.
--   * Authentication > Providers: make sure Anonymous sign-ins are OFF (they would be refused here anyway).

alter table public.app_config add column access_gate_enforced boolean not null default true;
comment on column public.app_config.access_gate_enforced is
  '0010: when true (default), new accounts need an e-mail in private.approved_users and shared reference data is '
  'readable by approved accounts only. Turn off only in local tests.';

create table private.approved_users (
  email     text primary key check (email = lower(btrim(email)) and email like '%_@_%'),
  note      text,
  added_at  timestamptz not null default now()
);
comment on table private.approved_users is
  '0010: allowlist of e-mail addresses that may create an account and read shared data. Not exposed through the API.';
revoke all on private.approved_users from public, anon, authenticated, service_role;

-- Everyone who already has an account keeps access.
insert into private.approved_users (email, note)
  select distinct lower(btrim(u.email)), 'existing account at 0010'
  from auth.users u where u.email is not null and btrim(u.email) like '%_@_%'
  on conflict do nothing;

create function private.is_approved() returns boolean
language sql stable security definer set search_path = '' as $$
  select not coalesce((select c.access_gate_enforced from public.app_config c), true)
      or exists (select 1 from auth.users u
                 join private.approved_users a on a.email = lower(btrim(u.email))
                 where u.id = (select auth.uid()));
$$;
comment on function private.is_approved() is
  '0010: the caller''s account e-mail is on private.approved_users (or the gate is switched off). Used by read policies.';
revoke all on function private.is_approved() from public, anon, authenticated, service_role;
grant execute on function private.is_approved() to authenticated;

create function private.gate_new_user() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if not coalesce((select c.access_gate_enforced from public.app_config c), true) then
    return new;
  end if;
  if new.email is null or not exists (select 1 from private.approved_users a where a.email = lower(btrim(new.email))) then
    raise exception 'SIGNUP_NOT_ALLOWED' using errcode = 'insufficient_privilege',
      hint = 'This app is invite-only. Ask the owner to add your e-mail.';
  end if;
  return new;
end;
$$;
comment on function private.gate_new_user() is
  '0010: refuses to create an auth.users row whose e-mail is not on private.approved_users (fail closed on no e-mail).';
revoke all on function private.gate_new_user() from public, anon, authenticated, service_role;

create trigger gate_new_user before insert on auth.users
  for each row execute function private.gate_new_user();

-- Shared reference data: approved accounts only (was: any signed-in account).
alter policy app_config_read     on public.app_config     using (private.is_approved());
alter policy competitions_read   on public.competitions   using (private.is_approved());
alter policy teams_read          on public.teams          using (private.is_approved());
alter policy fixtures_read       on public.fixtures       using (private.is_approved());
alter policy odds_snapshots_read on public.odds_snapshots using (private.is_approved());
alter policy forecasts_read      on public.forecasts      using (kind <> 'shadow' and private.is_approved());
comment on policy forecasts_read on public.forecasts is
  'M2, M5, 0010: identical probabilities for every approved user; the shadow forecast is not shown until it is promoted.';

-- Model parameters and stored analyses: server-side only. The policies stay (the deploy post-check counts them)
-- but can no longer match, and the grant is gone.
revoke select on public.model_params, public.match_analyses from authenticated, anon;
alter policy model_params_read   on public.model_params   using (false);
alter policy match_analyses_read on public.match_analyses using (false);
comment on policy model_params_read on public.model_params is
  '0010: no client reads. Model hyper-parameters are IP; forecasts carry params_version for audit.';
comment on policy match_analyses_read on public.match_analyses is
  '0010: no client reads until analyses are served through an authenticated server function.';
