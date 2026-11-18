# Bet Analyst v2 — PRD (repository copy)

Approved by the owner on 13 Nov 2026. The living version is the owner's Claude doc
"Bet Analyst v2 — PRD and implementation plan"; this copy is what agents work from.
If the two disagree, stop and ask the project manager.

## What v2 is

v1.3 (this repository's baseline) is a single-user, on-device Android app with user-entered
provider keys. v2 turns it into a small multi-user service: shared predictions,
invite-only virtual-money tournaments, a bet builder, and shareable bets.

## Goals

- One shared set of calibrated probabilities, with reasoning, for every covered fixture.
- A bet builder with a correct combined probability, including correlated legs in one match.
- Invite-only virtual-money tournaments with balances kept on the server.
- Sharing and copying of bets between users.
- An assistant that adapts what it shows to each user without changing probabilities.
- Running cost of 20–30 euros a month for tens of users.

## Non-goals

- No real money, no prizes with real-world value, no links or ads for bookmakers.
- No promise to beat the bookmaker (target: match the market, be well calibrated).
- No iOS, no public store release in this version; nothing may block either later.
- No photo uploads, comments, chat, live in-play betting or push notifications.

## Decisions

| Topic | Decision |
| --- | --- |
| Audience | Friends first (direct install), built so it can go public |
| Platform | Android only; stay on Kotlin and Compose; keep v1.3 code base |
| Backend | Managed backend on a free tier (Supabase assumed); no servers to run |
| Learning | Shared server model, plus the v1.3 on-device learning model is KEPT as a headline feature (owner, 16 Nov 22:26). How the two combine is open: see decision D1 below |
| Personalisation | Changes ordering, stake suggestions and wording only; never probabilities |
| Markets, first release | Match result, double chance, over/under goals, both teams to score |
| Extra markets | Goalkeeper saves and offsides if phase 0 confirms data. Throw-ins and free kicks are skipped unless the paid feed or a free source carries them |
| Builder pricing | Bookmaker odds for multi-match legs that have them; model price less a 5% margin for same-match combinations and model-only markets |
| Builder size | Up to 20 legs in total; combined odds capped per tournament, default 500 to 1 |
| Tournaments | Any user creates; invite-only; virtual prizes; all rules set by the creator at creation |
| Bet visibility | Tournament bets visible to others at kickoff; other bets at once; copies take current odds |
| Avatars | Preset avatars only |
| Sharing switch (S4) | Turning sharing off stops feed posts and links only; tournament members always see each other's tournament bets from kickoff |
| Bets outside tournaments | Practice bets: no balance, settled automatically, private unless shared, excluded from the lifetime record |
| Virtual prizes | A title typed by the creator per final rank, shown as a trophy on the winner's profile; no balance value |
| Copying tournament bets | Known limit, accepted for now: tournament bets appear at kickoff and copies drop kicked-off legs, so copying mainly serves practice bets |
| Signing | Automated builds are signed with one fixed key so they install over the previous build |
| Decisions of 15 Nov | Google sign-in only; cancel before kickoff allowed; per-leg reveal; hidden bets show a count only; deleted accounts are anonymised in tournaments |
| Decisions of 16 Nov (evening) | One leaderboard for everyone; shown balances leave out stakes on bets that have not kicked off, and each user sees their own spendable balance separately. At a bet's first kickoff others see the stake and the number of hidden picks; combined odds and payout only at the last kickoff. If a tournament's creator deletes their account the tournament runs to its end with no creator: no corrections, no new invites. Practice bets can be cancelled before kickoff. A postponed match counts as not kicked off |
| Team images | Club badge or country flag shown with every match (M6). Not yet in v1.3 data; phase 0 data check confirms the feed supplies them. Rights to show official badges must be checked before any public release |
| Budget | About 26 euros a month: API-Football Pro (about $19) + 8 euro cap on Claude API; everything else free tier |
| Pilot first (16 Nov) | No paid data subscription until a pilot works. The pilot runs phases 1 and 2 on the free sources v1.3 already uses (The Odds API free tier, football-data.org, API-Football free plan). Consequences: fewer competitions and slower odds refresh (500 odds credits a month); no injuries, lineups or match statistics, so no saves or offsides markets and a thinner match analysis. The subscription decision is taken at the end of phase 2 |
| Owner's phone | Samsung Galaxy S22 Ultra, Android 16, One UI 8.0 |
| Settlement | Automatic; a leg with no result data after 48 hours is voided and the bet re-priced |

## Coverage (22 competitions)

- Top leagues (14): England, France, Germany, Italy, Spain, Portugal, Belgium, Netherlands,
  Romania, Turkey, Greece, Denmark, Sweden, Norway
- English Championship
- Champions League, Europa League, Conference League
- Nations League, World Cup qualifiers, Africa Cup of Nations, Africa Cup of Nations qualifiers

## Requirements

### Accounts and profiles
- **A1.** Sign in with Google. Age confirmation (18+) and acceptance of terms at sign-up. (Email-link sign-in dropped 15 Nov: the backend free tier cannot send it.)
- **A2.** Profile: display name, preset avatar, lifetime record (bets, hit rate, return, tournaments won).
- **A3.** A user can delete their account and data from inside the app. Their bets in tournaments are kept but anonymised ("Deleted user") so other members' leaderboards and history stay intact.
- **A4.** A user can block and report another user. Reports reach the admin.

### Matches and predictions
- **M1.** List upcoming fixtures for covered competitions with bookmaker odds and fetch time.
- **M2.** Match detail shows model probability, bookmaker implied probability and the gap, per market.
- **M3.** Match detail shows reasoning: form, ratings, injuries and lineups where available, and a short written analysis.
- **M4.** A pick below break-even keeps the v1.3 "Below break-even" warning.
- **M5.** Every probability shown is the same for every user.
- **M6.** Wherever a match or team is shown, show the club's official badge, or the country flag for international competitions. Images come from the data feed and are cached; a neutral placeholder shows when none is available. (Added by the owner 13 Nov.)

### Bet builder
- **B1.** Single-match builder (several legs in one match) or multi-match builder, up to 20 legs in total.
- **B2.** Show each leg's probability, the combined probability and the payout odds.
- **B3.** Legs in the same match are priced from one joint model of the match, not by multiplying leg probabilities.
- **B4.** Contradictory legs are rejected with a plain message.
- **B5.** Payout odds: bookmaker odds for multi-match legs that have them; model price less a margin (default 5%) otherwise.
- **B6.** Combined odds are capped per tournament (default 500 to 1).

### Tournaments
- **T1.** Any user creates a tournament and invites others by code or link. Invite-only.
- **T2.** Creator sets at creation only: name, dates, competitions, starting balance, allowed markets, staking rule (none, or a minimum share of balance until a threshold), odds cap, virtual prizes per final rank.
- **T3.** Balances, bets and settlement live on the server. The app cannot change a balance directly.
- **T4.** A bet records the odds at placement and locks at kickoff by server time. Until the first leg kicks off the owner can cancel it and the stake is returned.
- **T5.** Settlement is automatic from the results feed. A leg with no result data after 48 hours is voided and the bet re-priced without it.
- **T6.** Leaderboard by balance, with return and hit rate. Prizes credited when the tournament closes.
- **T7.** The creator can void a wrongly settled bet. Every correction is logged and visible to all members.

### Sharing and copying
- **S1.** A user shares any bet to a feed seen by their tournament members, or by link.
- **S2.** Tournament bets become visible to others leg by leg, each leg at its own kickoff. Before that, others see only that a bet exists (a count), never its legs or stake; the leaderboard must not reveal a hidden stake. Practice bets are private unless shared.
- **S3.** "Copy" loads the same legs into the copier's builder at current odds. Legs that have kicked off are dropped.
- **S4.** A user can turn off copying of their bets, or sharing altogether.

### Assistant and settings
- **P1.** Settings: risk appetite, favourite leagues and teams, preferred markets, stake style, free-text note up to 500 characters.
- **P2.** The assistant uses settings and the user's betting history to order picks, suggest stakes within tournament rules, and word explanations.
- **P3.** The assistant shows each user their own patterns: results by market, by odds range, and where they bet against the model.
- **P4.** A user can ask the assistant to price any builder (B2 plus a written explanation).
- **P5.** A user can see and reset what the assistant has learned about them.

## Prediction system

| Part | Job | Learning |
| --- | --- | --- |
| Shared model | Scoreline probability table per match; every goal market and builder is read from it | Weekly retrain on finished matches; model-versus-market blend weight refitted on settled results |
| Match analyst (Claude API) | Reads injuries, lineups, form, team news close to kickoff; writes the reasoning | Its adjustment is a logged shadow forecast; it changes shown probabilities only after it beats the base model |
| Personal assistant | Orders picks, suggests stakes, explains, reports the user's patterns | From settings and history; never changes a probability |

- Count markets (saves, offsides, later corners and cards): simple per-team count model from rolling
  match statistics; model-priced with the margin; offered only in leagues with reliable statistics.
- Match analyst: one analysis per fixture, stored and served to all; research only for fixtures in an
  active tournament or opened by a user, within 48 hours of kickoff, under the monthly cap.
- Scoring: every forecast stored before kickoff with closing odds; weekly report of log loss and
  calibration for model, market, blend and shadow forecast, per competition.

## Architecture

- Android app: screens, local read cache, unsent bet slip. Holds no provider keys; cannot change a balance.
- Backend (managed, free tier): accounts and per-user access rules; database (fixtures, forecasts,
  bets, append-only ledger); server functions (place bet, price builder, settle, scheduled fetches).
- Model jobs: run from this repository on a schedule; weekly retrain, daily forecasts, scoring reports.
- Providers, called server-side only: API-Football (fixtures, results, statistics, injuries, odds),
  Claude API (match analysis, capped), The Odds API free tier (cross-check).

## Compliance and safety

- No purchases, cash-out, real-world prizes, bookmaker links or ads.
- Adults only; clear statement that this is a simulation with virtual money.
- User content (names, shared bets): terms of use, in-app report and block.
- Personal data: store the minimum, explain profiling plainly, allow reset (P5) and deletion (A3).
- No provider key ships in the app.
- Bets are priced, locked and settled on the server.
- No notifications that urge betting; the pattern report shows losses as plainly as wins.

## Success measures

| Measure | Target |
| --- | --- |
| Blend log loss on club matches with odds | At or below the bookmaker's over a rolling 500 matches |
| Calibration | Within 3 points in each probability band |
| Settlement | 99% of bets settled within 3 hours of full time, no manual balance edits |
| Builder maths | Server prices match the reference implementation to 1e-6 on golden cases |
| Consistency | Two accounts see identical probabilities for the same fixture |
| Cost | 30 euros a month or less |

## Added 16 Nov (22:26): owner decisions on the pilot data plan

- D1 REVERSED: the v1.3 on-device predictive/learning model is NOT retired. The learning AI is a main feature. Supersedes the "per-phone learning is retired" line and conflicts with "two accounts see identical probabilities" and "personalisation never changes probabilities". Open design question for Model, Backend and UX: how the on-device model's output sits beside the server forecast (own labelled row, never replacing the shared number, vs. feeding the blend). Default until decided: show both, labelled; shared server probability stays what bets are priced from.
- D2 Pinnacle if listed, else median of the others. D3 blend 0.70 fixed in pilot. D4 odds freshness 36 h. D5 no-odds fixtures model-only, singles closed. D6 double chance and BTTS at model price. D8 league/group matches only until extra time is checked. D9 spend the ~79 spare credits on manual runs and retries. All accepted.
- D7 (discard v1.3 learning data): moot while the on-device model stays; its learning data is kept.

## Added 16 Nov (22:31): on-device model decision

- D1 settled: Option A from docs/v2/model/HYBRID_OPTIONS.md. The app shows a "Shared forecast" and a labelled "My model" (the v1.3 on-device learning model, kept) side by side. Bets are always priced from the server grid, never from a phone. Built so it can later move to Option B. Option C not built now. Owner accepted: phone numbers differ from v1.3 (form engine cannot run on the phone); "My model" unavailable for Romania and Africa Cup, weaker in the 11 limited competitions. Label wording to be settled with UX. Scoring report after 2-3 months of pilot decides whether any learning layer beats the fixed 0.70 blend.

## Added 17 Nov (00:16): UX polish decisions (owner)
D1 gap wording: "Gap: +4 points" with a help sheet (no "value"/"EDGE"). D2 final builder button: "Place bet". D3 match card: two stacked rows, Shared forecast then My model. D4 Scan: merge fully into one Matches tab. D5 first run: app intro, sign in, tournament, matches; API keys under Advanced. D6 theme: follow the phone. Plan: docs/v2/ux/POLISH_PLAN.md (Must M1-M5 first, then Should S1-S6).

## Added 17 Nov (14:20): themes
Selectable colour themes are in scope (replaces D6 "follow the phone"): Pitch (default), Midnight, Graphite, Daylight, Sunrise, Follow phone. Settings > Appearance, stored on the phone only. Contrast 4.5:1 body / 3:1 large, tested; forecasts stay distinguishable by lightness and label, never by hue alone.

---
## 17 Nov 21:14 — Owner decision: terms wording approved
The owner approved the interim friends-only terms wording (COPY C28 / C2: age confirmation plus five plain lines of terms, no separate Terms of use / Privacy documents). A lawyer-reviewed version is required before any public release. `app_config.terms_enforced` is switched on by the PM after the owner's own account has passed the terms screen once on a phone.

---
## 18 Nov 15:57 — Owner decision: API-Football Pro subscription taken (1 year)
The owner now has a 1-year API-Football Pro subscription. The pilot-before-paying condition is closed. The key is stored only as the environment secret API_FOOTBALL_KEY in the GitHub 'production' environment (never in the app, never in a repository-level secret). Consequences to plan (see docs/v2/model/API_FOOTBALL_PLAN.md once written): API-Football becomes the primary source for fixtures, teams/logos, bookmaker quotes (incl. double chance, BTTS, goal lines) and later injuries/lineups; The Odds API and football-data.org stay as fallback until coverage per competition is verified with the data-check; the Odds API credit governor no longer limits quotes; the scheduled runs stay at max 4 a day inside 12:00-20:00 CET unless the owner changes it; image hosts for badges must be added to the app allow-list only after the real hosts are observed.

## Updated 18 Nov: name, profile, themes
Product name is **Match Analyst** (user-visible; package, scheme and keys unchanged). Themes now: Pitch (default), Midnight, Graphite, Ocean, Violet, Daylight, Sky, Cocoa, Sand, Rose, Follow phone; Ember, Terracotta and Sunrise removed (saved choices migrate: Ember to Cocoa, Terracotta to Rose, Sunrise to Daylight). The Theme picker lives on the Profile screen (tap the account circle), not in Settings. A2 is implemented as 64 preset avatars (ids 1..64 = `profiles.avatar_id`; id 1, the default, shows the person's initials); still no uploads, camera or gallery.

---
## 18 Nov 17:38 — Owner decisions (Matches screen, profile, terms)
- PRIMARY_SOURCE variable set to api_football (repository variable); legacy remains the fallback (set the value back to `legacy`).
- Matches screen: 'Tips of the day' section at the top = AI model picks. A pick qualifies only if the bookmaker quote is >= 1.35; pick types: match winner (1, 2) or double chance (1X, X2, 12). Source: My model where it covers the match, else the shared forecast.
- Matches are grouped by competition by default in this order: LaLiga, Premier League, Serie A, Bundesliga, Ligue 1, Primeira Liga, Eredivisie, Belgian Pro League (Jupiler), Turkish Super Lig, Greek Super League, Romanian SuperLiga, then all others; on days when Champions League / Europa League / Conference League are played they are listed first (CL, EL, ECL).
- Profile: 'Personalise' button (picture + name), compact theme picker. Photo from the device is allowed for THIS phone only (not uploaded; others see the preset avatar). This is a deliberate, narrow exception to A2 'no uploads'.
- Terms: confirmed at the first login (gate, accept_terms), afterwards Terms and Disclaimer are available in Profile. Server terms_enforced is switched ON (migration 0006).
