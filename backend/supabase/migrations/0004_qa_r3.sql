-- 0004: QA round 3 (docs/v2/qa/REVIEW_P1_R3.md). Additive and idempotent; 0001-0003 are deployed and not edited.
--  M-1  a total_goals line must be x.5, a multiple of 0.5 that is not a whole number (no push rule exists; so the stored numeric(4,1) line is exactly the line that was priced and
--       settles the way it was priced); the duplicate-leg key uses the stored form (2 and 2.0 are the same leg).
--  L-2  lines are restricted to the grid's market lines 0.5 to 4.5; 'over 4.5' no longer gets a misleading CONTRADICTORY_LEGS
--       and 'under 5.5' no longer prices at the 1.01 floor: both are INVALID_REQUEST (detail leg_no) now.
--  L-1  odds that would overflow numeric(14,4) / numeric(12,4) are limited before the insert, so five legs at the odds cap place
--       with the cap instead of failing with a raw "numeric field overflow".
--  L-3  clients lose three ledger columns the app does not read: idempotency_key, settlement_id, correction_id.

CREATE OR REPLACE FUNCTION private.price_legs(p_uid uuid, p_tournament_id uuid, p_legs jsonb)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
declare
  cfg public.app_config%rowtype;
  t public.tournaments%rowtype;
  v_n int; l jsonb; i int; v_market public.market_type; v_sel text; v_line numeric; v_side text;
  v_fx public.fixtures%rowtype; v_keys text[] := '{}'; v_key text;
  v_fixture_ids bigint[] := '{}'; v_grp int;
  legs_out jsonb := '[]'; groups_out jsonb := '[]';
  g record; v_fc public.forecasts%rowtype; v_odds_row public.odds_snapshots%rowtype;
  v_glegs jsonb; v_p numeric; v_leg_p numeric; v_price numeric; v_src text; v_odds numeric; v_margin numeric;
  v_comb_p numeric := 1; v_uncapped numeric := 1; v_cap numeric; v_final numeric;
  v_path text[]; v_label text; v_ln int[];
