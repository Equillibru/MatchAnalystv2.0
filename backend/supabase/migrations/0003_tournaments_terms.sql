-- 0003: accept_terms, create_tournament, create_invite / revoke_invite / get_invite, preview_invite, correct_bet.
-- Additive and idempotent (0001 and 0002 are deployed and checksummed). Everything runs through SECURITY DEFINER functions with
-- search_path = ''; nothing is granted on schema private. No table, no policy is added; two columns are.

-- ---- terms: one switch, off until the app calls accept_terms (owner flips it in the dashboard: update public.app_config set terms_enforced = true)
alter table public.app_config add column if not exists terms_enforced boolean not null default false;
comment on column public.app_config.terms_enforced is
  'A1: when true, place_bet, join_tournament, create_tournament and create_invite answer TERMS_REQUIRED until the caller has called '
  'accept_terms for the current terms_version. Off by default so accounts made before accept_terms existed are not locked out.';

alter table public.tournaments add column if not exists client_request_id uuid;
create unique index if not exists tournaments_creator_request_key on public.tournaments (creator_id, client_request_id) where client_request_id is not null;
comment on column public.tournaments.client_request_id is 'T1: makes create_tournament safe to retry (unique per creator).';

create or replace function private.require_terms(p_uid uuid) returns void
language plpgsql stable security definer set search_path = '' as $$
begin
  if (select c.terms_enforced from public.app_config c) and not exists (
       select 1 from public.profile_settings s, public.app_config c
        where s.user_id = p_uid and s.age_confirmed_at is not null and s.terms_accepted_at is not null
          and s.terms_version = c.terms_version) then
    perform private.fail('TERMS_REQUIRED', 'insufficient_privilege');
  end if;
end;
$$;
comment on function private.require_terms(uuid) is
  'A1: raises TERMS_REQUIRED when app_config.terms_enforced is on and the user has not accepted the current terms (and confirmed age).';

create or replace function public.accept_terms(p_age_confirmed boolean, p_terms_version text) returns jsonb
language plpgsql volatile security definer set search_path = '' as $$
declare v_uid uuid := (select auth.uid()); cur text; s public.profile_settings%rowtype;
begin
  if v_uid is null then raise exception 'NOT_SIGNED_IN' using errcode = 'insufficient_privilege'; end if;
  if p_age_confirmed is distinct from true then perform private.fail('AGE_NOT_CONFIRMED', 'invalid_parameter_value'); end if;
  select terms_version into cur from public.app_config;
  if p_terms_version is distinct from cur then
    perform private.fail('TERMS_VERSION_MISMATCH', 'restrict_violation', jsonb_build_object('current_version', cur));
  end if;
  select * into s from public.profile_settings where user_id = v_uid for update;
  if not found then perform private.fail('NOT_FOUND', 'no_data_found'); end if;
  -- once: a repeat for the same version changes nothing and keeps the first timestamps
  if s.age_confirmed_at is null or s.terms_accepted_at is null or s.terms_version is distinct from cur then
    update public.profile_settings set age_confirmed_at = coalesce(age_confirmed_at, clock_timestamp()),
           terms_accepted_at = clock_timestamp(), terms_version = cur where user_id = v_uid
    returning * into s;
  end if;
  return jsonb_build_object('age_confirmed_at', s.age_confirmed_at, 'terms_accepted_at', s.terms_accepted_at,
                            'terms_version', s.terms_version, 'server_time', clock_timestamp());
end;
$$;
comment on function public.accept_terms(boolean, text) is
  'A1: records age confirmation (18+) and acceptance of the current terms by server time. The age timestamp is set once; a repeat '
  'for the same version changes nothing. Errors: AGE_NOT_CONFIRMED, TERMS_VERSION_MISMATCH (detail current_version).';

-- ---- create_tournament
create or replace function public.create_tournament(
  p_client_request_id uuid, p_name text, p_starts_at timestamptz, p_ends_at timestamptz, p_competition_ids int[],
  p_starting_balance numeric, p_allowed_markets text[], p_staking_rule jsonb default '{"type":"none"}',
  p_odds_cap numeric default 500, p_prizes jsonb default '[]')
