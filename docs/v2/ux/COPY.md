# Bet Analyst v2 — key wording

Owner: Product and UX agent. Phase 0 document.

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

> Bet Analyst is a simulation. Every balance, stake, payout and prize in it is virtual. Nothing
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

> Bet Analyst is for adults. If you are under 18, please sign out.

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
| Bet refused: locked while cancelling | `This bet has locked because its first match has started. It can no longer be cancelled.` |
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

Placement confirmation, tournament bet:

> Other members of {tournament} can see this bet from kickoff ({time}). Until then only you can
> see it.

Placement confirmation, practice bet:

> Only you can see this bet unless you share it.

Share sheet, tournament bet before kickoff:

> Until kickoff ({time}) others see only that you shared a bet, not what is in it. From kickoff
> they see the picks, odds and stake.

Share sheet, tournament bet after kickoff, or practice bet:

> People who can see this will see the picks, odds and result straight away.

Share sheet, "Post to feed" help:

> A tournament bet is seen by members of that tournament. A practice bet is seen by members of
> every tournament you are in.

Share sheet, "Share link" help:

> Anyone you send the link to can open it if they have a Bet Analyst account.

Placeholder card in the feed and by link:

> {name} shared a bet in {tournament}. Hidden until kickoff at {time}.

Another member's bet list before kickoff:

> {n} open bets. Hidden until kickoff.

Link that cannot be shown (deleted, unshared, blocked, not allowed):

> This bet is not available.

### Copying (S3)

Copy button when every pick can be copied: `Copy`. When some matches have started:
`Copy {n} of {m} picks`.

Line on a hidden tournament bet (before kickoff):

> You can copy this from kickoff, with the picks whose matches have not started by then.

Sheet before copying a practice bet with picks left out:

> {n} of {m} picks can be copied. The other {k} are in matches that have started, and a pick
> cannot be copied after kickoff.

Sheet before copying a tournament bet (always has picks left out):

> {n} of {m} picks can be copied.
>
> A tournament bet stays hidden until its first match starts. By then that match is under way,
> and a pick cannot be copied after kickoff. So a tournament bet always copies with fewer picks.

Sheet buttons: `Copy {n} picks` · `Cancel`

In place of the Copy button, practice bet, every match started:

> This bet can't be copied. Every match in it has started.

In place of the Copy button, tournament bet, every match started (including every tournament bet
on a single match):

> This bet can't be copied. Tournament bets only appear at kickoff, and every match in this one
> has started.

In place of the Copy button, owner has turned copying off:

> {name} has turned copying off.

Line in the copier's builder:

> Copied from {name}. Odds are today's, not the original {odds}.

Second line when picks were left out:

> {n} of {m} picks. The others had already started.

If the last match starts between seeing the button and tapping it:

> Every match in this bet has now started, so there is nothing to copy.

## C10 — Sharing and copying switches (S4)

Switch 1: `Let others copy my bets`

> When this is off, nobody can load your shared bets into their builder.

Switch 2: `Sharing`

> When this is off, you cannot post bets to the feed or share them by link. Bets you already
> shared are removed from the feed and their links stop working.

Fixed note under switch 2:

> Members of a tournament can always see each other's bets in that tournament from kickoff. That
> is part of playing in a tournament and is not changed by this setting.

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

> Join my Bet Analyst tournament "{name}". Code: {CODE}. {link}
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
| Email sent | `We sent a sign-in link to {email}. Open it on this phone.` |
| Link did not work | `That link did not work. It may have expired or been used already.` Button: `Send a new link` |
| Google sign-in failed | `Could not sign in with Google. Try again.` |
| Upgrade notice from v1.3 | `Bet Analyst now runs as a shared service. Matches, predictions and tournaments come from the server, so the app no longer needs your API keys. The keys stored on this phone have been deleted. Scheduled scans and their alerts are gone.` |
| Delete account, heading | `Delete your account` |
| Delete account, what goes | `Deleted for good: your profile, your email address, your assistant settings and note, what the assistant learned, your shared posts and links, and your practice bets.` |
| Delete account, what stays | `Kept without your name: your bets in tournaments, shown to other members as "Deleted user", because their standings depend on them.` |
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
