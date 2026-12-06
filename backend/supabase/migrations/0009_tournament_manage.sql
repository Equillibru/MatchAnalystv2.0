-- 0009: tournaments can be edited, left and deleted (owner request, 6 Dec 2026). Before this, rules were frozen at creation and
-- nothing could remove a tournament from a member's list.
--
-- Decisions (documented in docs/v2/mobile/HANDOFF.md):
-- * Tournament bets and the ledger stay append-only (T3, review B-3). So nothing here deletes a bet, a ledger row or a member
--   row: "delete" and "leave" are soft. A deleted tournament is closed and hidden from everyone; a member who leaves keeps their
--   bets and balance in the tournament's history, but the tournament leaves their list.
-- * update_tournament (creator, open tournament): the name may always change, the end date may always move later. Every other
--   rule (dates, competitions, starting balance, markets, staking rule, odds cap, prizes) may change only while nobody has placed
--   a bet in the tournament (cancelled bets do not count); otherwise RULES_LOCKED names the field. A new starting balance is
--   applied to every member as one balance_adjustment ledger row (the starting_balance rows are never changed).
-- * delete_tournament (creator): refused with PENDING_BETS while any bet in it is open, and with OTHERS_HAVE_BETS once another
--   member has placed a bet (their history is theirs, not the creator's to remove). Otherwise: status closed, deleted_at set,
--   every invite code revoked, hidden from every member's list. The creator's own settled bets are kept.
-- * leave_tournament (member, not the creator): refused with PENDING_BETS while the caller has an open bet in it. Sets left_at.
--   Joining again with a code brings it back (join_tournament clears left_at).
-- pg-safeupdate (Supabase): every UPDATE and DELETE below has a WHERE clause.

alter type public.ledger_entry_type add value if not exists 'balance_adjustment';

alter table public.tournaments add column if not exists deleted_at timestamptz;
comment on column public.tournaments.deleted_at is
  '0009: set by delete_tournament. A deleted tournament is also closed, its invites are revoked, and no list shows it.';
alter table public.tournament_members add column if not exists left_at timestamptz;
comment on column public.tournament_members.left_at is
  '0009: set by leave_tournament; the tournament leaves this member''s list. Bets and ledger rows are kept. Joining again clears it.';

-- ---- rule edits: the freeze triggers let changes through only inside update_tournament (a transaction-local setting that no
--      API client can set: PostgREST exposes only the public schema's functions, and table writes on tournaments are not granted)
create or replace function private.freeze_tournament_rules() returns trigger
language plpgsql set search_path = '' as $$
begin
  if new.is_import is distinct from old.is_import then
    raise exception 'tournament rules are fixed at creation' using errcode = 'restrict_violation';
  end if;
  if coalesce(current_setting('betanalyst.rule_edit', true), '') = 'on' then return new; end if;
  if (new.name, new.starts_at, new.ends_at, new.starting_balance, new.allowed_markets, new.staking_rule,
      new.min_stake_share, new.stake_threshold, new.odds_cap)
     is distinct from
     (old.name, old.starts_at, old.ends_at, old.starting_balance, old.allowed_markets, old.staking_rule,
      old.min_stake_share, old.stake_threshold, old.odds_cap) then
    raise exception 'tournament rules are fixed at creation' using errcode = 'restrict_violation';
  end if;
  return new;
end;
$$;
comment on function private.freeze_tournament_rules() is
  'T2: rules change only through update_tournament (0009), which checks the creator and the no-bets rule. is_import never changes.';

create or replace function private.freeze_tournament_children() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if coalesce(current_setting('betanalyst.rule_edit', true), '') = 'on' then
    return case when tg_op = 'DELETE' then old else new end;
  end if;
  -- Rows are written in the same transaction that creates the tournament; afterwards they are fixed.
  -- Cascading deletes (tournament removed) are let through.
  if tg_op = 'DELETE' then
    if not exists (select 1 from public.tournaments t where t.id = old.tournament_id) then
      return old;
    end if;
  elsif tg_op = 'INSERT' then
    if exists (select 1 from public.tournaments t
               where t.id = new.tournament_id and t.created_at = now()) then
      return new;
    end if;
  end if;
  raise exception 'tournament rules are fixed at creation' using errcode = 'restrict_violation';
end;
$$;
comment on function private.freeze_tournament_children() is
  'T2: competitions and prizes are written in the transaction that creates the tournament, or by update_tournament (0009).';
revoke all on function private.freeze_tournament_children() from public, anon, authenticated, service_role;

-- ---- helpers
create or replace function private.tournament_has_bets(p_tournament_id uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (select 1 from public.bets b where b.tournament_id = p_tournament_id and b.status <> 'cancelled');
$$;
revoke all on function private.tournament_has_bets(uuid) from public, anon, authenticated, service_role;

-- ---- update_tournament
create or replace function public.update_tournament(
  p_tournament_id uuid, p_name text, p_starts_at timestamptz, p_ends_at timestamptz, p_competition_ids int[],
  p_starting_balance numeric, p_allowed_markets text[], p_staking_rule jsonb default '{"type":"none"}',
  p_odds_cap numeric default 500, p_prizes jsonb default '[]')
returns jsonb
language plpgsql volatile security definer set search_path = '' as $$
declare
  v_uid uuid := (select auth.uid()); t public.tournaments%rowtype; v_name text := btrim(coalesce(p_name, ''));
  v_markets public.market_type[]; v_type text; v_share numeric; v_thr numeric; pz jsonb; v_ranks int[] := '{}'; v_rank int; v_title text;
  v_locked boolean; v_old_comps int[]; v_old_prizes jsonb; v_new_prizes jsonb; v_diff numeric;
begin
  if v_uid is null then raise exception 'NOT_SIGNED_IN' using errcode = 'insufficient_privilege'; end if;
  perform private.require_terms(v_uid);
  select * into t from public.tournaments x where x.id = p_tournament_id for update;
  if not found or t.deleted_at is not null
     or not exists (select 1 from public.tournament_members m where m.tournament_id = t.id and m.user_id = v_uid) then
    perform private.fail('NOT_FOUND', 'no_data_found');
  end if;
  if t.creator_id is distinct from v_uid then perform private.fail('NOT_CREATOR', 'insufficient_privilege'); end if;
  if t.status <> 'open' then perform private.fail('TOURNAMENT_CLOSED', 'restrict_violation'); end if;

  -- validation: as create_tournament
  if char_length(v_name) not between 3 and 40 then perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('field', 'name')); end if;
  if p_starts_at is null or p_ends_at is null or p_ends_at <= p_starts_at or p_ends_at <= clock_timestamp()
     or (p_starts_at is distinct from t.starts_at and p_starts_at < clock_timestamp() - interval '1 day')
     or p_ends_at - p_starts_at > interval '366 days' then
    perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('field', 'dates'));
  end if;
  if p_competition_ids is null or cardinality(p_competition_ids) not between 1 and 22
     or (select count(distinct x) from unnest(p_competition_ids) x) <> cardinality(p_competition_ids)
     or exists (select 1 from unnest(p_competition_ids) x where not exists (select 1 from public.competitions c where c.id = x and c.is_active)
                and not exists (select 1 from public.tournament_competitions tc where tc.tournament_id = t.id and tc.competition_id = x)) then
    perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('field', 'competition_ids'));
  end if;
  if p_starting_balance is null or p_starting_balance <= 0 or p_starting_balance > 1000000 or p_starting_balance <> round(p_starting_balance, 2) then
    perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('field', 'starting_balance'));
  end if;
  begin
    select array_agg(distinct x::public.market_type order by x::public.market_type) into v_markets from unnest(p_allowed_markets) x;
  exception when others then v_markets := null;
  end;
  if v_markets is null or cardinality(v_markets) < 1 then
    perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('field', 'allowed_markets'));
  end if;
  v_type := coalesce(p_staking_rule->>'type', 'none');
  if v_type = 'none' then
    v_share := null; v_thr := null;
  elsif v_type = 'min_share_until_threshold' then
    begin
      v_share := (p_staking_rule->>'min_stake_share')::numeric; v_thr := (p_staking_rule->>'stake_threshold')::numeric;
    exception when others then v_share := null;
    end;
    if v_share is null or v_thr is null or v_share <= 0 or v_share > 1 or v_thr <= 0 or v_share <> round(v_share, 4) then
      perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('field', 'staking_rule'));
    end if;
  else
    perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('field', 'staking_rule'));
  end if;
  if p_odds_cap is null or p_odds_cap <= 1 or p_odds_cap > 10000 then
    perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('field', 'odds_cap'));
  end if;
  if p_prizes is null or jsonb_typeof(p_prizes) <> 'array' or jsonb_array_length(p_prizes) > 20 then
    perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('field', 'prizes'));
  end if;
  for pz in select * from jsonb_array_elements(p_prizes) loop
    begin
      v_rank := (pz->>'final_rank')::int; v_title := btrim(pz->>'title');
    exception when others then v_rank := null;
    end;
    if v_rank is null or v_rank not between 1 and 20 or v_rank = any (v_ranks) or v_title is null or char_length(v_title) not between 1 and 40 then
      perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('field', 'prizes'));
    end if;
    v_ranks := v_ranks || v_rank;
  end loop;

  select coalesce(array_agg(c.competition_id order by c.competition_id), '{}') into v_old_comps
    from public.tournament_competitions c where c.tournament_id = t.id;
  select coalesce(jsonb_agg(jsonb_build_object('final_rank', p.final_rank, 'title', p.title) order by p.final_rank), '[]') into v_old_prizes
    from public.tournament_prizes p where p.tournament_id = t.id;
  select coalesce(jsonb_agg(jsonb_build_object('final_rank', (z->>'final_rank')::int, 'title', btrim(z->>'title')) order by (z->>'final_rank')::int), '[]')
    into v_new_prizes from jsonb_array_elements(p_prizes) z;

  -- once a bet exists, only the name and a later end date may change
  v_locked := private.tournament_has_bets(t.id);
  if v_locked then
    if p_ends_at < t.ends_at then perform private.fail('RULES_LOCKED', 'restrict_violation', jsonb_build_object('field', 'dates')); end if;
    if p_starts_at is distinct from t.starts_at then perform private.fail('RULES_LOCKED', 'restrict_violation', jsonb_build_object('field', 'dates')); end if;
    if (select array_agg(x order by x) from unnest(p_competition_ids) x) is distinct from v_old_comps then
      perform private.fail('RULES_LOCKED', 'restrict_violation', jsonb_build_object('field', 'competition_ids'));
    end if;
    if p_starting_balance is distinct from t.starting_balance then perform private.fail('RULES_LOCKED', 'restrict_violation', jsonb_build_object('field', 'starting_balance')); end if;
    if (select array_agg(x order by x) from unnest(v_markets) x) is distinct from (select array_agg(x order by x) from unnest(t.allowed_markets) x) then
      perform private.fail('RULES_LOCKED', 'restrict_violation', jsonb_build_object('field', 'allowed_markets'));
    end if;
    if (v_type, v_share, v_thr) is distinct from (t.staking_rule::text, t.min_stake_share, t.stake_threshold) then
      perform private.fail('RULES_LOCKED', 'restrict_violation', jsonb_build_object('field', 'staking_rule'));
    end if;
    if p_odds_cap is distinct from t.odds_cap then perform private.fail('RULES_LOCKED', 'restrict_violation', jsonb_build_object('field', 'odds_cap')); end if;
    if v_new_prizes is distinct from v_old_prizes then perform private.fail('RULES_LOCKED', 'restrict_violation', jsonb_build_object('field', 'prizes')); end if;
  end if;

  perform set_config('betanalyst.rule_edit', 'on', true);
  update public.tournaments
     set name = v_name, starts_at = p_starts_at, ends_at = p_ends_at, starting_balance = p_starting_balance, allowed_markets = v_markets,
         staking_rule = v_type::public.staking_rule, min_stake_share = v_share, stake_threshold = v_thr, odds_cap = p_odds_cap
   where id = t.id;
  if not v_locked then
    if (select array_agg(x order by x) from unnest(p_competition_ids) x) is distinct from v_old_comps then
      delete from public.tournament_competitions where tournament_id = t.id;
      insert into public.tournament_competitions (tournament_id, competition_id) select t.id, x from unnest(p_competition_ids) x;
    end if;
    if v_new_prizes is distinct from v_old_prizes then
      delete from public.tournament_prizes where tournament_id = t.id;
      insert into public.tournament_prizes (tournament_id, final_rank, title)
        select t.id, (z->>'final_rank')::int, btrim(z->>'title') from jsonb_array_elements(p_prizes) z;
    end if;
    -- a new starting balance: every member gets the difference as one adjustment row (the original rows are never changed)
    v_diff := p_starting_balance - t.starting_balance;
    if v_diff <> 0 then
      insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, idempotency_key)
        select t.id, m.user_id, 'balance_adjustment', v_diff,
               'startadj:' || t.id || ':' || m.user_id || ':' || to_char(clock_timestamp(), 'YYYYMMDDHH24MISSUS')
          from public.tournament_members m where m.tournament_id = t.id;
    end if;
  end if;
  perform set_config('betanalyst.rule_edit', 'off', true);
  return private.tournament_json(t.id) || jsonb_build_object('rules_locked', v_locked);