returns jsonb
language plpgsql volatile security definer set search_path = '' as $$
declare
  v_uid uuid := (select auth.uid()); v_id uuid; v_old public.tournaments%rowtype; v_name text := btrim(coalesce(p_name, ''));
  v_markets public.market_type[]; v_type text; v_share numeric; v_thr numeric; pz jsonb; v_ranks int[] := '{}'; v_rank int; v_title text;
begin
  if v_uid is null then raise exception 'NOT_SIGNED_IN' using errcode = 'insufficient_privilege'; end if;
  perform private.require_terms(v_uid);
  if p_client_request_id is null then perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('field', 'client_request_id')); end if;
  -- a retry returns the original tournament
  select * into v_old from public.tournaments t where t.creator_id = v_uid and t.client_request_id = p_client_request_id;
  if found then return private.tournament_json(v_old.id) || jsonb_build_object('replayed', true); end if;

  if char_length(v_name) not between 3 and 40 then perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('field', 'name')); end if;
  if p_starts_at is null or p_ends_at is null or p_ends_at <= p_starts_at or p_ends_at <= clock_timestamp()
     or p_starts_at < clock_timestamp() - interval '1 day' or p_ends_at - p_starts_at > interval '366 days' then
    perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('field', 'dates'));
  end if;
  if p_competition_ids is null or cardinality(p_competition_ids) not between 1 and 22
     or (select count(distinct x) from unnest(p_competition_ids) x) <> cardinality(p_competition_ids)
     or exists (select 1 from unnest(p_competition_ids) x where not exists (select 1 from public.competitions c where c.id = x and c.is_active)) then
    perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('field', 'competition_ids'));
  end if;
  if p_starting_balance is null or p_starting_balance <= 0 or p_starting_balance > 1000000 or p_starting_balance <> round(p_starting_balance, 2) then
    perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('field', 'starting_balance'));
  end if;
  begin
    select array_agg(distinct x::public.market_type) into v_markets from unnest(p_allowed_markets) x;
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
  if (select count(*) from public.tournaments t where t.creator_id = v_uid and t.status = 'open') >= 5 then
    perform private.fail('TOO_MANY_TOURNAMENTS', 'restrict_violation', jsonb_build_object('max_open', 5));
  end if;

  insert into public.tournaments (creator_id, name, starts_at, ends_at, starting_balance, allowed_markets, staking_rule,
                                  min_stake_share, stake_threshold, odds_cap, client_request_id)
  values (v_uid, v_name, p_starts_at, p_ends_at, p_starting_balance, v_markets, v_type::public.staking_rule, v_share, v_thr, p_odds_cap, p_client_request_id)
  returning id into v_id;
  insert into public.tournament_competitions (tournament_id, competition_id) select v_id, x from unnest(p_competition_ids) x;
  insert into public.tournament_prizes (tournament_id, final_rank, title)
    select v_id, (z->>'final_rank')::int, btrim(z->>'title') from jsonb_array_elements(p_prizes) z;
  insert into public.tournament_members (tournament_id, user_id, role) values (v_id, v_uid, 'creator');
  insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, idempotency_key)
    values (v_id, v_uid, 'starting_balance', p_starting_balance, 'start:' || v_id || ':' || v_uid);
  return private.tournament_json(v_id) || jsonb_build_object('replayed', false);
end;
$$;
comment on function public.create_tournament(uuid, text, timestamptz, timestamptz, int[], numeric, text[], jsonb, numeric, jsonb) is
  'T1, T2: creates a tournament in one transaction (tournament, competitions, prizes, the creator as member, the creator''s starting_balance '
  'ledger row). Rules cannot change afterwards. Idempotent on client_request_id. Limits: name 3-40 characters; ends_at after starts_at and in '
  'the future, at most 366 days; start not more than a day in the past; 1-22 distinct active competitions; starting balance > 0, at most '
  '1,000,000, 2 decimals; at least one valid market; staking rule {type:none} or {type:min_share_until_threshold, min_stake_share 0-1, '
  'stake_threshold > 0}; odds cap > 1 and <= 10000; 0-20 prizes {final_rank 1-20, title 1-40}; at most 5 open tournaments per creator. '
  'Errors: INVALID_REQUEST (detail field), TOO_MANY_TOURNAMENTS, TERMS_REQUIRED.';

