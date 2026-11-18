-- 0006: terms enforcement ON, competitions.display_order.
-- Additive and idempotent (0001 to 0005 are deployed and checksummed). No table, no policy, no function is added or changed:
-- private.require_terms (0003) keeps its behaviour. One column is added.

-- ---- 1. terms enforcement on (owner approved: the app calls accept_terms; terms screen version '1' accepted)
-- Existing app_config row: switched on. Fresh databases: the column default is now true as well.
alter table public.app_config alter column terms_enforced set default true;
update public.app_config set terms_enforced = true where terms_enforced is distinct from true;
comment on column public.app_config.terms_enforced is
  'A1: when true (the default since 0006), place_bet, join_tournament, create_tournament and create_invite answer TERMS_REQUIRED until the '
  'caller has called accept_terms for the current terms_version. accept_terms and every read stay open. Can be switched off for an emergency '
  'with: update public.app_config set terms_enforced = false.';

-- ---- 2. competitions.display_order: the app orders the Matches list by competition (ascending; null counts as 20)
alter table public.competitions add column if not exists display_order smallint;
comment on column public.competitions.display_order is
  'P1: base sort position of a competition in the app''s Matches list, ascending: -3 Champions League, -2 Europa League, -1 Conference League '
  '(the app shows the European cups first only on days they are played), 1 LaLiga, 2 Premier League, 3 Serie A, 4 Bundesliga, 5 Ligue 1, '
  '6 Primeira Liga, 7 Eredivisie, 8 Belgian Pro League, 9 Turkish Super Lig, 10 Greek Super League, 11 Romanian SuperLiga, 20 everything else. '
  'Null (a competition added later) is treated as 20 by the app. Written by the server only; readable by authenticated (table grant of 0001).';

-- backfill: only rows still null (a value set by hand is kept). By api_football_id where set, else by name.
with m(api_id, regex, ord) as (values
  (2,   '^UEFA Champions League', -3), (3, '^UEFA Europa League', -2), (848, '^UEFA (Europa )?Conference League', -1),
  (140, '^La ?Liga$', 1), (39, '^Premier League$', 2), (135, '^Serie A$', 3), (78, '^Bundesliga$', 4), (61, '^Ligue 1$', 5),
  (94,  '^Primeira Liga$', 6), (88, '^Eredivisie$', 7), (144, '^(Belgian Pro League|Jupiler Pro League)', 8), (203, '^(Turkish )?S[uü]per Lig', 9),
  (197, '^Greek Super League$', 10), (283, '^Romanian SuperLiga$', 11))
update public.competitions c set display_order = m.ord::smallint
  from m
 where c.display_order is null
   and (c.api_football_id = m.api_id
        or (c.api_football_id is null and c.name ~* m.regex
            and (m.ord not in (-3, -2, -1) or c.is_international)
            and (m.ord in (-3, -2, -1) or not c.is_international)));

-- everything else (Championship, Denmark, Sweden, Norway, Nations League, qualifiers, AFCON ...): 20
do $$
declare r record;
begin
  for r in select id, name, api_football_id from public.competitions where display_order is null order by id loop
    raise notice '0006: competition % (%, api_football_id %) matched no listed league: display_order 20', r.id, r.name, r.api_football_id;
  end loop;
  update public.competitions set display_order = 20 where display_order is null;
end $$;