end;
$$;
comment on function public.update_tournament(uuid, text, timestamptz, timestamptz, int[], numeric, text[], jsonb, numeric, jsonb) is
  '0009: the creator edits an open tournament. Same arguments and checks as create_tournament (without the request id). The name '
  'may always change and the end date may move later; every other rule only while no bet (other than a cancelled one) exists, '
  'else RULES_LOCKED {field}. A changed starting balance adds one balance_adjustment ledger row per member. Errors: NOT_SIGNED_IN, '
  'TERMS_REQUIRED, NOT_FOUND, NOT_CREATOR, TOURNAMENT_CLOSED, INVALID_REQUEST {field}, RULES_LOCKED {field}. Returns the Tournament '
  'object plus rules_locked.';
revoke all on function public.update_tournament(uuid, text, timestamptz, timestamptz, int[], numeric, text[], jsonb, numeric, jsonb) from public, anon;
grant execute on function public.update_tournament(uuid, text, timestamptz, timestamptz, int[], numeric, text[], jsonb, numeric, jsonb) to authenticated;

-- ---- delete_tournament
create or replace function public.delete_tournament(p_tournament_id uuid) returns jsonb
language plpgsql volatile security definer set search_path = '' as $$
declare v_uid uuid := (select auth.uid()); t public.tournaments%rowtype;
begin
  if v_uid is null then raise exception 'NOT_SIGNED_IN' using errcode = 'insufficient_privilege'; end if;
  select * into t from public.tournaments x where x.id = p_tournament_id for update;
  if not found or t.deleted_at is not null
     or not exists (select 1 from public.tournament_members m where m.tournament_id = t.id and m.user_id = v_uid) then
    perform private.fail('NOT_FOUND', 'no_data_found');
  end if;
  if t.creator_id is distinct from v_uid then perform private.fail('NOT_CREATOR', 'insufficient_privilege'); end if;
  if exists (select 1 from public.bets b where b.tournament_id = t.id and b.status = 'pending') then
    perform private.fail('PENDING_BETS', 'restrict_violation');
  end if;
  if exists (select 1 from public.bets b where b.tournament_id = t.id and b.user_id <> v_uid and b.status <> 'cancelled') then
    perform private.fail('OTHERS_HAVE_BETS', 'restrict_violation');
  end if;
  update public.tournaments
     set deleted_at = clock_timestamp(), status = 'closed', closed_at = coalesce(closed_at, clock_timestamp())
   where id = t.id;
  update public.invites set revoked_at = clock_timestamp() where tournament_id = t.id and revoked_at is null;
  return jsonb_build_object('tournament_id', t.id, 'deleted', true);