-- one place that renders a tournament as the contract's Tournament object (members only; used by the functions below)
create or replace function private.tournament_json(p_id uuid) returns jsonb
language sql stable security definer set search_path = '' as $$
  select jsonb_build_object(
    'id', t.id, 'creator_id', t.creator_id, 'name', t.name, 'starts_at', t.starts_at, 'ends_at', t.ends_at, 'status', t.status,
    'starting_balance', t.starting_balance, 'allowed_markets', to_jsonb(t.allowed_markets),
    'competition_ids', coalesce((select jsonb_agg(c.competition_id order by c.competition_id) from public.tournament_competitions c where c.tournament_id = t.id), '[]'),
    'staking_rule', case t.staking_rule when 'none' then jsonb_build_object('type', 'none')
        else jsonb_build_object('type', 'min_share_until_threshold', 'min_stake_share', t.min_stake_share, 'stake_threshold', t.stake_threshold) end,
    'odds_cap', t.odds_cap,
    'prizes', coalesce((select jsonb_agg(jsonb_build_object('final_rank', p.final_rank, 'title', p.title) order by p.final_rank) from public.tournament_prizes p where p.tournament_id = t.id), '[]'),
    'member_count', (select count(*) from public.tournament_members m where m.tournament_id = t.id),
    'created_at', t.created_at, 'closed_at', t.closed_at)
  from public.tournaments t where t.id = p_id
    and exists (select 1 from public.tournament_members m where m.tournament_id = t.id and m.user_id = (select auth.uid()));
$$;
comment on function private.tournament_json(uuid) is
  'T1: the Tournament object for a tournament the caller is a member of (null otherwise). Internal helper of create_tournament; '
  'not granted to anyone.';

-- ---- invites
create or replace function private.new_invite_code() returns text
language plpgsql volatile security definer set search_path = '' as $$
declare alphabet constant text := 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'; b bytea := uuid_send(gen_random_uuid()); out text := ''; i int;
begin
  -- 8 characters x 5 bits = 40 random bits, from the random bytes of a version-4 uuid (bytes 0-5, 8-9 carry no fixed bits except 6-7)
  for i in 0..7 loop
    out := out || substr(alphabet, (get_byte(b, case when i < 6 then i else i + 2 end) & 31) + 1, 1);
  end loop;
  return out;
end;
$$;
comment on function private.new_invite_code() is
  'T1: an 8-character invite code from the 32-character alphabet without I, O, 0, 1: 40 random bits.';

create or replace function public.create_invite(p_tournament_id uuid, p_expires_at timestamptz default null,
                                                p_max_uses int default null, p_revoke_others boolean default false)
returns jsonb
language plpgsql volatile security definer set search_path = '' as $$
declare v_uid uuid := (select auth.uid()); t public.tournaments%rowtype; inv public.invites%rowtype; v_try int := 0;
begin
  if v_uid is null then raise exception 'NOT_SIGNED_IN' using errcode = 'insufficient_privilege'; end if;
  perform private.require_terms(v_uid);
  select * into t from public.tournaments x where x.id = p_tournament_id for update;
  if not found or not exists (select 1 from public.tournament_members m where m.tournament_id = t.id and m.user_id = v_uid) then
    perform private.fail('NOT_FOUND', 'no_data_found');
  end if;
  if t.creator_id is distinct from v_uid then perform private.fail('NOT_CREATOR', 'insufficient_privilege'); end if;
  if t.status <> 'open' then perform private.fail('TOURNAMENT_CLOSED', 'restrict_violation'); end if;
  if clock_timestamp() >= t.ends_at then perform private.fail('TOURNAMENT_ENDED', 'restrict_violation'); end if;
  if p_expires_at is not null and p_expires_at <= clock_timestamp() then perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('field', 'expires_at')); end if;
  if p_max_uses is not null and p_max_uses not between 1 and 100 then perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('field', 'max_uses')); end if;
  if (select count(*) from public.invites i where i.tournament_id = t.id) >= 200 then perform private.fail('TOO_MANY_INVITES', 'restrict_violation'); end if;
  if p_revoke_others then
    update public.invites set revoked_at = clock_timestamp() where tournament_id = t.id and revoked_at is null;
  end if;
  loop
    begin
      insert into public.invites (tournament_id, code, created_by, expires_at, max_uses)
      values (t.id, private.new_invite_code(), v_uid, p_expires_at, p_max_uses) returning * into inv;
      exit;
    exception when unique_violation then
      v_try := v_try + 1;
      if v_try > 10 then raise; end if;
    end;
  end loop;
  return jsonb_build_object('invite', jsonb_build_object('id', inv.id, 'code', inv.code, 'link', 'betanalyst://join/' || inv.code,
           'expires_at', inv.expires_at, 'max_uses', inv.max_uses, 'use_count', inv.use_count, 'created_at', inv.created_at),
         'server_time', clock_timestamp());
