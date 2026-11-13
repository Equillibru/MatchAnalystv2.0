-- LOCAL TESTING ONLY. Never run against a Supabase project.
-- A minimal stand-in for what Supabase provides, so that 0001_init.sql can be loaded into a
-- plain Postgres: the three API roles, the auth schema, auth.users and auth.uid().
-- It imitates only what the migration references; it is not Supabase's real auth schema.
create role anon nologin;
create role authenticated nologin;
create role service_role nologin bypassrls;
create schema auth;
create table auth.users (id uuid primary key default gen_random_uuid(), email text);
create function auth.uid() returns uuid language sql stable as $$
  select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid;
$$;
grant usage on schema auth to anon, authenticated, service_role;
grant usage on schema public to anon, authenticated, service_role;
grant all on schema public to service_role;
-- Old Supabase projects grant everything in public to the API roles by default; imitate the
-- worst case so the test shows the migration's own REVOKEs do the work.
alter default privileges in schema public grant all on tables to anon, authenticated, service_role;
alter default privileges in schema public grant all on sequences to anon, authenticated, service_role;
alter default privileges in schema public grant execute on functions to anon, authenticated, service_role;