end;
$$;
comment on function public.delete_tournament(uuid) is
  '0009: the creator removes a tournament: closed, hidden from every member, invite codes revoked. Bets and ledger rows are kept '
  '(append-only). Errors: NOT_SIGNED_IN, NOT_FOUND, NOT_CREATOR, PENDING_BETS (an open bet in it), OTHERS_HAVE_BETS (another member '
  'placed a bet).';
revoke all on function public.delete_tournament(uuid) from public, anon;
grant execute on function public.delete_tournament(uuid) to authenticated;

-- ---- leave_tournament
create or replace function public.leave_tournament(p_tournament_id uuid) returns jsonb
language plpgsql volatile security definer set search_path = '' as $$
declare v_uid uuid := (select auth.uid()); m public.tournament_members%rowtype;
begin
  if v_uid is null then raise exception 'NOT_SIGNED_IN' using errcode = 'insufficient_privilege'; end if;
  select * into m from public.tournament_members x where x.tournament_id = p_tournament_id and x.user_id = v_uid for update;
  if not found or m.left_at is not null
     or exists (select 1 from public.tournaments t where t.id = p_tournament_id and t.deleted_at is not null) then
    perform private.fail('NOT_FOUND', 'no_data_found');
  end if;
  if m.role = 'creator' then perform private.fail('CREATOR_CANNOT_LEAVE', 'restrict_violation'); end if;
  if exists (select 1 from public.bets b where b.tournament_id = p_tournament_id and b.user_id = v_uid and b.status = 'pending') then
    perform private.fail('PENDING_BETS', 'restrict_violation');
  end if;
  update public.tournament_members set left_at = clock_timestamp() where tournament_id = p_tournament_id and user_id = v_uid;
  return jsonb_build_object('tournament_id', p_tournament_id, 'left', true);