end;
$$;
comment on function public.create_invite(uuid, timestamptz, int, boolean) is
  'T1: the creator makes an invite code (8 characters, 40 random bits; optional expiry and use limit 1-100). p_revoke_others = true is "New code": '
  'every other active code of the tournament stops working for people who have not joined. At most 200 invites per tournament. Errors: NOT_FOUND '
  '(not a member), NOT_CREATOR, TOURNAMENT_CLOSED, TOURNAMENT_ENDED, INVALID_REQUEST, TERMS_REQUIRED. Rate limit: none here (an edge layer or '
  'the dashboard must limit calls; guessing codes is limited the same way, see join_tournament).';

create or replace function public.revoke_invite(p_invite_id uuid) returns jsonb
language plpgsql volatile security definer set search_path = '' as $$
declare v_uid uuid := (select auth.uid()); inv public.invites%rowtype;
begin
  if v_uid is null then raise exception 'NOT_SIGNED_IN' using errcode = 'insufficient_privilege'; end if;
  select * into inv from public.invites i where i.id = p_invite_id for update;
  if not found or not exists (select 1 from public.tournament_members m where m.tournament_id = inv.tournament_id and m.user_id = v_uid) then
    perform private.fail('NOT_FOUND', 'no_data_found');
  end if;
  if not exists (select 1 from public.tournaments t where t.id = inv.tournament_id and t.creator_id = v_uid) then
    perform private.fail('NOT_CREATOR', 'insufficient_privilege');
  end if;
  update public.invites set revoked_at = coalesce(revoked_at, clock_timestamp()) where id = inv.id returning revoked_at into inv.revoked_at;
  return jsonb_build_object('revoked_at', inv.revoked_at);
end;
$$;
comment on function public.revoke_invite(uuid) is 'T1: the creator revokes one invite. Repeating keeps the first time. Errors: NOT_FOUND, NOT_CREATOR.';

create or replace function public.get_invite(p_tournament_id uuid) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare v_uid uuid := (select auth.uid()); inv public.invites%rowtype;
begin
  if v_uid is null then raise exception 'NOT_SIGNED_IN' using errcode = 'insufficient_privilege'; end if;
  if not exists (select 1 from public.tournament_members m where m.tournament_id = p_tournament_id and m.user_id = v_uid) then
    perform private.fail('NOT_FOUND', 'no_data_found');
  end if;
  select * into inv from public.invites i
   where i.tournament_id = p_tournament_id and i.revoked_at is null and (i.expires_at is null or i.expires_at > clock_timestamp())
     and (i.max_uses is null or i.use_count < i.max_uses)
   order by i.created_at desc, i.id limit 1;
  if not found then return jsonb_build_object('invite', null); end if;
  return jsonb_build_object('invite', jsonb_build_object('id', inv.id, 'code', inv.code, 'link', 'betanalyst://join/' || inv.code,
           'expires_at', inv.expires_at, 'max_uses', inv.max_uses, 'use_count', inv.use_count, 'created_at', inv.created_at));
end;
$$;
comment on function public.get_invite(uuid) is
  'T1, FLOWS 5.1 (open question 23, default): any member of the tournament may read the newest usable invite code to share it; null when there is none. '
  'Non-members get NOT_FOUND.';

