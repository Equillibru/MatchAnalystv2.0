# Match Analyst v2 — key wording

Owner: Product and UX agent. Phase 0 document, revised in phase 1.

**Changed on 16 Nov** (owner decisions of 15 and 16 Nov):

- C9 rewritten: a tournament bet is shown to others pick by pick, each at its own kickoff; new
  lines for the count of bets not shown yet, for a partly shown bet, and for the placeholder,
  which no longer names a kickoff time.
- C9 "Copying": tournament bets cannot be copied; one line says why. Practice-bet wording kept.
- C10: the fixed note under the Sharing switch follows the per-pick rule.
- C22: email sign-in wording removed (Google only); the account-deletion warning now says plainly
  what stays as "Deleted user", that open bets keep running, and what is deleted.
- New C27 (Shared forecast and My model) and C22b (not on the list of test users).
- New C24 (cancelling a bet), C25 (pilot: missing information and the age of odds) and C26
  (leaderboard: stakes not shown yet).
- C7: the "locked while cancelling" line moved to C24.

This file holds the wording that matters most: legal and safety statements, warnings, errors,
explanations of who can see what, empty states, and the explanation of profiling. `FLOWS.md` and
`ACCEPTANCE.md` refer to entries here by id (C1, C2 ...). Text in {braces} is filled in by the
app. Money amounts are written as {amount}; the unit shown is an open question (OQ-16).

Status of this wording: proposed. The Terms of use and Privacy notice themselves are not written
here (OQ-25); C1 and C2 should be checked by whoever writes them.

## Rules for all wording

1. Short sentences. Common words. Say what happened and what the user can do next.
2. Say "virtual" wherever a balance, stake, payout or prize could be mistaken for real money on
   first sight: sign-up, tournament creation, the placement confirmation, prizes.
3. Never promise or hint at winning. Probabilities are "estimates".
4. Losses are stated as plainly as wins.
5. Errors name the cause in words. No codes, no internal names.
6. The assistant speaks in the first person only on its own screens ("What I learned about you").
   Everywhere else the app is impersonal.

### Words we do not use

No gambling-promotion language anywhere in the app, including text written by the assistant:

- "sure thing", "banker", "lock", "can't lose", "guaranteed", "easy money", "hot tip", "tip of
  the day"
- "bet now", "don't miss", "last chance", "hurry", "boost", "bonus", "free bet", "jackpot"
- "win big", "cash", "cash out", "winnings" (say "return" or "payout"), "deposit", "withdraw"
- "you're on fire", "winning streak", "lucky", "due a win", "chase", "win it back"
- any bookmaker's name used as a recommendation, and any link to a bookmaker

Note: "lock" in the list above is the tipster's noun. The app does use "locked" as the state of a
bet after kickoff.

## C1 — Simulation and virtual-money statement

Full version (Welcome, age and terms screen, Settings > Legal):

> Match Analyst is a simulation. Every balance, stake, payout and prize in it is virtual. Nothing
> here can be bought, cashed out or exchanged for money or anything of value. The app does not
> place bets with any bookmaker and does not link to one. Probabilities are estimates and are
> often wrong.

One-line version (tournament creation review, placement confirmation):

> Virtual money only. Nothing here has real-world value.

## C2 — Age confirmation and terms

Heading:

> Adults only

Checkbox 1:

> I am 18 or older.

Checkbox 2:

> I have read and accept the Terms of use and the Privacy notice.

Line under the checkboxes:

> Match Analyst is for adults. If you are under 18, please sign out.

Button: `Continue`. Secondary: `Sign out`.

## C3 — Short disclaimer (footer)

Kept from v1.3 (`ui/match/MatchDetailScreen.kt`):

> Estimates only, not guarantees. Virtual-money tournament.

Variant for screens outside a tournament (fixtures list, practice bets):

> Estimates only, not guarantees. Virtual money.

## C4 — Below break-even (kept from v1.3)

These strings exist in v1.3 and are kept unchanged. The file each comes from is given so that
Mobile reuses the string rather than retyping it.

| Where | Wording | v1.3 source |
| --- | --- | --- |
| Line under any pick or builder total whose probability is below break-even | `Below break-even (needs {73.5%})` | `ui/common/Components.kt`, `BreakEvenLine` |
| Short form on a compact row | `Below break-even` | `ui/suggestions/SuggestionsScreen.kt` |
| Explanation behind the warning | `Below break-even — the price is too short for the model's estimate.` | `ui/suggestions/Explain.kt` |
| Compact warning on a pick card | `Below break-even: weak pick.` | `ui/suggestions/SuggestionDetailScreen.kt` |
| "How to read this" entry, title `Break-even` | `The chance a pick needs just to break even is 1 ÷ odds. At odds 1.36 that is 73.5%. A pick below its break-even is a weak bet.` | `ui/match/MatchDetailScreen.kt` |

The v1.3 sentence "No single reached break-even; this is the best of the weak options." belonged
to the scan's single suggestion. In v2 it is used only in "For you", when the assistant highlights
a pick and every candidate is below break-even.

New, for a builder total (same form as the first row; the number is 1 ÷ payout odds):

> Below break-even (needs {x%})

## C5 — Contradictory legs (B4)

Title:

> These two can't both win

Body:

> "{new leg}" and "{existing leg}" in {home} v {away} cannot both happen. Keep one of them.

Buttons: `Replace with {new leg}` · `Keep current`

Examples of the body as filled in:

> "Both teams to score: yes" and "Under 1.5 goals" in Arsenal v Chelsea cannot both happen. Keep
> one of them.

> "Draw or away win" and "Home win" in Arsenal v Chelsea cannot both happen. Keep one of them.

### C5b — A leg that adds nothing

> "{new leg}" is already covered by "{existing leg}" in {home} v {away}. Adding it would not
> change the bet.

Button: `OK`

## C6 — "Model-priced" label

Tag on a leg or same-match group: `Model-priced`. Tag on other legs: `Bookmaker`.

Tap-through explanation for a single leg with no bookmaker price:

> No bookmaker price is available for this pick. The payout odds come from the model's estimate,
> less a {5}% margin.

Tap-through explanation for a same-match group:

> Picks in the same match affect each other, so their separate bookmaker prices cannot simply be
> multiplied. This group is priced from the model's estimate of the whole match, less a {5}%
> margin.

Line in the totals block when any part is model-priced:

> Part of this price is model-priced. It is not a bookmaker's price.

"How to read this" entry, title `Model-priced`:

> The payout odds were worked out from the model's probability, with a small margin taken off,
> because there is no bookmaker price to use. They are usually a little lower than a fair price.

## C7 — Builder errors and notices

