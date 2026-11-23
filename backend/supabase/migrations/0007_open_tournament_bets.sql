-- 0007: tournament bets are visible to fellow members as soon as they are placed (owner decision of 23 Nov 2026), so members can
-- see what others bet and copy a bet before its matches kick off. Replaces the leg-by-leg reveal of the 15 Nov decision (S2).
-- Only private.bet_visibility changes; every reader (bets_read, bet_legs_read, settlements_read, get_visible_bets, shares) goes
-- through it, so they all follow. Cancelled bets stay hidden from others; practice bets still need a feed share.

create or replace function private.bet_visibility(p_bet_id uuid) returns text
language sql stable security definer set search_path = '' as $$
  select case
           -- the owner always sees their own bet in full
           when b.user_id = (select auth.uid()) then 'full'
           -- T4: a cancelled bet is never shown to anyone else
           when b.status = 'cancelled' then 'none'
           -- a tournament bet: every member of that tournament, from placement (decision of 23 Nov)
           when b.tournament_id is not null then case when private.is_member(b.tournament_id) then 'full' else 'none' end
           -- a practice bet: S1/S4/A4 readers of a live feed share
           when exists (select 1 from public.shares s
                        join public.profile_settings ps on ps.user_id = s.user_id
                        where s.bet_id = b.id and s.audience = 'feed'
                          and s.revoked_at is null and ps.sharing_enabled)
                and private.shares_tournament_with(b.user_id)
                and not private.is_blocked_with(b.user_id) then 'full'
           else 'none'
         end
  from public.bets b
  where b.id = p_bet_id;
$$;
comment on function private.bet_visibility(uuid) is
  'The one place that decides how much of a bet the caller may read. Decision of 23 Nov 2026: a tournament bet is readable in full '
  'by every member of that tournament from the moment it is placed (so it can be copied); before, it opened leg by leg at kickoff. '
  'Cancelled bets: owner only. Practice bets: owner, and readers of a live feed share (S1, S4, A4). full or none; partial is no '
  'longer produced.';

comment on policy bets_read on public.bets is
  'The owner always; fellow members of the bet''s tournament from placement (decision of 23 Nov 2026); feed shares for practice '
  'bets. No write policy exists: T3, T4.';
comment on policy bet_legs_read on public.bet_legs is
  'Every leg of a bet the caller may read (private.bet_visibility): fellow tournament members from placement (23 Nov 2026).';