create or replace function public.preview_invite(p_code text) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  v_uid uuid := (select auth.uid()); inv public.invites%rowtype; t public.tournaments%rowtype; v_member boolean; v_creator public.profiles%rowtype;
begin
  if v_uid is null then raise exception 'NOT_SIGNED_IN' using errcode = 'insufficient_privilege'; end if;
  select * into inv from public.invites i where i.code = upper(regexp_replace(coalesce(p_code, ''), '\s', '', 'g'));
  if not found or inv.revoked_at is not null or (inv.expires_at is not null and inv.expires_at <= clock_timestamp()) then
    perform private.fail('INVITE_NOT_FOUND', 'no_data_found');
  end if;
  select * into t from public.tournaments x where x.id = inv.tournament_id;
  select * into v_creator from public.profiles p where p.id = t.creator_id;
  if t.creator_id is null or not found or v_creator.deleted_at is not null
     or (inv.created_by is not null and exists (select 1 from public.profiles p where p.id = inv.created_by and p.deleted_at is not null)) then
    perform private.fail('INVITE_NOT_FOUND', 'no_data_found');
  end if;
  v_member := exists (select 1 from public.tournament_members m where m.tournament_id = t.id and m.user_id = v_uid);
  if not v_member then
    -- OQ-13: a block between the caller and the creator looks like a wrong code
    if private.is_blocked_with(t.creator_id) then perform private.fail('INVITE_NOT_FOUND', 'no_data_found'); end if;
    if t.status <> 'open' then perform private.fail('TOURNAMENT_CLOSED', 'restrict_violation'); end if;
    if clock_timestamp() >= t.ends_at then perform private.fail('TOURNAMENT_ENDED', 'restrict_violation'); end if;
    if inv.max_uses is not null and inv.use_count >= inv.max_uses then perform private.fail('INVITE_USED_UP', 'restrict_violation'); end if;
    if (select count(*) from public.tournament_members m where m.tournament_id = t.id) >= 100 then perform private.fail('TOURNAMENT_FULL', 'restrict_violation'); end if;
  end if;
  return jsonb_build_object('tournament_id', t.id, 'already_member', v_member,
    'tournament', jsonb_build_object(
      'name', t.name, 'starts_at', t.starts_at, 'ends_at', t.ends_at, 'status', t.status, 'starting_balance', t.starting_balance,
      'allowed_markets', to_jsonb(t.allowed_markets),
      'competitions', coalesce((select jsonb_agg(jsonb_build_object('id', c.id, 'name', c.name) order by c.name) from public.tournament_competitions tc join public.competitions c on c.id = tc.competition_id where tc.tournament_id = t.id), '[]'),
      'staking_rule', case t.staking_rule when 'none' then jsonb_build_object('type', 'none')
          else jsonb_build_object('type', 'min_share_until_threshold', 'min_stake_share', t.min_stake_share, 'stake_threshold', t.stake_threshold) end,
      'odds_cap', t.odds_cap,
      'prizes', coalesce((select jsonb_agg(jsonb_build_object('final_rank', p.final_rank, 'title', p.title) order by p.final_rank) from public.tournament_prizes p where p.tournament_id = t.id), '[]'),
      'member_count', (select count(*) from public.tournament_members m where m.tournament_id = t.id)),
    'creator_display_name', v_creator.display_name, 'creator_avatar_id', v_creator.avatar_id, 'server_time', clock_timestamp());
end;
$$;
comment on function public.preview_invite(text) is
  'T1, FLOWS 5.2: what the join screen shows before joining: name, creator name and avatar, dates, member count, full rules. Writes nothing. '
  'A wrong, revoked or expired code, a creator who deleted their account, and a block between the caller and the creator all answer INVITE_NOT_FOUND '
  '(no way to tell them apart). A valid code of a closed or ended tournament, a used-up code or a full tournament gives its own error unless the caller '
  'is already a member. Case and spaces in the code are ignored. Errors: INVITE_NOT_FOUND, TOURNAMENT_CLOSED, TOURNAMENT_ENDED, INVITE_USED_UP, TOURNAMENT_FULL.';

-- ---- correct_bet (T7): the creator voids a wrongly settled bet
create or replace function public.correct_bet(p_bet_id uuid, p_action text, p_reason text) returns jsonb
language plpgsql volatile security definer set search_path = '' as $$
declare
  v_uid uuid := (select auth.uid()); b public.bets%rowtype; t public.tournaments%rowtype; last_s public.settlements%rowtype;
  v_reason text := btrim(coalesce(p_reason, '')); v_cid bigint; v_sid bigint; v_change numeric; v_ver int; prev public.corrections%rowtype;