| Situation | Wording |
| --- | --- |
| 21st leg | `A bet can have at most 20 picks. Remove one to add another.` |
| Leg's match has started (leg removed) | `{home} v {away} has started. That pick was removed.` |
| Trying to add a pick from a started match | `This match has started. Picks can only be added before kickoff.` |
| Price changed since added | `The odds changed from {old} to {new}. Check the new price before you place the bet.` Buttons: `Use new price` · `Back` |
| Market not allowed in tournament | `{tournament} does not allow {market}. Remove this pick or choose another tournament.` |
| Competition not in tournament | `{competition} is not part of {tournament}. Remove this pick or choose another tournament.` |
| Match outside tournament dates | `{home} v {away} is played after {tournament} ends. Remove this pick or choose another tournament.` |
| One action to clear the above | `Remove picks that are not allowed` |
| Stake below rule minimum | `Stake at least {min}. {tournament}'s rule is {x}% of your balance until your balance is above {threshold}.` |
| Stake above balance | `Your balance in {tournament} is {balance}. Lower the stake.` |
| Stake empty or zero | `Enter a stake above 0.` |
| Pricing in progress | `Pricing…` |
| Pricing unavailable | `Price unavailable. Check your connection and try again.` Button: `Retry` |
| No tournament selected | `Choose a tournament, or choose Practice.` |
| Tournament ended | `{tournament} has ended. Bets can no longer be placed in it.` |
| Unknown outcome after a lost connection | `Checking whether your bet was placed…` then either `Your bet was placed.` or `Your bet was not placed. Nothing was taken from your balance.` |
| Placed | `Bet placed in {tournament}. Odds {odds}, stake {stake}. Balance now {balance}.` |
| Practice saved | `Practice bet saved. It uses no balance, settles by itself after the match, and is not counted in your record. Only you can see it unless you share it.` |
| Builder picker entry and its help | `Practice (no tournament)` — `No balance is used. Only you see it unless you share it.` |
| Builder replace on copy | `Replace the picks in your builder?` Buttons: `Replace` · `Cancel` |

## C8 — Odds cap (B6)

In the totals block:

> Capped at {500} to 1. {tournament} pays at most {500} times the stake on one bet. Without the
> cap this bet would be {812.40}.

On bet detail, beside the recorded odds: `capped`

Field help on the create form:

> The highest payout odds one bet can have in this tournament. Bets that work out higher are paid
> at the cap.

## C9 — Visibility explanations

A tournament bet is shown to other members pick by pick, each pick when its match kicks off
(`FLOWS.md` 10.2).

Placement confirmation, tournament bet with one match:

> Other members of {tournament} see this bet when the match kicks off ({time}). Until then they
> see only that you have placed a bet.

Placement confirmation, tournament bet with several matches:

> Other members of {tournament} see each pick when its match kicks off. Until then they see only
> that you have placed a bet, and then only the picks that have started.

Placement confirmation, practice bet:

> Only you can see this bet unless you share it.

Share sheet, tournament bet with picks not yet shown:

> Others see each pick only when its match kicks off. Until the first kickoff they see that you
> shared a bet, not what is in it or how much you staked.

Share sheet, tournament bet with every match started, or practice bet:

> People who can see this will see the picks, odds and result straight away.

Share sheet, "Post to feed" help:

> A tournament bet is seen by members of that tournament. A practice bet is seen by members of
> every tournament you are in.

Share sheet, "Share link" help:

> Anyone you send the link to can open it if they have a Match Analyst account.

Placeholder card in the feed and by link (no pick shown yet; no time is given):

> {name} shared a bet in {tournament}. Each pick appears when its match kicks off.

Another member's bet list, bets with no pick shown yet (one bet / several):

> 1 bet placed, not shown yet.

> {n} bets placed, not shown yet.

Help under that line:

> You see each pick when its match kicks off.

Partly shown bet, count line:

> {k} of {m} picks shown

Partly shown bet, the picks not yet shown (one / several):

> 1 more pick. It appears when its match kicks off.

> {n} more picks. Each one appears when its match kicks off.

Partly shown bet, in place of payout odds and return:

> Shown when every pick is shown.

Link that cannot be shown (deleted, unshared, cancelled, blocked, not allowed):

> This bet is not available.

### Copying (S3)

Copy button when every pick can be copied: `Copy`. When some matches have started:
`Copy {n} of {m} picks`.

In place of the Copy button on any tournament bet, at any time:

> Tournament bets can't be copied. Each pick appears only when its match kicks off, and a pick
> can't be copied after kickoff.

Sheet before copying a practice bet with picks left out:

> {n} of {m} picks can be copied. The other {k} are in matches that have started, and a pick
> cannot be copied after kickoff.

Sheet buttons: `Copy {n} picks` · `Cancel`

In place of the Copy button, practice bet, every match started:

> This bet can't be copied. Every match in it has started.

In place of the Copy button, owner has turned copying off:

> {name} has turned copying off.

Line in the copier's builder:

> Copied from {name}. Odds are today's, not the original {odds}.

Second line when picks were left out:

> {n} of {m} picks. The others had already started.

If the last match starts between seeing the button and tapping it:

> Every match in this bet has now started, so there is nothing to copy.

On a bet copied from a user who has since deleted their account:

> Copied from a deleted user.

## C10 — Sharing and copying switches (S4)

Switch 1: `Let others copy my bets`

> When this is off, nobody can load your shared bets into their builder.

Switch 2: `Sharing`

> When this is off, you cannot post bets to the feed or share them by link. Bets you already
> shared are removed from the feed and their links stop working.

Fixed note under switch 2:

> Members of a tournament can always see each other's bets in that tournament, each pick from
> its kickoff. That is part of playing in a tournament and is not changed by this setting.

Where the Share button would be, when sharing is off:

> Sharing is off. Change this in Settings > Sharing and privacy.

## C11 — Empty states