end;
$$;
comment on function public.leave_tournament(uuid) is
  '0009: a member (not the creator) leaves: the tournament leaves their list; their bets and balance stay in its history. Joining '
  'again with a code brings it back. Errors: NOT_SIGNED_IN, NOT_FOUND, CREATOR_CANNOT_LEAVE, PENDING_BETS.';
revoke all on function public.leave_tournament(uuid) from public, anon;
grant execute on function public.leave_tournament(uuid) to authenticated;

-- ---- list_my_tournaments: hides deleted and left tournaments; tells the app whether the rules can still change
create or replace function public.list_my_tournaments() returns setof jsonb
language plpgsql stable security definer set search_path = '' as $$
declare v_uid uuid := (select auth.uid());
begin
  if v_uid is null then raise exception 'NOT_SIGNED_IN' using errcode = 'insufficient_privilege'; end if;
  return query
    select private.tournament_json(t.id) || jsonb_build_object('my_role', m.role, 'joined_at', m.joined_at, 'my_final_rank', m.final_rank,
             'has_bets', private.tournament_has_bets(t.id),
             'my_pending_bets', (select count(*) from public.bets b where b.tournament_id = t.id and b.user_id = v_uid and b.status = 'pending'),
             'others_have_bets', exists (select 1 from public.bets b where b.tournament_id = t.id and b.user_id <> v_uid and b.status <> 'cancelled'))
      from public.tournament_members m join public.tournaments t on t.id = m.tournament_id
     where m.user_id = v_uid and m.left_at is null and t.deleted_at is null
     order by t.created_at desc, t.id;