begin
  if v_uid is null then raise exception 'NOT_SIGNED_IN' using errcode = 'insufficient_privilege'; end if;
  if p_action is distinct from 'void_bet' then perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('field', 'action')); end if;
  if char_length(v_reason) not between 3 and 280 then perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('field', 'reason')); end if;
  select * into b from public.bets x where x.id = p_bet_id for update;
  if not found or b.tournament_id is null then perform private.fail('NOT_FOUND', 'no_data_found'); end if;
  select * into t from public.tournaments x where x.id = b.tournament_id for update;
  if not exists (select 1 from public.tournament_members m where m.tournament_id = t.id and m.user_id = v_uid) then perform private.fail('NOT_FOUND', 'no_data_found'); end if;
  if t.creator_id is distinct from v_uid then perform private.fail('NOT_CREATOR', 'insufficient_privilege'); end if;
  select * into prev from public.corrections c where c.bet_id = b.id and c.action = 'void_bet' order by c.id limit 1;
  if found then   -- a repeat reports the first correction and writes nothing
    return jsonb_build_object('bet_id', b.id, 'correction_id', prev.id, 'balance_change', prev.balance_change, 'already_corrected', true);
  end if;
  if t.status <> 'open' then perform private.fail('TOURNAMENT_CLOSED', 'restrict_violation'); end if;
  if b.status not in ('won', 'lost') then perform private.fail('NOT_CORRECTABLE', 'restrict_violation', jsonb_build_object('status', b.status)); end if;
  select * into last_s from public.settlements s where s.bet_id = b.id order by s.version desc limit 1;
  v_ver := last_s.version + 1;
  -- the member ends up with exactly the stake back: the reversal removes the old payout and returns the stake
  v_change := b.stake - coalesce(b.payout, 0);
  insert into public.settlements (bet_id, version, trigger, outcome, final_odds, payout, leg_results, reprice_detail)
  values (b.id, v_ver, 'correction', 'void', 1, b.stake, last_s.leg_results,
          jsonb_build_object('corrected_by', v_uid, 'reason', v_reason, 'previous_outcome', last_s.outcome, 'previous_payout', last_s.payout))
  returning id into v_sid;
  insert into public.corrections (tournament_id, bet_id, actor_id, action, reason, previous_settlement_id, new_settlement_id, balance_change)
  values (t.id, b.id, v_uid, 'void_bet', v_reason, last_s.id, v_sid, v_change) returning id into v_cid;
  insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, bet_id, correction_id, idempotency_key)
  values (t.id, b.user_id, 'reversal', v_change, b.id, v_cid, 'correction:' || v_cid);
  update public.bets set status = 'void', settled_odds = 1, payout = b.stake where id = b.id;
  return jsonb_build_object('bet_id', b.id, 'correction_id', v_cid, 'balance_change', v_change, 'new_status', 'void', 'already_corrected', false);
end;
$$;
comment on function public.correct_bet(uuid, text, text) is
  'T7: the creator of a tournament voids a wrongly settled (won or lost) bet while the tournament is open. In one transaction: a new settlement '
  '(version + 1, trigger correction, outcome void, payout = stake), a corrections row (who, why, previous and new settlement, balance effect), and one '
  'reversal ledger row that leaves the member with exactly the stake back. Corrections and settlements are append-only; the log is readable by all '
  'members once they may see the bet. The creator may correct their own bet (logged like any other). Repeating returns the first correction. '
  'Only void_bet exists (no re-settle). Errors: NOT_FOUND, NOT_CREATOR, NOT_CORRECTABLE (pending, void or cancelled bet), TOURNAMENT_CLOSED, INVALID_REQUEST.';

-- ---- grants: signed-in users call the functions; nothing on schema private
revoke all on function private.require_terms(uuid), private.new_invite_code(), private.tournament_json(uuid) from public, anon, authenticated, service_role;
revoke all on function public.accept_terms(boolean, text), public.create_tournament(uuid, text, timestamptz, timestamptz, int[], numeric, text[], jsonb, numeric, jsonb),
  public.create_invite(uuid, timestamptz, int, boolean), public.revoke_invite(uuid), public.get_invite(uuid), public.preview_invite(text),
  public.correct_bet(uuid, text, text) from public, anon;