begin
  select * into cfg from public.app_config;
  v_n := case when jsonb_typeof(p_legs) = 'array' then jsonb_array_length(p_legs) else 0 end;
  if v_n = 0 then perform private.fail('NO_LEGS', 'invalid_parameter_value'); end if;
  if v_n > cfg.max_legs then
    perform private.fail('TOO_MANY_LEGS', 'invalid_parameter_value', jsonb_build_object('max_legs', cfg.max_legs));
  end if;
  if p_tournament_id is not null then
    select * into t from public.tournaments x where x.id = p_tournament_id;
    if not found or not exists (select 1 from public.tournament_members m where m.tournament_id = p_tournament_id and m.user_id = p_uid) then
      perform private.fail('NOT_FOUND', 'no_data_found');
    end if;
    v_cap := t.odds_cap;
  else
    v_cap := cfg.default_odds_cap;
  end if;

  -- 1. validate each leg and its fixture
  if to_regclass('pg_temp.slip') is null then
    create temp table slip (leg_no int, fixture_id bigint, market public.market_type, selection text,
      line numeric, team_side text, grp int, fixture_label text, kickoff timestamptz) on commit drop;
  end if;
  delete from pg_temp.slip;
  for i in 1..v_n loop
    l := p_legs->(i - 1);
    begin
      v_market := (l->>'market')::public.market_type;
      v_sel := l->>'selection';
      v_line := nullif(l->>'line', '')::numeric;
      v_side := nullif(l->>'team_side', '');
    exception when others then
      perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('leg_no', i));
    end;
    if (l->>'fixture_id') is null or (l->>'fixture_id') !~ '^[0-9]+$' then
      perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('leg_no', i));
    end if;
    if not (case v_market
              when 'match_result' then v_sel in ('1', 'X', '2') and v_line is null
              when 'double_chance' then v_sel in ('1X', '12', 'X2') and v_line is null
              when 'btts' then v_sel in ('yes', 'no') and v_line is null
              when 'total_goals' then v_sel in ('over', 'under') and v_line is not null and v_line >= 0.5 and v_line <= 4.5
                                     and (v_line - 0.5) = floor(v_line - 0.5)
              else false end) or v_side is not null then
      if v_market in ('goalkeeper_saves', 'offsides') then
        perform private.fail('MARKET_UNAVAILABLE', 'restrict_violation', jsonb_build_object('leg_no', i));
      end if;
      perform private.fail('INVALID_REQUEST', 'invalid_parameter_value', jsonb_build_object('leg_no', i));
    end if;
    v_key := (l->>'fixture_id') || '|' || v_market || '|' || v_sel || '|' || coalesce((v_line::numeric(4,1))::text, '');
    if v_key = any (v_keys) then
      perform private.fail('DUPLICATE_LEG', 'invalid_parameter_value', jsonb_build_object('leg_nos', jsonb_build_array(array_position(v_keys, v_key), i)));
    end if;
    v_keys := v_keys || v_key;
    select * into v_fx from public.fixtures f where f.id = (l->>'fixture_id')::bigint;
    if not found then perform private.fail('NOT_FOUND', 'no_data_found'); end if;
    -- kickoff lock against the real clock; a postponed or cancelled fixture cannot be bet on
    if v_fx.status <> 'scheduled' or v_fx.started_at is not null or v_fx.kickoff_at <= clock_timestamp() then
      perform private.fail('FIXTURE_STARTED', 'restrict_violation', jsonb_build_object('leg_no', i, 'fixture_id', v_fx.id));
    end if;
    if p_tournament_id is not null then
      if not (v_market = any (t.allowed_markets)) then
        perform private.fail('MARKET_NOT_ALLOWED', 'restrict_violation', jsonb_build_object('leg_no', i));
      end if;
      if not exists (select 1 from public.tournament_competitions tc
                     where tc.tournament_id = t.id and tc.competition_id = v_fx.competition_id) then
        perform private.fail('COMPETITION_NOT_ALLOWED', 'restrict_violation', jsonb_build_object('leg_no', i));
      end if;
      if v_fx.kickoff_at < t.starts_at or v_fx.kickoff_at > t.ends_at then
        perform private.fail('FIXTURE_OUTSIDE_TOURNAMENT', 'restrict_violation', jsonb_build_object('leg_no', i));
      end if;
    end if;
    if not (v_fx.id = any (v_fixture_ids)) then v_fixture_ids := v_fixture_ids || v_fx.id; end if;
    insert into pg_temp.slip values (i, v_fx.id, v_market, v_sel, v_line, v_side, array_position(v_fixture_ids, v_fx.id),
      (select ht.name || ' v ' || at.name from public.teams ht, public.teams at where ht.id = v_fx.home_team_id and at.id = v_fx.away_team_id),
      v_fx.kickoff_at);
  end loop;

  -- 2. price each fixture group
  for g in select s.grp, s.fixture_id from pg_temp.slip s group by s.grp, s.fixture_id order by s.grp loop
    select * into v_fc from public.forecasts f
     where f.fixture_id = g.fixture_id and f.kind = 'blend' and f.scoreline_table is not null
     order by f.created_at desc, f.id desc limit 1;
    if not found then
      perform private.fail('MARKET_UNAVAILABLE', 'restrict_violation',
        jsonb_build_object('leg_no', (select min(s.leg_no) from pg_temp.slip s where s.grp = g.grp)));
    end if;
    -- freshness (D4, D5): no fresh market odds row, no bet on this fixture
    if not public.odds_are_fresh(g.fixture_id) then
      perform private.fail('ODDS_STALE', 'restrict_violation', jsonb_build_object('fixture_id', g.fixture_id));
    end if;
    select * into v_odds_row from public.odds_snapshots o
     where o.fixture_id = g.fixture_id and o.bookmaker = 'market' order by o.last_seen_at desc, o.id desc limit 1;
    select jsonb_agg(jsonb_build_object('market', s.market, 'selection', s.selection, 'line', s.line) order by s.leg_no),
           array_agg(s.leg_no order by s.leg_no)
      into v_glegs, v_ln from pg_temp.slip s where s.grp = g.grp;
    v_p := private.grid_joint(v_fc.scoreline_table, v_glegs);
    if v_p = 0 then
      perform private.fail('CONTRADICTORY_LEGS', 'restrict_violation',
        jsonb_build_object('leg_nos', to_jsonb(v_ln), 'fixture_id', g.fixture_id));
    end if;
    v_src := 'model'; v_margin := cfg.model_margin; v_odds := null;
    if array_length(v_ln, 1) = 1 then
      select s.market, s.selection, s.line into v_market, v_sel, v_line from pg_temp.slip s where s.grp = g.grp;
      v_path := case v_market when 'total_goals' then array[v_market::text, v_line::text, v_sel] else array[v_market::text, v_sel] end;
      v_odds := nullif(v_odds_row.prices #>> v_path, '')::numeric;
      if v_odds is not null and v_odds >= 1 then v_src := 'bookmaker'; v_margin := 0; v_price := v_odds; end if;
    end if;
    if v_src = 'model' then
      v_price := round(least(greatest(1.01, (1 / v_p) * (1 - cfg.model_margin)), 99999999), 4);
    end if;
    v_comb_p := v_comb_p * v_p;
    v_uncapped := v_uncapped * v_price;
    groups_out := groups_out || jsonb_build_object('price_group', g.grp, 'fixture_id', g.fixture_id, 'pricing_source', v_src,
      'leg_nos', to_jsonb(v_ln), 'probability', v_p, 'odds', v_price, 'margin_applied', v_margin,
      'forecast_id', v_fc.id, 'odds_snapshot_id', case when v_src = 'bookmaker' then v_odds_row.id end);
  end loop;

  -- 3. legs: each leg's own probability and the price of its group
  for g in select s.* from pg_temp.slip s order by s.leg_no loop
    v_leg_p := private.grid_joint((select f.scoreline_table from public.forecasts f
                                    where f.id = (select (gr->>'forecast_id')::bigint from jsonb_array_elements(groups_out) gr where (gr->>'price_group')::int = g.grp)),
                                  jsonb_build_array(jsonb_build_object('market', g.market, 'selection', g.selection, 'line', g.line)));
    legs_out := legs_out || jsonb_build_object('leg_no', g.leg_no, 'fixture_id', g.fixture_id, 'fixture_label', g.fixture_label,
      'kickoff_at', g.kickoff, 'market', g.market, 'selection', g.selection, 'line', g.line, 'price_group', g.grp,
      'probability', v_leg_p,
      'pricing_source', (select gr->>'pricing_source' from jsonb_array_elements(groups_out) gr where (gr->>'price_group')::int = g.grp),
      'margin_applied', (select (gr->>'margin_applied')::numeric from jsonb_array_elements(groups_out) gr where (gr->>'price_group')::int = g.grp),
      'forecast_id', (select (gr->>'forecast_id')::bigint from jsonb_array_elements(groups_out) gr where (gr->>'price_group')::int = g.grp),
      'odds_snapshot_id', (select (gr->>'odds_snapshot_id')::bigint from jsonb_array_elements(groups_out) gr where (gr->>'price_group')::int = g.grp),
      'odds', case when (select jsonb_array_length(gr->'leg_nos') from jsonb_array_elements(groups_out) gr where (gr->>'price_group')::int = g.grp) = 1
                   then (select (gr->>'odds')::numeric from jsonb_array_elements(groups_out) gr where (gr->>'price_group')::int = g.grp)
                   else round(least(greatest(1.01, (1 / v_leg_p) * (1 - cfg.model_margin)), 99999999), 4) end);
  end loop;

  v_uncapped := round(least(v_uncapped, 9999999999), 4);   -- 0004: fits numeric(14,4); the cap below applies to the real product
  v_final := round(least(v_uncapped, v_cap), 4);
  return jsonb_build_object('legs', legs_out, 'groups', groups_out,
    'combined_probability', v_comb_p, 'uncapped_odds', v_uncapped, 'odds', v_final,
    'odds_capped', v_uncapped > v_cap, 'odds_cap', v_cap);
end;
$function$;

revoke select (idempotency_key, settlement_id, correction_id) on public.ledger_entries from authenticated;