| Screen | Title | Body | Action |
| --- | --- | --- | --- |
| Matches, no fixtures in range | `No matches in these dates` | `The next covered matches are on {date}.` | `Show {date}` |
| Matches, load failed with no saved data | `Could not load matches` | `Check your connection and try again.` | `Retry` |
| Matches, saved data shown | (banner) | `Showing saved data from {time}. Bets cannot be priced offline.` | |
| For you, nothing to personalise | `Nothing personal yet` | `Tell the assistant what you follow, or place a few bets, and this list will be ordered for you. The numbers stay the same for everyone.` | `Assistant settings` |
| Tournaments, none | `No tournaments yet` | `Create one and invite friends, or join one with a code. All balances are virtual.` | `Create` · `Join with a code` |
| Leaderboard, only the creator | `Just you so far` | `Share the code or link to invite others.` | `Share link` |
| Corrections | | `No corrections in this tournament.` | |
| Prizes, none set | | `The creator did not set prizes for this tournament.` | |
| Feed, no tournaments | `Nothing to show` | `The feed shows bets shared by members of your tournaments. Join or create a tournament first.` | `Tournaments` |
| Feed, no posts | `No shared bets yet` | `When someone in your tournaments shares a bet, it appears here.` | |
| Bets, none in this tournament | `No bets yet` | `Add picks from Matches to build a bet.` | `Open Matches` |
| Builder, empty | | `The builder is empty. Tap a price on a match to add a pick.` | |
| You, lifetime record with no settled bets | | `Your record appears after your first tournament bet settles.` | |
| You, lifetime record, fixed line | | `Tournament bets only. Practice bets are not counted.` | |
| Bets, Practice filter, none | `No practice bets` | `A practice bet uses no balance and does not count toward your record. Choose Practice in the builder to save one.` | `Open Matches` |
| My patterns, no settled bets | `No patterns yet` | `After your bets settle, this page shows your results by market and by odds, wins and losses alike.` | |
| My patterns, row with fewer than 10 bets | | `Too few bets to judge.` | |
| What I learned, nothing derived | | `Nothing yet. I only learn from bets you place.` | |
| What I learned, after reset | | `Nothing yet. I start again from bets you place from now on.` | |
| Match detail, no injuries or lineups | | `No injury or lineup data for this match yet.` | |
| Match detail, no written analysis | | `No written analysis yet.` | |
| Match detail, no bookmaker odds | | `No bookmaker odds for this match. Prices shown are model-priced.` | |
| Blocked users, none | | `You have not blocked anyone.` | |
| Trophies, none | | `No prizes yet.` | |

## C12 — Tournament creation

Note at the top of the form:

> You set the rules once. After the tournament is created nobody can change them, including you.

Staking rule choices:

> No rule — members choose any stake up to their balance.

> Minimum share of balance — every bet must stake at least {x}% of the member's balance until
> their balance is above {threshold}.

Prizes help:

> A prize is a title shown on the winner's profile, for example "Golden Boot". Prizes are virtual
> and have no value.

Review screen sentences (examples):

> Runs from {start} to {end}.
> Covers {n} competitions: {list}.
> Everyone starts with {amount} of virtual money.
> Allowed markets: {list}.
> Stake at least {x}% of your balance on every bet until your balance is above {threshold}.
> One bet can pay at most {cap} times its stake.
> Prizes: 1st — {text}; 2nd — {text}.

Confirm button: `Create tournament`

## C13 — Invite text

Text placed in the Android share sheet:

> Join my Match Analyst tournament "{name}". Code: {CODE}. {link}
> Virtual money only, adults only.

Invite card help:

> Only people with this code or link can join.

## C14 — Join errors

| Situation | Wording |
| --- | --- |
| Code not found (also used when a block applies) | `No tournament matches that code. Check it and try again.` |
| Tournament ended | `This tournament has ended and cannot be joined.` |
| Already a member | `You are already in {name}.` |
| You left earlier | `You left {name} and cannot rejoin.` |

Join button on the preview: `Join {name}`. Line above it:

> You start with {amount} of virtual money. The rules above cannot change.

## C15 — Assistant: fixed lines

Top of Assistant settings:

> These settings change the order of picks, the stakes suggested to you and how things are
> explained. They never change a probability or a price. Those are the same for everyone.

Top of "For you":

> Same numbers as everyone. Only the order is personal.

Label on assistant text on shared screens: `Assistant`

Stake suggestion chip: `Suggested: {amount}` with help text:

> A suggestion within this tournament's rules, based on your stake style. You decide the stake.

Note field help:

> Anything you want the assistant to keep in mind, for example "I only follow the Premier League".
> Up to 500 characters. Do not put private information here.

Note too long on paste:

> Your note was shortened to 500 characters.

"Against the model" table heading and help:

> Bets against the model
> Picks you placed where the model's estimate was below break-even at the odds you took.

## C16 — Profiling explained in plain words

Shown at the top of "What I learned about you", and linked from the Privacy notice.

> **What the assistant does with your information**
>
> The assistant looks at two things: the settings you chose, and the bets you have placed in this
> app. From these it works out simple patterns, such as which markets you pick most and how much
> you usually stake.
>
> It uses those patterns for three things only: the order in which picks are shown to you, the
> stake it suggests, and how it words explanations.
>
> It never changes a probability or a price. Those are the same for every user.
>
> It does not use your email address, your contacts, your location or anything from outside this
> app. Other users cannot see your settings, your note or these patterns.
>
> Everything it has worked out about you is listed below. You can clear it at any time.

Section headings on that screen:

> What you told me
> What I worked out from your bets
> What I do not use

Example derived statements (each with its evidence in brackets):

> You mostly pick over/under goals (41 of your last 60 picks).
> You usually stake close to the minimum the rules allow (18 of your last 20 bets).
> You often pick against the model's estimate at short odds (9 of your last 30 picks).

## C17 — Reset confirmation (P5)

Title:

> Reset what the assistant learned?

Body:

> This clears the patterns the assistant worked out from your bets. It will start again from bets
> you place from now on.
>
> It does not change your bets, balances, leaderboard positions or lifetime record.

Buttons: `Reset learned patterns` · `Reset everything` · `Cancel`

Under "Reset everything":

> Also clears your assistant settings and your note.

After reset:

> Done. The assistant has forgotten what it learned about you.

## C18 — Block and report (A4)

Report reasons:

> Offensive name
> Offensive tournament name or prize text
> Harassment
> Promoting real-money gambling or a bookmaker
> Something else

Report confirmation:

> Report sent to the admin. {name} is not told who reported them.

Block confirmation sheet:

> Block {name}?
>
> You will not see each other's shared bets or profiles, and neither of you can join a tournament
> the other creates. If you are already in a tournament together, you both stay in it and still
> appear on its leaderboard. {name} is not told.

Buttons: `Block` · `Cancel`. After: `{name} is blocked.` with `Undo`.

## C19 — Corrections (T7)

Creator's sheet:

> Void {name}'s bet?
>
> The stake of {stake} is returned and the payout of {payout} is taken back. {name}'s balance
> changes from {old} to {new}. Every member will see this correction and your reason. It cannot be
> undone.

Reason field label: `Why is this bet being voided?` Help: `At least 10 characters. Visible to all members.`

Log entry:

> {date} — {creator} voided {name}'s bet "{short description}" (was {Won/Lost}). Balance
> {change}. Reason: {reason}