grant execute on function public.accept_terms(boolean, text), public.create_tournament(uuid, text, timestamptz, timestamptz, int[], numeric, text[], jsonb, numeric, jsonb),
  public.create_invite(uuid, timestamptz, int, boolean), public.revoke_invite(uuid), public.get_invite(uuid), public.preview_invite(text),
  public.correct_bet(uuid, text, text) to authenticated;


-- ---- place_bet and join_tournament: same bodies as 0001, plus the terms check (and, for join, the block rule). CREATE OR REPLACE keeps grants and comments.
CREATE OR REPLACE FUNCTION public.place_bet(p_client_request_id uuid, p_tournament_id uuid, p_legs jsonb, p_stake numeric, p_expected_odds numeric, p_copied_from_bet_id uuid DEFAULT NULL::uuid)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
declare
  v_uid uuid := (select auth.uid());
  t public.tournaments%rowtype; pr jsonb; v_bal numeric; v_bet public.bets%rowtype; l jsonb; v_id uuid;
  v_min numeric; v_desc text; v_leg_ids jsonb;
begin
  if v_uid is null then raise exception 'NOT_SIGNED_IN' using errcode = 'insufficient_privilege'; end if;
  perform private.require_terms(v_uid);
  if p_client_request_id is null or p_expected_odds is null then
    perform private.fail('INVALID_REQUEST', 'invalid_parameter_value');
  end if;
  -- a retry returns the original bet and writes nothing
  select * into v_bet from public.bets b where b.user_id = v_uid and b.client_request_id = p_client_request_id;
  if found then
    return jsonb_build_object('bet_id', v_bet.id, 'status', v_bet.status, 'odds', v_bet.odds_at_placement, 'stake', v_bet.stake,
      'balance', (select sum(x.amount) from public.ledger_entries x where x.tournament_id = v_bet.tournament_id and x.user_id = v_uid),
      'replayed', true);
  end if;
  if p_tournament_id is not null then
    -- the per-member lock, shared with cancel_bet
    perform 1 from public.tournament_members m where m.tournament_id = p_tournament_id and m.user_id = v_uid for update;
    if not found then perform private.fail('NOT_FOUND', 'no_data_found'); end if;
    select * into t from public.tournaments x where x.id = p_tournament_id;
    if t.status <> 'open' or clock_timestamp() < t.starts_at or clock_timestamp() >= t.ends_at then
      perform private.fail('TOURNAMENT_NOT_OPEN', 'restrict_violation');
    end if;
    -- a second request with the same id may have finished while we waited for the lock
    select * into v_bet from public.bets b where b.user_id = v_uid and b.client_request_id = p_client_request_id;
    if found then
      return jsonb_build_object('bet_id', v_bet.id, 'status', v_bet.status, 'odds', v_bet.odds_at_placement, 'stake', v_bet.stake,
        'balance', (select sum(x.amount) from public.ledger_entries x where x.tournament_id = v_bet.tournament_id and x.user_id = v_uid),
        'replayed', true);
    end if;
  end if;
  pr := private.price_legs(v_uid, p_tournament_id, p_legs);
  if round(p_expected_odds, 4) <> (pr->>'odds')::numeric then
    perform private.fail('ODDS_CHANGED', 'restrict_violation', jsonb_build_object('price', pr));
  end if;
  if p_stake is not null and (p_stake <= 0 or p_stake <> round(p_stake, 2) or p_stake > 1000000000) then
    perform private.fail('INVALID_STAKE', 'invalid_parameter_value');
  end if;
  if p_tournament_id is not null then
    if p_stake is null then perform private.fail('INVALID_STAKE', 'invalid_parameter_value'); end if;
    select coalesce(sum(x.amount), 0) into v_bal from public.ledger_entries x where x.tournament_id = t.id and x.user_id = v_uid;
    if p_stake > v_bal then
      perform private.fail('INSUFFICIENT_BALANCE', 'restrict_violation', jsonb_build_object('balance', v_bal));
    end if;
    if t.staking_rule = 'min_share_until_threshold' and v_bal < t.stake_threshold then
      v_min := (ceil(t.min_stake_share * v_bal * 100) / 100)::numeric(14,2);
      if p_stake < v_min then
        perform private.fail('STAKE_BELOW_MINIMUM', 'restrict_violation', jsonb_build_object('min_stake', v_min, 'balance', v_bal));
      end if;
    end if;
  end if;
  if p_copied_from_bet_id is not null and not private.can_see_bet(p_copied_from_bet_id) then
    perform private.fail('NOT_FOUND', 'no_data_found');
  end if;

  select string_agg(x->>'fixture_label' || ': ' || (x->>'market') || ' ' || (x->>'selection') || coalesce(' ' || (x->>'line'), ''), '; ' order by (x->>'leg_no')::int)
    into v_desc from jsonb_array_elements(pr->'legs') x;
  begin
    insert into public.bets (user_id, tournament_id, client_request_id, description, stake, combined_probability, uncapped_odds,
                             odds_at_placement, odds_capped, pricing_detail, copied_from_bet_id)
    values (v_uid, p_tournament_id, p_client_request_id, coalesce(v_desc, ''), p_stake, (pr->>'combined_probability')::double precision,
            (pr->>'uncapped_odds')::numeric, (pr->>'odds')::numeric, (pr->>'odds_capped')::boolean,
            jsonb_build_object('groups', pr->'groups', 'odds_cap', pr->'odds_cap'), p_copied_from_bet_id)
    returning id into v_id;
  exception when unique_violation then
    select * into v_bet from public.bets b where b.user_id = v_uid and b.client_request_id = p_client_request_id;
    return jsonb_build_object('bet_id', v_bet.id, 'status', v_bet.status, 'odds', v_bet.odds_at_placement, 'stake', v_bet.stake,
      'balance', null, 'replayed', true);
  end;
  for l in select * from jsonb_array_elements(pr->'legs') loop
    insert into public.bet_legs (bet_id, leg_no, fixture_id, fixture_label, kickoff_at_placement, market, selection, line,
                                 price_group, pricing_source, margin_applied, probability_at_placement, odds_at_placement,
                                 forecast_id, odds_snapshot_id)
    values (v_id, (l->>'leg_no')::int, (l->>'fixture_id')::bigint, l->>'fixture_label', (l->>'kickoff_at')::timestamptz,
            (l->>'market')::public.market_type, l->>'selection', nullif(l->>'line', '')::numeric, (l->>'price_group')::int,
            (l->>'pricing_source')::public.pricing_source, (l->>'margin_applied')::numeric, (l->>'probability')::double precision,
            (l->>'odds')::numeric, nullif(l->>'forecast_id', '')::bigint, nullif(l->>'odds_snapshot_id', '')::bigint);
  end loop;
  if p_tournament_id is not null then
    insert into public.ledger_entries (tournament_id, user_id, entry_type, amount, bet_id, idempotency_key)
    values (p_tournament_id, v_uid, 'stake', -p_stake, v_id, 'stake:' || v_id);
  end if;
  return jsonb_build_object('bet_id', v_id, 'status', 'pending', 'odds', (pr->>'odds')::numeric, 'uncapped_odds', (pr->>'uncapped_odds')::numeric,
    'odds_capped', (pr->>'odds_capped')::boolean, 'stake', p_stake, 'legs', pr->'legs', 'groups', pr->'groups',
    'balance', case when p_tournament_id is not null then v_bal - p_stake end, 'replayed', false);
end;
$function$;

CREATE OR REPLACE FUNCTION public.join_tournament(p_code text)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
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
  -- F-4: a tournament whose creator deleted their account issues no new members; same answer as a wrong code
  if t.creator_id is null or exists (select 1 from public.profiles p where p.id = t.creator_id and p.deleted_at is not null)
     or (inv.created_by is not null and exists (select 1 from public.profiles p where p.id = inv.created_by and p.deleted_at is not null)) then
    perform private.fail('INVITE_NOT_FOUND', 'no_data_found');
  end if;
  select m.joined_at into v_joined from public.tournament_members m where m.tournament_id = t.id and m.user_id = v_uid;
  if found then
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
$function$;