end;
$$;
comment on function public.list_my_tournaments() is
  'T1: the tournaments the caller is a member of (not deleted, not left: 0009), newest first, each the flat Tournament object '
  '(including member_count, a count only) plus my_role, joined_at, my_final_rank, has_bets (rules locked), my_pending_bets and '
  'others_have_bets. Other tournaments are not visible. Error: NOT_SIGNED_IN.';
revoke all on function public.list_my_tournaments() from public, anon;
grant execute on function public.list_my_tournaments() to authenticated;

-- ---- join_tournament: as 0003 (terms check, block rule), plus: a member who left comes back (left_at cleared); a deleted
--      tournament answers INVITE_NOT_FOUND. CREATE OR REPLACE keeps the grants.
create or replace function public.join_tournament(p_code text) returns jsonb
language plpgsql volatile security definer set search_path = '' as $$
declare
  v_uid uuid := (select auth.uid());
  inv public.invites%rowtype; t public.tournaments%rowtype; v_members int; v_start numeric; v_joined timestamptz;
begin
  if v_uid is null then raise exception 'NOT_SIGNED_IN' using errcode = 'insufficient_privilege'; end if;
  perform private.require_terms(v_uid);
  select * into inv from public.invites i where i.code = upper(btrim(coalesce(p_code, ''))) for update;
  if not found or inv.revoked_at is not null or (inv.expires_at is not null and inv.expires_at <= clock_timestamp()) then
    perform private.fail('INVITE_NOT_FOUND', 'no_data_found');
  end if;
  select * into t from public.tournaments x where x.id = inv.tournament_id for update;
  -- F-4: a tournament whose creator deleted their account issues no new members; same answer as a wrong code. 0009: same for a
  -- deleted tournament.
  if t.deleted_at is not null or t.creator_id is null or exists (select 1 from public.profiles p where p.id = t.creator_id and p.deleted_at is not null)
     or (inv.created_by is not null and exists (select 1 from public.profiles p where p.id = inv.created_by and p.deleted_at is not null)) then
    perform private.fail('INVITE_NOT_FOUND', 'no_data_found');
  end if;
  select m.joined_at into v_joined from public.tournament_members m where m.tournament_id = t.id and m.user_id = v_uid;
  if found then
    update public.tournament_members set left_at = null where tournament_id = t.id and user_id = v_uid and left_at is not null;
    return jsonb_build_object('tournament_id', t.id, 'already_member', true, 'joined_at', v_joined,
      'balance', (select coalesce(sum(l.amount), 0) from public.ledger_entries l where l.tournament_id = t.id and l.user_id = v_uid));
  end if;
  -- OQ-13: a block between the caller and the creator looks like a wrong code (0003)
  if private.is_blocked_with(t.creator_id) then perform private.fail('INVITE_NOT_FOUND', 'no_data_found'); end if;
  if t.status <> 'open' then perform private.fail('TOURNAMENT_CLOSED', 'restrict_violation'); end if;
  if clock_timestamp() >= t.ends_at then perform private.fail('TOURNAMENT_ENDED', 'restrict_violation'); end if;
  if inv.max_uses is not null and inv.use_count >= inv.max_uses then perform private.fail('INVITE_USED_UP', 'restrict_violation'); end if;
  select count(*) into v_members from public.tournament_members m where m.tournament_id = t.id;
  if v_members >= 100 then perform private.fail('TOURNAMENT_FULL', 'restrict_violation'); end if;
  insert into public.tournament_members (tournament_id, user_id, role, invite_id) values (t.id, v_uid, 'member', inv.id)
    returning joined_at into v_joined;
  insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, idempotency_key)
    values (t.id, v_uid, 'starting_balance', t.starting_balance, 'start:' || t.id || ':' || v_uid);
  update public.invites set use_count = use_count + 1 where id = inv.id;
  return jsonb_build_object('tournament_id', t.id, 'already_member', false, 'joined_at', v_joined, 'balance', t.starting_balance);
end;
$$;