Banner for the affected member:

> The creator voided one of your bets. See Corrections.

Mark on the bet: `Corrected by creator`

## C20 — Settlement and voided legs (T5)

| Situation | Wording |
| --- | --- |
| Locked, awaiting result | `Waiting for the result.` |
| Result late | `Result data is late. If none arrives by {time}, this pick will be voided.` |
| Leg voided | `{home} v {away}: no result data arrived within 48 hours, so this pick was voided. The bet was re-priced from {old} to {new}.` |
| Whole bet void | `Every pick in this bet was voided. Your stake of {stake} was returned.` |
| Won | `Won. Return {amount}.` |
| Lost | `Lost. Stake {amount}.` |

## C21 — Tournament close and prizes (T6)

Final result card:

> {tournament} has finished. You came {rank} of {n} with {balance}.

With a prize:

> Your prize: {prize text}. It is now on your profile. Prizes are virtual and have no value.

## C22 — Account (A1, A3)

| Situation | Wording |
| --- | --- |
| Welcome line under the app name | `Football predictions and virtual-money tournaments with friends.` |
| Welcome button | `Continue with Google` |
| Google sign-in failed | `Could not sign in with Google. Try again.` |
| Account not on the test-users list (C22b) | `This app is by invitation. Ask the person who invited you to add your Google account, then try again.` |
| Upgrade notice from v1.3 | `Match Analyst now runs as a shared service. Matches, predictions and tournaments come from the server, so the app no longer needs your API keys. The keys stored on this phone have been deleted. Scheduled scans and their alerts are gone.` |
| Delete account, heading | `Delete your account` |
| Delete account, what stays (shown first) | `Your bets in tournaments stay. Other members will still see your picks, stakes, results and your place on the leaderboard, under the name "Deleted user" instead of yours. They stay because other members' standings depend on them.` |
| Delete account, open bets | `Bets that have not settled keep running and settle as normal. After deletion nobody can cancel them. If you want to cancel one, do it before you delete your account.` |
| Delete account, what goes | `Deleted for good: your name and avatar, the link to your Google account and its email address, your record and trophies, your assistant settings and note, what the assistant learned, your practice bets, your shared posts and links, and your list of blocked users.` |
| Delete account, cannot be undone | `This cannot be undone. Signing in again later starts a new, empty account.` |
| Name shown to others afterwards | `Deleted user` |
| Delete account, creator warning | `You created {n} tournament(s) that are still running. They will carry on and settle automatically, but nobody will be able to correct a wrongly settled bet.` |
| Delete account, confirm field | `Type DELETE to confirm.` |
| Delete account, button | `Delete my account` |
| After deletion | `Your account has been deleted.` |

## C23 — Team badges and flags (M6)

Badges carry no visible wording. The team's name is always written out beside the image.

| Item | Wording |
| --- | --- |
| Screen-reader label of a badge, flag or placeholder | none: the image is marked decorative, and the team name next to it is what is read |
| Screen-reader reading of a fixture row | `{home} against {away}, kickoff {time}` followed by the odds |
| Missing or failed image | no message; the neutral placeholder is shown |

There is no "image could not be loaded" text anywhere, and no setting for badges.

## C24 — Cancelling a bet (T4)

Line above the button on bet detail, before the bet locks:

> You can cancel until {time}, when the first match kicks off.

Button: `Cancel bet`

Confirmation dialog, tournament bet:

> Cancel this bet?
>
> Your stake of {stake} goes back to your balance in {tournament}. A cancelled bet cannot be
> restored.

Confirmation dialog, practice bet:

> Cancel this bet?
>
> A cancelled bet cannot be restored.

Buttons: `Cancel bet` · `Keep bet`

After cancelling:

> Bet cancelled. {stake} is back in your balance. Balance now {balance}.

A moment too late (the first match kicked off before the server received the request):

> This bet has locked because its first match has started. It can no longer be cancelled. Your
> stake stays placed.

No reply from the server:

> Checking whether your bet was cancelled…

then either `Bet cancelled.` or `Your bet was not cancelled. It is still placed.`

Status pill: `Cancelled`. Line on a cancelled bet's detail:

> You cancelled this bet on {date}. The stake was returned.

## C25 — Pilot: missing information and the age of odds

Used in phases 1 and 2 (`FLOWS.md` section 20). Normal text colour, no warning icon, no Retry.

| Where | Wording |
| --- | --- |
| Match detail, block heading | `Team news` |
| Match detail, no injuries or lineups in the pilot | `Team news is not available yet.` |
| Match detail, under a written analysis | `Based on form, ratings and odds. Team news is not included yet.` |
| Match detail, no written analysis | `No written analysis yet.` |
| Match detail, outcome with no bookmaker odds | `No bookmaker odds yet.` |
| Under the competition list | `{n} competitions are covered for now.` |
| Tapping a price when the user is in no tournament | `Join or create a tournament to place a bet.` Button: `Tournaments` |
| Settings, About | `This is a pilot. It covers fewer competitions and shows less match information than the full app will.` |
| Odds age on a fixture row, under an hour | `odds {n} min ago` |
| Odds age on a fixture row, older | `odds from {day} {time}` |
| Odds older than the server's refresh interval | `Odds from {day} {time}. They may have changed.` |
| Confirmation sheet, beside the price | `Odds fetched {day} {time}.` |

The app does not use "live", "current" or "latest" for odds.

After the pilot, "No injury or lineup data for this match yet." (C11) is used again: it says that
one match has none, not that the app has no team news.

## C26 — Leaderboard: stakes not shown yet (T6, S2)

Fixed line under the leaderboard title:

> Stakes on bets that have not started are not shown yet. A balance changes when a bet's first
> match kicks off.

Sheet behind the info button:

> Why balances can lag
>
> When someone places a bet, their stake stays in the balance you see here until the bet's first
> match kicks off. That way nobody can work out what others have staked before a match starts.
> It is the same for every member, you included.

Second line on your own row, when you have such bets:

> Available to stake: {amount}. {staked} is on bets that have not started.

Open-bets figure on a row (one / several): `1 open bet` · `{n} open bets`


## C27 — Shared forecast and My model (D1, Option A)

Labels follow pair 1 of `FORECAST_LABELS.md` (OQ-40). If another pair is chosen, replace the label text only.

