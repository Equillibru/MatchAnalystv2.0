#!/usr/bin/env bash
# Applies backend/supabase/migrations/*.sql to a Postgres database, once, in order.
# Env: DB_URL (connection string; never printed), RESET (yes|no), MIGRATIONS_DIR (default: ../migrations).
# Exit codes: 0 done or nothing to do; 1 refused or check failed.
set -euo pipefail
set +x
: "${DB_URL:?DB_URL is not set (repository secret SUPABASE_DB_URL)}"
RESET="${RESET:-no}"
DIR="${MIGRATIONS_DIR:-$(cd "$(dirname "$0")/../migrations" && pwd)}"
psqlq() { psql "$DB_URL" -X -q -v ON_ERROR_STOP=1 -At "$@"; }

echo "== 1. Pre-flight: is this a Supabase-like database?"
missing=$(psqlq -c "select string_agg(x, ', ') from (
  select 'role ' || r as x from unnest(array['anon','authenticated','service_role']) r where not exists (select 1 from pg_roles where rolname = r)
  union all select 'function auth.uid()' where to_regprocedure('auth.uid()') is null
  union all select 'table auth.users' where to_regclass('auth.users') is null) q")
if [ -n "$missing" ]; then echo "REFUSED: this database lacks: $missing. Wrong connection string?"; exit 1; fi
echo "server: $(psqlq -c 'show server_version')"

echo "== 2. Is the schema already there?"
psqlq -c "create schema if not exists deploy; create table if not exists deploy.applied_migrations (filename text primary key, sha256 text not null, applied_at timestamptz not null default now())" >/dev/null
existing=$(psqlq -c "select (select count(*) from pg_class c join pg_namespace n on n.oid = c.relnamespace where n.nspname = 'public' and c.relkind in ('r','v','p'))
                      + (select count(*) from pg_namespace where nspname = 'private')")
recorded=$(psqlq -c "select count(*) from deploy.applied_migrations")
if [ "$RESET" = "yes" ]; then
  echo "RESET = yes: dropping and recreating schemas public and private (nothing else is touched; auth and storage stay)."
  psqlq <<'SQL' >/dev/null
drop schema if exists private cascade;
drop schema if exists public cascade;
create schema public;
grant usage on schema public to postgres, anon, authenticated, service_role;
grant all on schema public to postgres, service_role;
alter default privileges in schema public grant all on tables to service_role;
alter default privileges in schema public grant all on sequences to service_role;
alter default privileges in schema public grant all on functions to service_role;
truncate deploy.applied_migrations;
SQL
elif [ "$existing" != "0" ] && [ "$recorded" = "0" ]; then
  echo "REFUSED: public or private already holds objects that this workflow did not apply ($existing found)."
  echo "Nothing was changed. To wipe public and private and apply from scratch, run again with reset = yes."
  exit 1
fi

echo "== 3. Applying migrations"
shopt -s nullglob
files=("$DIR"/*.sql)
[ "${#files[@]}" -gt 0 ] || { echo "REFUSED: no .sql files in $DIR"; exit 1; }
for f in "${files[@]}"; do
  name=$(basename "$f"); sum=$(sha256sum "$f" | cut -d' ' -f1)
  prev=$(psqlq -c "select sha256 from deploy.applied_migrations where filename = '$name'")
  if [ -n "$prev" ]; then
    if [ "$prev" = "$sum" ]; then echo "skip $name (already applied, same checksum)"; continue; fi
    echo "REFUSED: $name was applied before but has changed since (recorded ${prev:0:12}, now ${sum:0:12})."
    echo "Migrations here are edited in place; run again with reset = yes to rebuild public and private."
    exit 1
  fi
  echo "apply $name"
  psql "$DB_URL" -X -q -v ON_ERROR_STOP=1 --single-transaction -f "$f" \
       -c "insert into deploy.applied_migrations (filename, sha256) values ('$name', '$sum')"
done

echo "== 4. Read-only post-check"
want_tables=$(cat "$DIR"/*.sql | grep -c '^create table public\.' || true)
want_policies=$(cat "$DIR"/*.sql | grep -c '^create policy ' || true)
export PGOPTIONS='-c default_transaction_read_only=on'
got=$(psqlq -F ' ' -c "select
  (select count(*) from pg_class c join pg_namespace n on n.oid = c.relnamespace where n.nspname = 'public' and c.relkind = 'r'),
  (select count(*) from pg_class c join pg_namespace n on n.oid = c.relnamespace where n.nspname = 'public' and c.relkind = 'r' and not c.relrowsecurity),
  (select count(*) from pg_policies where schemaname = 'public'),
  (select count(*) from pg_class c join pg_namespace n on n.oid = c.relnamespace where n.nspname = 'public' and c.relkind = 'r'
     and (has_table_privilege('anon', c.oid, 'INSERT') or has_table_privilege('anon', c.oid, 'UPDATE') or has_table_privilege('anon', c.oid, 'DELETE')
       or has_table_privilege('authenticated', c.oid, 'INSERT') and c.relname not in ('blocks')
       or has_table_privilege('authenticated', c.oid, 'DELETE') and c.relname not in ('blocks', 'assistant_profiles'))),
  (select count(*) from pg_proc p join pg_namespace n on n.oid = p.pronamespace
    where n.nspname = 'private' and (has_function_privilege('anon', p.oid, 'EXECUTE') or has_function_privilege('service_role', p.oid, 'EXECUTE'))
       or (has_schema_privilege('service_role', 'private', 'USAGE')::int * 1) > 0 and p.oid is not null and n.nspname = 'private'),
  (select count(*) from pg_trigger tg join pg_proc p on p.oid = tg.tgfoid join pg_namespace n on n.oid = p.pronamespace
    where not tg.tgisinternal and n.nspname = 'private' and not p.prosecdef
      and p.proname not in ('forbid_change', 'forbid_tournament_bet_delete', 'freeze_tournament_rules'))")
read -r tables norls policies badgrants privreach invoker <<<"$got"
echo "tables in public: $tables (expected $want_tables)"
echo "tables without row-level security: $norls (expected 0)"
echo "policies in public: $policies (expected $want_policies)"
echo "tables the API roles can write beyond the intended few: $badgrants (expected 0)"
echo "private functions reachable by anon or service_role, or schema private usable by service_role: $privreach (expected 0)"
echo "private trigger functions running as the caller that may touch private or tables (0002): $invoker (expected 0)"
ok=1
[ "$tables" = "$want_tables" ] || ok=0
[ "$norls" = "0" ] || ok=0
[ "$policies" = "$want_policies" ] || ok=0
[ "$badgrants" = "0" ] || ok=0
[ "$privreach" = "0" ] || ok=0
[ "$invoker" = "0" ] || ok=0
if [ "$ok" != 1 ]; then echo "POST-CHECK FAILED"; exit 1; fi
echo "POST-CHECK PASSED"
