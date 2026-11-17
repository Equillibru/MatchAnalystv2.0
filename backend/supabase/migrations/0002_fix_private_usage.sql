-- 0002: trigger functions that read or call objects in schema private must run with the owner's rights.
--
-- Bug found on the deployed project (17 Nov): an UPDATE of public.fixtures by service_role (the Model job through the
-- table API) failed with 42501 "permission denied for schema private". The trigger function private.latch_fixture_started()
-- (review F-2) calls private.fixture_has_started(), but it was an ordinary (SECURITY INVOKER) function, and service_role
-- has no USAGE on schema private - correctly, since private must stay unreachable for API roles. The local tests did not see it
-- because they ran fixture updates as the superuser. Inserts into fixtures passed only because the INSERT branch calls nothing in private.
--
-- Fix, the narrow way: no grant on schema private to anyone. The trigger functions become SECURITY DEFINER with the fixed empty
-- search_path they already have. A trigger function only ever changes NEW or raises, so running it as its owner adds no power
-- for the caller. Idempotent: ALTER FUNCTION ... SECURITY DEFINER can be repeated. Additive: 0001 is not edited.
--
-- Audit (every trigger function; "private calls" = calls another private.* object; "table reads" = reads tables with the caller's rights):
--   latch_fixture_started        private calls (fixture_has_started)  -> was the bug; now DEFINER
--   forbid_settlement_change     table reads (public.bets)            -> DEFINER (a caller without SELECT on bets would fail)
--   check_stake_refund           table reads (bets, ledger_entries)   -> DEFINER
--   check_bet_has_legs           table reads (bet_legs)               -> DEFINER
--   freeze_tournament_rules      none                                  -> unchanged
--   freeze_tournament_children   table reads (tournaments)            -> DEFINER
--   forbid_change, forbid_tournament_bet_delete                       none -> unchanged
--   guard_forecast, handle_new_user, handle_user_deleted, on_profile_settings_update   already DEFINER
-- Pure helpers (grid_valid, grid_markets, grid_cells, grid_joint, jsonb_close, leg_wins, fixture_has_started, fail) are only
-- called from DEFINER functions and keep no privileges for API roles.

alter function private.latch_fixture_started()        security definer set search_path = '';
alter function private.forbid_settlement_change()     security definer set search_path = '';
alter function private.check_stake_refund()           security definer set search_path = '';
alter function private.check_bet_has_legs()           security definer set search_path = '';
alter function private.freeze_tournament_children()   security definer set search_path = '';

comment on function private.latch_fixture_started() is
  'Review F-2: once a fixture has kicked off (by its old kickoff time or status) a later correction of kickoff_at or '
  'status cannot make it "not started": started_at is set once and kept. A fixture that never started and is moved '
  'later or postponed stays hidden as decided on 15 Nov. SECURITY DEFINER since 0002: service_role has no access to schema '
  'private, and the job updates fixtures through the table API.';

-- Nothing is granted: API roles keep no USAGE on schema private and no EXECUTE on these functions.
revoke all on function private.latch_fixture_started(), private.forbid_settlement_change(), private.check_stake_refund(),
  private.check_bet_has_legs(), private.freeze_tournament_children() from public, anon, authenticated, service_role;