| Place | Wording |
| --- | --- |
| Shared row label | `Shared forecast` |
| Shared explainer | `The same for everyone. Every bet is priced from this.` |
| My model row label | `My model` |
| My model explainer | `Learns on this phone from finished matches. Not used for prices.` |
| Under both rows | `Bets are priced from the shared forecast.` |
| Disagreement, higher / lower | `My model is {n} points higher than the shared forecast for {outcome}.` · `My model is {n} points lower than the shared forecast for {outcome}.` |
| Builder totals, confirmation sheet | `Priced from the shared forecast.` |
| Tournament Rules | `Bets here are priced from the shared forecast.` |
| Not covered | `My model does not cover this competition.` |
| Limited data | `Limited data here. Treat as rough.` |
| Team not matched | `My model could not match one of these teams.` |
| Catching up | `My model is catching up on {n} finished matches.` |
| Learned from | `Learned from {n} matches.` |
| Not available | `My model is not available right now.` |
| No forecast yet | `No forecast yet.` |
| Nothing learned | `Nothing learned yet. This phone learns as matches finish.` |
| How to read, Shared forecast | `The app's estimate of the chance of each outcome. It is the same for every player and is what bets are priced from. It is an estimate, not a promise.` |
| How to read, My model | `A second estimate made on your phone from the results it has seen. It differs from phone to phone and is never used to price a bet.` |

Never used near either forecast: "value", "edge", "bet on", "back", "take", "better", "right", "wrong", arrows, or colour that signals good or bad.

### C27 addition (17 Nov, PM)
"My model is not available for this match." is approved as the fallback when mapping fails.

## C28 — Terms screen, create, invite and void (proposed by Mobile, 17 Nov, phase 1 task 2)

Proposed wording for screens the app now has. The Terms of use and Privacy notice are still not written (OQ-25), so the screen carries a short summary instead of two links, and the second box says "I accept the terms below." (C2 says "I have read and accept the Terms of use and the Privacy notice", which would be untrue with no documents). Replace this when the documents exist.

Terms screen: heading `Adults only` (C2); body is the full C1 statement; then `The terms in short` with these lines:

> Your name and avatar are shown to the people in your tournaments.
> Your bets in a tournament are visible to its members from kickoff.
> You can turn off sharing and copying of your bets in Settings.
> Do not use another person's name or post anything abusive. Members can block and report each other.
> You can delete your account from the app. Your tournament bets stay under the name "Deleted user".

Boxes: `I am 18 or older.` and `I accept the terms below.` Line: C2 "Match Analyst is for adults. If you are under 18, please sign out." Buttons: `Continue`, `Sign out`.

| Situation | Wording |
| --- | --- |
| Sign-in screens, above the button | `You confirm your age and accept the terms on the next screen.` |
| Terms changed after this app version was made | `The terms have changed since this version of the app was made. Update the app to continue.` |
| Age box not ticked (server) | `Tick the box to confirm that you are 18 or older.` |
| Account row not ready | `Your account is not ready yet. Wait a minute and try again.` |
| Any other failure | `Something went wrong. Nothing was saved. Try again.` |
| Terms required by any action | `Confirm your age and accept the terms first.` |
| Create, staking choices | C12 text, with the share and threshold typed in two fields |
| Create, review heading | `Check the rules` |
| Create, too many open | `You already have 5 open tournaments that you created. Wait for one to end before creating another.` |
| Create, name | `Give the tournament a name of 3 to 40 characters.` |
| Create, dates | `The start date cannot be in the past.` / `The end date must be on or after the start date.` / `A tournament can run for at most 365 days.` |
| Create, competitions | `Choose at least one competition.` |
| Create, odds limit | `Enter an odds limit from 2 to 500.` |
| Create, prizes | `At most 10 prizes, each up to 40 characters.` |
| Invite card, no code (creator) | `There is no active code. Make one to invite people.` |
| Invite card, no code (member) | `The creator has no active code right now.` |
| Invite, stop a code | `That code no longer works. People who already joined stay in.` |
| Join, intro | `Type or paste the code you were given. Letter case and spaces are ignored.` |
| Join, any unknown, revoked, expired or blocked code | `No tournament matches that code. Check it and try again.` (one message, C14) |
| Void sheet, effect | `The stake of {stake} is returned and the payout of {payout} is taken back. {name}'s balance goes down by {x}. Every member will see this correction and your reason. It cannot be undone.` (the phone does not read the member's balance, so it states the change, not "from {old} to {new}") |
| Void, reason | label and help as C19; 10 to 200 characters (the backend accepts 3 to 280) |
| Void, no settled bets | `No settled bets to correct yet. Won and lost bets appear here once all their matches have kicked off.` |
| Void, done | `Bet voided. {name}'s stake was returned. All members can see the correction.` |
| Void, creator only | `Only the creator of this tournament can void a bet.` |
| Void, wrong state | `This bet cannot be voided. Only bets that are won or lost can be.` |

## C29 — Declutter wording (Mobile, 17 Nov, owner feedback "too crowded")

Rule: one primary thing per screen, 3 to 4 pieces of information above the fold, the rest behind a "Show" row. Shorter sentences replace paragraphs; no jargon. Full before/after list per screen: `docs/v2/mobile/DECLUTTER.md`. Old lines stay valid where they appear under "Show".

| Where | New text | Replaces / moves |
| --- | --- | --- |
| Create, header subtitle | `Step 2 of 4  ·  Competitions` (steps: Name and dates, Competitions, Rules, Review) | `Invite-only  ·  virtual money` |
| Create, step 1, dates note | `It ends at the end of the last day.` | long time-zone sentence (now only under All the rules) |
| Create, step 1, quiet link | `Use the standard setup` | new |
| Create, step 2 question | `Which matches can people bet on?`; choices `All`, `Clubs`, `National teams`; count `12 of 12 chosen`; row `Choose one by one` | the full chip wall |
| Create, step 3 card | `Standard rules` (or `Your rules` after a change): `Everyone starts with 100 of virtual money.` / `All 4 bet types are allowed.` / `Members choose any stake up to their balance.` / `One bet can pay at most 500 times its stake.` Rows: `Change the rules`, `Prizes (optional)` | seven cards on one screen |
| Create, step 3, field labels | `Starting balance`, `Bet types`, `Minimum stake`, `Odds limit` (help: `One bet pays at most this many times its stake (2 to 500)`), `Rule stops above this balance` | `Threshold: balance above which the rule stops`, `One bet can pay at most this many times its stake` |
| Create, review | heading = tournament name; three lines `Runs from 20 Nov to 20 Dec.` / `12 competitions.` / `Everyone starts with 100 of virtual money.`; `Rules cannot be changed after you create the tournament.`; row `All the rules` (full C12 sentences, the C12 "nobody can change them, including you" line, time zone, "Virtual money only.") | the full list and two notes shown at once |
| Create, buttons | `Next`, `Review`, `Create tournament` (one primary per step) | `Review`, `Back to edit` |
| Terms, top | `Match Analyst is a game. All money in it is virtual and cannot be exchanged for anything real. The app does not place bets with any bookmaker.` Row `Read the terms` opens the C1 statement and the five points | C1 statement and the five points shown at once |
| Join, before Find | C14 intro; after Find the intro is hidden | intro stayed on screen |
| Join, preview | `Created by {name}  ·  {n} members`, `You start with 1,000 of virtual money.` (or `You are already in {name}.`); row `See the rules` opens the C12 sentences and `These rules cannot change.` | rules list always open |
| Tournament card (server) | name; `{n} members  ·  Open` (members only when the server sends the count); the code; row `Details` (ends date, your balance, Copy code, Share link, New code, Stop this code, creator tools). No code yet: `No invite code yet.` | all of that open on the card |
| Tournaments, buttons | `Create a tournament` (primary), link `Join with a code`; empty state `No tournaments yet. Create one, or join a friend's with their code.` | two equal buttons and a longer sentence |
| This-phone tournament card | name, balance, `Active`; `Details` opens goal, progress, rules, `Make active`, `Edit` | goal, percent, bar, rules, edit icon and two buttons always shown |
| Tournament home (this phone) | balance and goal card; row `Rules` (then `Edit the rules`) | standing row and the "Placeholder" paragraph removed |
| Match card | kickoff; two teams with badges; `Shared forecast  same for everyone`; `My model  on your phone` | competition line, `Odds 7 h old` tag, gap line "What does this mean?", "rough" sub-label (all moved to match detail) |
| Matches, links | row `More` opens `Scan for new matches`, `My scanned picks`, `Refresh matches` | three always-visible buttons |
| Match detail | headline card (both forecasts + `Bets are priced from the shared forecast.`); heading `Bet on this match`; sections `Match result` (open), `Double chance`, `Goals`, `Both teams to score` (with `· 1 chosen` when picks are inside); row `About these numbers` (odds age, odds-old tag, `Learned from 120 matches.`, `Limited data here. Treat as rough.`, gap line, `You cannot bet on My model.`) | forecast card + 8 market rows + My model card with 4 lines all open; the "67% / 33%" under each market row removed (still spoken by TalkBack) |
| Account, signed out | `Sign in with Google to see the shared forecasts and play with friends. All money in the app is virtual. You confirm your age on the next screen.` | two paragraphs |
| Account, signed in | email; display name (`Loading your profile...` while waiting); Sign out | `Profile: Name (avatar 3)` |
| Settings > Appearance | group labels `Dark`, `Light`, `Warm`, `Automatic`; new theme blurbs: `Ember` Warm dark, amber accent; `Cocoa` Dark chocolate, soft gold; `Terracotta` Dark clay brown, coral accent; `Sand` Warm light, terracotta accent; `Midnight` Deep navy, soft blue accent | flat list of six |

## C30 — Dense Matches list (Mobile, 17 Nov, owner: "more games on the first page")

Full reasoning: `docs/v2/mobile/DENSITY.md`. Proposed wording, UX to confirm.

| Where | Text |
| --- | --- |
| Settings, section | `Match list` |
| Settings, choices | `Compact`: `One short row per match. Tap the forecast to see both.` / `Comfortable`: `A full card per match with both forecasts.` |
| Matches (Compact), day header | `Today`, `Tomorrow`, `Sat 21 Nov`, with `7 matches` or `1 match` on the right; unreadable date: `Date to be confirmed` |
| Matches (Compact), row | time `15:00`; two team names; summary: the favourite's team name over `52%`, or `Draw` over `28%` (most likely result of the Shared forecast; no bar in the row); no forecast: `No forecast` |
| Matches (Compact), filter button | shows the chosen filter (`Today`); menu `Today`, `Tomorrow`, `Weekend`, `All leagues`; TalkBack `Show matches for Today` |
| Matches (Compact), forecast button (TalkBack) | `Show both forecasts` / `Hide forecasts`, state Collapsed / Expanded |
| Matches (Compact), open row | competition line, `Shared forecast  same for everyone`, `My model  on your phone` (as C27), button `Open match` |
| Row, TalkBack | `Arsenal v Chelsea, kickoff 15:00, Shared forecast: Arsenal to win, 52 percent` (draw: `draw, 40 percent`; none: `No forecast yet`) |
| Matches (Compact), filter menu | first line `Active tournament: Europe` (replaces the `Tournament: Europe` line in the list) |

## C31 — Sort and compact opened row (Mobile, 17 Nov, owner feedback). Proposed wording, UX to confirm.

Reasoning: `docs/v2/mobile/SORTING.md`, `docs/v2/mobile/DENSITY.md` (last section). C27 and C30 wording is unchanged except where noted.

| Where | Text |
| --- | --- |
| Sort pill | `Sort` (default); `Sort: Shared`, `Sort: My model` (active) |
| Sort menu | `Kickoff time (default)`; captions `Shared forecast`, `My model`; choices `Strongest favourite`, `Home win`, `Draw`, `Away win` under each |
| Sorted list line | `Strongest favourite, My model  ·  12 matches` (also `Home win, Shared` and so on) and button `Kickoff order` (TalkBack `Back to kickoff order`) |
| Sorted row time | `Sat 21 Nov` over `15:00` (spoken `Sat 21 Nov 15:00`) |
| Sorted row, no My model number | `My model n/a`; while working `My model loading`, `My model catching up` |
| Opened row | caption: the competition; column labels `Home`, `Draw`, `Away` once; lines `Shared` and `My model` with three percentages; button `Open match ›`; info icon (TalkBack `About these forecasts`) opens the existing help sheet |
| Opened row, My model has no numbers | short muted `n/a` (also `loading...`, `catching up`). Short form of C27 `My model does not cover this competition.`, which stays the approved full wording: it is what TalkBack reads, and match detail and the help sheet still show it |

Replaces in C30: opened row `competition line, Shared forecast  same for everyone, My model  on your phone, button Open match`.


## C32 — Sort / filter sheet and bookmaker quotes (Mobile, 17 Nov, owner feedback). Proposed wording, UX to confirm.

Reasoning: `docs/v2/mobile/SORTING.md`, `docs/v2/mobile/ODDS_FINDING.md`. Replaces the Sort menu wording of C31 (pill `Sort`, entries `Kickoff time (default)`, captions and four choices); C31's opened-row wording is otherwise unchanged. "Odds" is used as in C25; the words live, current and latest are still not used for odds.

| Where | Text |
| --- | --- |
| Button (title bar or line under it) | `Sort / filter`; with choices `Sort / filter (2)` (TalkBack `Sort and filter matches. Now: Sorted by My model Over 2.5 goals. Order: Low to high`) |
| Sheet title and sections | `Sort / filter`; `Source`, `Market`, `Order`, `Minimum chance` |
| Source chips | `Shared forecast`, `My model` |
| Market chips | `Kickoff time`, `Strongest favourite`, `Home win`, `Draw`, `Away win`, `Home or draw (1X)`, `Draw or away (X2)`, `Home or away (12)`, `Over 2.5 goals`, `Under 2.5 goals`, `Both teams to score` |
| Order chips | `High to low`, `Low to high` |
| Minimum chips | `Any`, `40%`, `50%`, `60%`, `70%`; note `A match without that number goes last, or is left out when you ask for a minimum.` |
| Switch | `Only matches My model covers` |
| No market yet | `Choose a market to order or filter by its chance.` |
| Main button / reset | `Show 12 matches` (`Show 1 match`); `Reset` |
| Active chips | `Shared: Home win`, `My model: Over 2.5 goals`, `Low to high`, `At least 60%`, `My model covers it`; each removable (TalkBack `Remove: ...`) |
| Sorted list line | `Over 2.5 goals, My model, at least 60%  ·  12 matches`, button `Kickoff order` |
| Row cell, ranked | small label over percentage: team name, `Draw`, `Home or draw`, `Draw or away`, `Home or away`, `Over 2.5`, `Under 2.5`, `Both score`; no number: `No number` (Shared) or `My model n/a` / `My model loading` / `My model catching up` |
| Empty | `No match fits these choices. Tap Reset to see all matches.`; while My model works: `My model is still getting ready on this phone. Matches will appear when it is done.` |
| Opened row, odds line | `Odds` over the Home / Draw / Away columns with the three prices (`1.85  3.60  4.20`), one missing: `n/a`, none: `No quote yet`; small age `just now`, `25 min ago`, `2 h ago`, `3 days ago`; TalkBack `Odds: home 1.85, draw 3.60, away 4.20, 2 h ago` |
| Match detail, under `Bet on this match` | `Odds as of Fri 09:30 (2 h ago)` (36 hours or older: `... They may have changed.`) |
| Match detail, no quote at all (one line, chosen from facts the phone has) | `Odds could not be loaded just now. Tap Refresh matches on the Matches tab.` / `Odds are not available for this competition.` / `Odds are usually added about two days before kickoff.` / `No bookmaker odds are stored for this match yet. They are looked up a few times a week.` |
| Market tile | title; muted `Shared 61%`; the quote in bold, or muted `No quote yet`; for a market the provider does not quote (double chance, both teams to score) also `Not quoted for this market.` Replaces the `-` |
| `About these numbers` | adds `Odds read failed: <server answer>` only when the odds read failed |
| Bet builder leg | the quote it was added at, small `Quote`, until the server prices the bet; then the server's price |
| Bet builder total | `Quotes multiplied` (before pricing; only legs in different matches) then `Combined odds` (server price, two or more legs) |


## C33 — Separate Sort and Filter buttons (Mobile, 17 Nov, owner feedback). Proposed wording, UX to confirm.

Reasoning: `docs/v2/mobile/SORTING.md`. Replaces the single `Sort / filter` button and sheet of C32 (button, sheet title and sections, order chips, market chips, active chips line). Other C32 wording (rows, empty states, odds) is unchanged, except that the row cell label for 1, X and 2 is now `1`, `X`, `2` instead of a team name or `Draw`.

| Where | Text |
| --- | --- |
| Title-row buttons | `Sort`, `Filter`; active: `Sort: 1 ↓`, `Sort: X2 ↑`, `Sort: O2.5 ↓`, `Sort: U2.5 ↓`, `Sort: BTTS ↓` (↓ highest first, ↑ lowest first); `Filter: My model`, `Filter: 2` |
| TalkBack, Sort | `Sort matches. Now: Kickoff time (default)` / `Sort matches. Now: 1 · Home win, My model, Highest first` |
| TalkBack, Filter | `Filter matches. Now: no extra filter` / `Filter matches. Now: Forecast source: My model. Only matches My model covers. Chance of at least 60 percent` |
| Sort sheet | title `Sort matches`; `Ranking by: My model` / `Ranking by: Shared forecast` with button `Use Shared forecast` / `Use My model`; section `Rank by`; section `Order` |
| Rank by chips | `Kickoff time`, `1 · Home win`, `X · Draw`, `2 · Away win`, `1X · Home or draw`, `X2 · Draw or away`, `12 · Home or away`, `Over 2.5 goals`, `Under 2.5 goals`, `Both teams to score` |
| Order chips | `Highest first`, `Lowest first`; note `A match without that number goes last.` |
| Filter sheet | title `Filter matches`; sections `When` (`Today`, `Tomorrow`, `Weekend`, `All leagues`; `Active tournament: Europe`), `Forecast source` (`Shared forecast`, `My model`; note `Shared is the same for everyone. My model is calculated on this phone.`) |
| Covered switch | `Only matches My model covers`; note `Hides matches My model has no number for.` |
| Minimum chance | `Minimum chance: 1 · Home win`; `Any`, `40%`, `50%`, `60%`, `70%`; note `A match without that number is left out.`; without an outcome: `To set a minimum chance, first choose what to rank by in Sort.` |
| Buttons | `Show 12 matches` / `Show 1 match`; `Reset` (TalkBack `Reset sort` / `Reset filter`) |
| Sorted list line | `1 · Home win, My model  ·  12 matches`, `Over 2.5 goals, Shared, lowest first, at least 60%  ·  12 matches`; button `Kickoff order` |
| Row cell, ranked | label `1`, `X`, `2`, `1X`, `X2`, `12`, `Over 2.5`, `Under 2.5`, `Both score` over the percentage |


## C34 — Match Analyst, terms always reachable, profile and themes (18 Nov, Mobile, owner approved the C28 wording)

**App name.** The product is now **Match Analyst** wherever a person sees it: launcher label, sign-in screen, title bar fallback,
About, notification title, share text (C13), terms text (C1, C2, C28), scan diagnostics. Unchanged on purpose: application id and
package `com.rk.betanalyst`, deep-link scheme `betanalyst://`, prefs keys, signing (so it installs over the old app).
All earlier C-entries that said "Bet Analyst" were renamed in place.

| Where | Wording |
| --- | --- |
| Profile entry (title, hint) | `Terms and age confirmation` / `Read the terms and see whether you have accepted them` |
| Status line | `Accepted on 17 Nov 2026` / `Not accepted yet` / `Checking...` / `Sign in to see whether you have accepted the terms.` |
| Signed out, bottom | `Sign in to accept the terms. You can read them without signing in.` |
| Sign-in screens, small link | `Read the terms` |
| Gate: check failed (server reachable) | `We could not check whether you have accepted the terms. Read and accept below; this only records it again.` |
| Small print (diagnostic) | `Terms check: accepted 17 Nov 2026, version 1, server version 1.` / `Terms check: not accepted (age ..., terms ..., accepted version ..., server version ...).` / `Terms check could not finish: <reason>.` |
| Accept button on the read-only screen | `Accept` (boxes: C28) |
| Profile: picture | `Choose a picture`, sheet title `Choose a picture`, line `Pictures are presets. Your first one shows your initials. People in your tournaments see the one you pick.` |
| Profile: name | `Edit name`, field `Display name`, help `2 to 24 characters. Shown to people in your tournaments.`, button `Save name` |
| Profile, signed out | `Sign in to choose a picture and a name. Themes work without signing in.` |
| Profile: save errors | `No connection. Nothing was changed. Try again when you are online.` / `You are signed out. Sign in and try again.` / `That could not be saved. Check the name and try again.` / `Something went wrong. Nothing was changed. Try again.` |
| Name rules | `Use at least 2 characters.` / `Use at most 24 characters.` / `That name is not available.` |
| Profile: theme section | heading `Theme`; group labels `Dark`, `Light`, `Warm`, `Automatic`; line `Stored on this phone only.` |
| Settings, appearance | `Choose a theme (on your Profile screen)` |

Theme names and blurbs (replaces the C33 list): `Pitch` Green on black; `Midnight` Deep navy, soft blue accent; `Graphite` Neutral grey,
white accent; `Ocean` Deep teal-navy, cyan accent; `Violet` Dark aubergine, lilac accent; `Daylight` Light, green accent; `Sky` Light
blue-white, blue accent; `Cocoa` Dark chocolate, soft gold; `Sand` Warm light, terracotta accent; `Rose` Soft rose-white, deep rose
accent; `Follow phone` Pitch at night, Daylight by day. Removed: Ember, Terracotta, Sunrise.

## C35 — Personalise, theme row, disclaimer, Tips of the day, competition groups (18 Nov, Mobile; owner requested, wording for owner review)

Supersedes the Profile rows of C34 (`Choose a picture`, `Edit name`, theme section heading and group labels on the screen). Terms text (C28) is unchanged.

| Where | Wording |
| --- | --- |
| Profile, button | `Personalise` (TalkBack: `Personalise: choose a picture or photo and change your name`) |
| Profile, theme row | `Theme: Midnight` (TalkBack: `Theme: Midnight. Tap to change.`); sheet title `Theme`, line `Stored on this phone only.` |
| Profile entries | `Account` / `Sign in with Google, sign out`; `Terms and disclaimer` / `Read the terms and the disclaimer`; `Settings` / `Keys, notifications and preferences` |
| Personalise sheet | title `Personalise`; photo button `Use a photo from this phone`; line `Only you see this photo, on this phone. It is not uploaded. Other players keep seeing the preset picture.`; `Remove photo`; `Your photo is shown on this phone.`; `Photo saved on this phone.`; `Photo removed.`; failure `That photo could not be used. Try another one.` |
| Personalise sheet, sections | `Name` (field and help as C34); `Picture other players see` with `Your first one shows your initials. People in your tournaments see the one you pick.`; button `Done` |
| Terms and disclaimer screen | the C28 terms as before, then heading `Disclaimer` |
| Disclaimer, lead | `Match Analyst is a game played with virtual money. It is not a bookmaker and it gives no betting advice.` |
| Disclaimer, points | `Virtual money only. Nothing in the app can be bought, cashed out or exchanged for money or anything of value.` · `Match Analyst is not a bookmaker. It takes no real bets and does not link to a bookmaker.` · `Probabilities are estimates. They are often wrong, and a high number is not a promise.` · `The quotes shown come from bookmakers, for information only. They may be out of date or wrong.` · `Tips of the day and every forecast are not betting advice. Please do not use them to place real bets.` · `There is no guarantee of any result, and no guarantee that the app is free of mistakes or always available.` |
| Tips, heading | `Tips of the day  ·  Today` (or `Tomorrow`, `Sat 21 Nov`); fold arrow `Show tips` / `Hide tips` |
| Tips, source chip | `Source: Auto` / `Source: My model` / `Source: Shared` (tap to change) |
| Tips, card | pick `Arsenal to win`, `1X · Home or draw`, `X2 · Draw or away`, `12 · Home or away`; line `62%  ·  1.45  ·  My model` (or `Shared`) |
| Tips, none | `No tips today` / `No tips tomorrow` / `No tips for Sat 21 Nov`, then one of: `No matches left to play.` · `No bookmaker quotes are stored for these matches yet.` · `No outcome has a quote of 1.35 or more.` · `My model has no numbers for these matches. Try Source: Auto.` |
| Tips, info dialog | `How tips are chosen`: `A tip is the outcome the model rates most likely for a match, out of: either team to win (1 or 2) or a double chance (1X, X2, 12). Only outcomes with a bookmaker quote of 1.35 or more count. We show the 5 most likely, from matches that have not started. Tips use My model where it covers the match, otherwise the Shared forecast. Tips are estimates and often wrong. They are not betting advice, and all money in this app is virtual.` |
| Filter sheet, switch | `Group by competition` / `Each competition shows all matches of its round, in kickoff order, with their dates. Applies when the list is sorted by kickoff time.` (changed 20 Nov, C36) (while a forecast sort is on: `Off while the list is ranked by a forecast number.`) |
| Competition header | flag, competition name, number of matches (TalkBack: `LaLiga, 3 matches`); no name: `Other matches` |

House rules check: `Tips of the day` and `tip` are the owner's words (the C-list bans the phrase "hot tip" and "tip of the day"; this is the plural heading the owner asked for). "Odds" is not used in the tips strings; "quote" is.

## C36 — Folding competitions and round sections (20 Nov, Mobile, owner feedback). Proposed wording, UX to confirm.

| Where | Text |
| --- | --- |
| Competition header (spoken) | `Bundesliga, 7 matches, expanded. Hide matches` / `..., collapsed. Show matches` |
| Header title with a known round | `Bundesliga · Round 12` (a chevron shows folded or open; the count reads `7 matches`) |
| Filter sheet, section | `Competitions`: chips `Collapse all` and `Expand all`, note `Tap a competition in the list to fold it. This remembers your choice.` |
| Row time in round sections | date over time: `Sat 21 Nov` / `15:00` (no new words) |
