# Bet Analyst v2 — open questions from Product and UX

Owner: Product and UX agent. Phase 0 document, revised in phase 1.

**Status after the 22:31 decision (D1, Option A), 16 Nov:**

- Closed: the question of how the on-device model sits beside the server forecast (PRD D1). Answer:
  side by side, labelled, bets priced from the server.
- New and open: OQ-40 (label pair, disagreement threshold, whether My model may order "For you").
- Still open and unchanged: OQ-1x to OQ-39 as listed below. OQ-19 (model accuracy charts) now
  also asks whether the "My model" screen shows its own accuracy; recommended: no, only "Learned
  from {n} matches". OQ-32 (badges) and OQ-38 (pilot bets) still block, as before.
- Sign-in: Google in Testing mode needs the owner to add each friend as a test user
  (`ACCEPTANCE.md` A1.10 to A1.16). Open item: whether Testing mode's session expiry hurts
  friends (A1.15, to confirm in phase 1). Publishing the consent screen later removes the list.

**Changed on 16 Nov** (owner decisions of 15 and 16 Nov):

- OQ-5 (lock and cancellation), OQ-6 (email-link sign-in) and OQ-14 (account deletion) are
  settled and moved to "Settled 15 Nov", with the two points the QA review raised as D-2 and D-3
  (when a bet is revealed; what others see before then).
- The copying limit accepted on 13 Nov is restated: with per-leg reveal a tournament bet cannot
  be copied at all.
- New section "Raised by the decisions of 15 and 16 Nov": OQ-33 to OQ-39, each with a recommended
  default. The documents follow those defaults.
- OQ-9 and OQ-32 reworded to match.

These are decisions that `docs/v2/PRD.md` does not settle and that change what a screen shows or
what a tester checks. Each has a recommended default and the reason. `FLOWS.md`, `ACCEPTANCE.md`
and `COPY.md` are written to the recommended defaults and name the question (OQ-n) wherever they
rely on one, so a different decision shows exactly what must be rewritten.

Nothing here adds scope. Where a question arises because the PRD may be incomplete or two
requirements pull against each other, that is said in the question.

Priority: **High** means the answer changes the database or server design and is needed before
Backend and Mobile agree their contract. **Medium** is needed before the phase that builds it.
**Low** can be decided during the build.

## Settled 13 Nov

The owner decided these on 13 Nov 2026. They are now in the Decisions table of `docs/v2/PRD.md`
and are stated as decided behaviour in `FLOWS.md`, `ACCEPTANCE.md` and `COPY.md`. Their numbers
are retired and not reused.

| Was | Question | Decision |
| --- | --- | --- |
| OQ-1 | Does turning sharing off (S4) hide a user's tournament bets from fellow members after kickoff? | No. Turning sharing off stops feed posts and links only. Tournament members always see each other's tournament bets from kickoff. |
| OQ-2 | What is a bet "outside tournaments" (S2)? | A practice bet: no balance, settled automatically, private unless shared, excluded from the lifetime record. |
| OQ-3 | What is a "virtual prize" (T2, T6)? | A title typed by the creator per final rank, shown as a trophy on the winner's profile, with no balance value. |
| (finding under OQ-5) | Tournament bets appear at kickoff (S2) and copies drop kicked-off legs (S3), so a tournament bet always copies with fewer legs and a one-match tournament bet cannot be copied. | Accepted for now as a known limit: copying mainly serves practice bets. The app explains the reason to the user wherever Copy is reduced or absent (`FLOWS.md` 10.4, `COPY.md` C9). |

## Settled 15 Nov

The owner decided these on 15 Nov 2026 (PRD Decisions, "Decisions of 15 Nov"; requirements A1,
A3, T4, S2). Their numbers are retired and not reused.

| Was | Question | Decision |
| --- | --- | --- |
| OQ-5 | When does a bet lock, and can it be cancelled before then? | A bet locks when its first leg kicks off, by server time. Until then its owner can cancel it and the stake is returned. No editing. (`FLOWS.md` 9.4, `COPY.md` C24, criteria T4.4, T4.5, T4.8 to T4.14.) |
| OQ-6 | Email-link sign-in on a directly installed app, with a one-time code as fallback | Dropped. Sign-in is with Google only: the backend's free tier cannot send the email. The email link, the code and their wording and criteria are removed. |
| OQ-14 | What does deleting an account do to tournaments? | The user's tournament bets stay and are shown as "Deleted user". Everything else of theirs is removed. The deletion screen says so before the user confirms (`FLOWS.md` 16, `COPY.md` C22). Details the decision does not cover are in OQ-37. |
| (QA review D-2) | Is a tournament bet with several matches revealed whole at its first kickoff? | No. It is revealed leg by leg, each leg at its own kickoff (`FLOWS.md` 10.2). |
| (QA review D-3) | What do others see of a tournament bet before kickoff? | Only that a bet exists, as a count ("1 bet placed, not shown yet"). Never legs or stake. The leaderboard must not reveal a hidden stake (`FLOWS.md` 10.2, 11.2). |
| (copying limit, 13 Nov) | How far can a tournament bet be copied under per-leg reveal? | Not at all by another member: a leg that is shown has kicked off, and a kicked-off leg cannot be copied. This follows from the two rules and adds nothing new; the PRD already accepts that copying mainly serves practice bets. The app says so in one line (`FLOWS.md` 10.4, `COPY.md` C9). Copying of practice bets is unchanged. |

## Decided 16 Nov: pilot on free data

Not one of the numbered questions, but it changes what is built first. Phases 1 and 2 run on the
free sources: fewer competitions, slower odds updates, no injuries, lineups or match statistics,
no saves or offsides markets, a thinner written analysis. The subscription is decided at the end
of phase 2. `FLOWS.md` section 20 describes the pilot; `ACCEPTANCE.md` tags what waits. What it
leaves open is in OQ-38 and OQ-39.

## Still open inside the items settled on 13 Nov

Listed below under their own numbers: who sees a shared
practice bet in the feed (OQ-8); the length and number of prize titles, which follow the
recommended 40 characters and 10 ranks until someone objects; whether practice bets have any
limit on stake size, where the recommendation is none because nothing depends on it.

## The ones to decide next

The questions marked High now block the Backend-Mobile contract: OQ-4, OQ-11, OQ-26, and the new
OQ-33 and OQ-34 (what the server sends of a partly shown bet and on the leaderboard). OQ-38
decides what a pilot user can bet on and is needed before phase 2. OQ-32 (team images) blocks M6.

## Raised by the decisions of 15 and 16 Nov

`FLOWS.md`, `ACCEPTANCE.md` and `COPY.md` follow the recommended defaults below. None of these is
a conflict between two decisions; each is a point the decisions leave unsaid.

### OQ-33 (High) — A partly shown bet: when are the stake and the payout odds shown? (new)

S2 says others never see a bet's "legs or stake" before the reveal, and the reveal is per leg. A
stake and a payout price belong to the whole bet, not to a leg. **Recommended default:** the
stake is shown from the bet's first kickoff, which is also when the bet can no longer be
cancelled. The payout odds, combined probability and possible return are shown only when every
leg has kicked off. Each shown leg carries its own odds at placement. Reason: the stake tells
nothing about the hidden legs, and showing it at the lock lets the leaderboard catch up at a
moment everyone can understand; the payout odds divided by the shown legs' odds would give away
the price of the hidden legs. Alternative: hide the stake until the last leg kicks off, which
keeps leaderboard balances behind for days on a long bet.

### OQ-34 (High) — Which balance the leaderboard shows (new)

The leaderboard must not reveal a hidden stake. **Recommended default:** every row, the viewer's
own included, shows the balance without taking off stakes on bets whose first match has not
kicked off; the stake comes off at that kickoff. All members therefore see the same table. The
viewer additionally sees their own available balance. A fixed line on the leaderboard says that
such stakes are not shown yet (`COPY.md` C26). Reason: one table for everyone, and no balance or
rank moves because someone placed or cancelled a bet. Alternative: the viewer's own row shows
the available balance, which makes each member's table differ from the others'. Note for
Backend: this needs a second, member-visible balance figure beside the ledger balance.

### OQ-35 (Medium) — How much a count may say (new)

The decision allows a count of bets. Three details follow. **Recommended defaults:** (1) a partly
shown bet says how many picks are still to come ("2 more picks"), because a number of picks names
no match; (2) the feed placeholder for a shared tournament bet shows no kickoff time and no
countdown, because a time can point to the match; (3) nothing shows when a hidden bet was placed.
Reason: these keep to "a count, never legs or stake". QA's threat model preferred no counts at
all; the owner chose a count, so QA should confirm that the number of hidden picks is acceptable.
Alternative for (1): "More picks to come", with no number.

### OQ-36 (Low) — Cancelling a practice bet (new)

The decision says "a bet"; requirement T4 is about tournament bets. **Recommended default:** a
practice bet can be cancelled by its owner under the same rule, until its first leg kicks off,
with nothing returned because there is no balance. No limit on how many bets a user may cancel.
Reason: one rule is easier to explain than two, and a cancelled practice bet affects nobody else.

### OQ-37 (Medium) — Account deletion: what "everything else" covers (new)

The decision keeps tournament bets as "Deleted user" and removes everything else. Points it does
not name, with **recommended defaults:**

1. A tournament the deleted user created, with other members in it: it stays and settles
   automatically, the creator is shown as "Deleted user", and nobody can make corrections. Reason:
   the kept bets need their tournament. Unresolved: whether the admin should be able to correct.
2. The corrections that user made as creator stay in the log under "Deleted user" (T7 requires
   the log to stay visible).
3. Bets still open at deletion keep running and settle; they cannot be cancelled afterwards. The
   deletion screen says so.
4. A prize the deleted user had won stays on the tournament's prize list under "Deleted user";
   the trophy on their profile goes with the profile.
5. Two deleted members of one tournament are both shown as "Deleted user" and cannot be told
   apart by name. Accepted as the simplest reading; a number ("Deleted user 2") is the
   alternative.
6. Reports made by or about the user are admin records, not shown in the app. Whether they are
   removed is for Backend and QA to settle with the owner.

### OQ-38 (High for phase 2) — What a pilot user can bet on (new)

The pilot has single bets in tournaments. Two points are not decided. (1) Model-priced bets are
part of the builder requirement B5, which waits; yet the free odds sources may carry bookmaker
odds for few markets (to be confirmed in phase 1). (2) Practice bets belong to the sharing
requirements, which wait. **Recommended defaults:** in the pilot a single can be placed only on
an outcome that has bookmaker odds, and only in a tournament; model-priced singles and practice
bets arrive with the builder. Reason: this keeps to the plan's phase order and adds nothing.
Consequence the owner should weigh: if the free sources give odds for match result only, pilot
tournaments are match-result tournaments. Alternative: allow model-priced singles (model price
less the 5% margin) in phase 2, which needs the pricing rule of OQ-26 earlier.

### OQ-39 (Medium) — Pilot coverage and odds age: to be confirmed in phase 1 (new)

Not in the repository, and not assumed by any document here: which competitions the pilot
covers; which markets have bookmaker odds; how often odds are refreshed within the free credits;
whether the free sources supply team images (see OQ-32). **Recommended defaults for the screens:**
the app lists only what the server reports as covered; the server, not the app, marks a price as
older than its refresh interval, and the app then adds "They may have changed."; no screen
states a number of competitions or a refresh time that the server did not send. Owner of the
facts: Model and Data, in the pilot data plan.

### OQ-32 (High) — Team badges and flags: does the feed supply them, and in what form? (new, M6)

Note, 16 Nov: the phase 0 data check has not run against the live feed, and the pilot uses the
free sources. Whether those supply images is to be confirmed in phase 1; the placeholder covers
every gap meanwhile.

M6 says images "come from the data feed". The PRD's Decisions table says the phase 0 data check
is to confirm that the feed supplies them, and that the right to show official badges must be
checked before any public release. Product and UX has not verified any of this and has assumed
no source. Open points, for Model and Data, Backend and the owner:

1. Does the feed supply an image for every club and national team in the 22 competitions, and
   are national teams supplied as flags or as federation crests? M6 asks for the country flag.
2. Format and size: `FLOWS.md` section 19 draws badges at 20, 24 and 48 dp, which needs a source
   of roughly 150 pixels or more to stay sharp. Whether the supplied images are large enough, and
   whether they have transparent backgrounds, is unknown.
3. Delivery: whether the phone fetches images from the provider's address or from the project's
   own backend, and whether either counts against a request quota or the free tier's storage and
   bandwidth. The app must not hold a provider key, so an image address that needs a key cannot
   be used from the phone.
4. Cache period before an image is checked again.
5. Badges with dark artwork may be hard to see on the dark theme.
6. Rights: flagged in the PRD for a public release; not a blocker for the friends release.

**Recommended defaults:** show what the feed supplies and the placeholder otherwise; if the feed
gives a federation crest instead of a flag for national teams, show it rather than nothing and
tell the owner; the server passes an image address per team and says whether it is a badge or a
flag; cache for 30 days; show images unaltered with no backing plate, and revisit point 5 on the
owner's phone. Reason: these keep M6 working with whatever the data check finds, since the
placeholder already covers every gap, and avoid building anything before the source is known.

## Accounts

### OQ-7 (Medium) — Form of the 18+ confirmation

**Recommended default:** a self-declared checkbox with the time recorded; no date of birth, no
document check. Reason: the PRD says "store the minimum"; the audience is the owner's friends. A
public release would probably need more, and that is a later decision.

### OQ-24 (Low) — Display-name rules

**Recommended default:** 3 to 20 characters, not required to be unique, changeable at any time;
abuse handled by report. Reason: small invite-only groups know each other; uniqueness adds
friction. Unresolved: whether to filter names against a word list.

### OQ-25 (Medium) — Terms of use and Privacy notice

A1 requires acceptance of terms, and the Compliance section requires that profiling is explained,
but nobody is assigned to write the legal texts. **Recommended default:** the owner supplies or
approves the two texts before phase 1 ends; the app stores the accepted version and asks again
only when the version changes. `COPY.md` C16 is offered as the plain-words profiling section.

### OQ-13 (Medium) — What a block does between two members of the same tournament

**Recommended default:** the block hides feed posts, shared bets, links and profiles in both
directions and stops either joining tournaments the other creates later (shown as "code not
found" so the block is not revealed). In a tournament they already share, both stay and both
still appear on the leaderboard with rank and balance, but neither can open the other's bets.
Reason: a leaderboard with missing rows is wrong for everyone; removing someone from a running
tournament because of a block would let a block be used as a weapon.

### OQ-29 (Low) — Reports: what the admin receives and what the reporter hears back

**Recommended default:** the report holds reporter, reported user, reason, optional text, time and
the bet or tournament it was raised from. The admin reads reports in the backend's own console;
no admin screen is built in the app. The reporter gets a "sent" confirmation and no outcome
message. Reason: A4 only requires that reports reach the admin; an outcome channel would be a
messaging feature, which is a non-goal. Unresolved: what the admin can do (rename, remove a user)
and with what tool.

## Matches and predictions

### OQ-19 (Medium) — Model accuracy charts

v1.3 Stats shows model accuracy (Brier scores, calibration) computed from scans stored on the
phone. v2 has no on-device scans; the PRD describes a weekly scoring report on the server but no
requirement shows it to users. **Recommended default:** remove these charts from the app in v2.
Reason: showing them needs a new server endpoint that no requirement asks for. If the owner wants
them, a read-only "How accurate is the model" page fed by the weekly report would fit the "no
promise to beat the bookmaker" stance; that is a scope addition for the owner.

### OQ-31 (Low) — Which over/under lines and double-chance outcomes are offered

The PRD names the markets but not the lines. **Recommended default:** over/under goals at 0.5,
1.5, 2.5, 3.5 and 4.5; double chance as 1X, X2 and 12. Reason: all are read from the scoreline
table; bookmaker prices may exist only for some lines, and the rest would be model-priced. To be
confirmed by Model and Data.

### OQ-18 (Medium) — v1.3 notifications

v1.3 posts "Scan ready", threshold alerts and "Results settled" notifications. The PRD lists push
notifications as a non-goal and forbids notifications that urge betting. **Recommended default:**
v2 posts no notifications at all and does not ask for the notification permission. Reason:
scheduled scans no longer exist; "Results settled" would need either push or background polling.
Users learn of results when they open the app. Unresolved: whether the owner wants a
locally-generated "results are in" notice later.

## Bet builder

### OQ-4 (High) — What the odds cap does to a bet above it

B6 says combined odds "are capped". **Recommended default:** the bet is allowed and its payout
odds are set to the cap, with the uncapped figure shown struck through. Reason: this is the
literal reading and never blocks a user who has reached 20 legs. Alternative: refuse the bet
until legs are removed, which is simpler to explain but frustrating. Also unresolved: the range a
creator may enter for the cap; the recommended range is 2 to 500, with 500 as both default and
maximum, so that no tournament exceeds the PRD's stated default without the owner saying so.

### OQ-26 (High) — Same-match groups inside a multi-match builder, and how the margin is applied

B5 gives bookmaker odds to "multi-match legs that have them" and model price less margin
"otherwise". It does not say what happens when a multi-match builder holds two legs from one of
its fixtures. **Recommended default:** legs are grouped by fixture; a fixture with one leg uses
its bookmaker odds if present; a fixture with two or more legs is priced as one group from the
joint model less the margin; the groups are then multiplied. Reason: it applies B3 everywhere and
never multiplies dependent legs.

Also to be fixed by Backend and Model, because the acceptance examples depend on it: whether "less
a 5% margin" means fair odds multiplied by 0.95 or probability inflated by 5%, and the rounding of
displayed odds. The examples in `ACCEPTANCE.md` (B5.2, B5.3) use probabilities where both readings
give the same two-decimal result.

### OQ-27 (Medium) — One bet in the builder at a time

The v1.3 slip holds several entries and turns each into a separate bet. **Recommended default:**
the v2 builder holds exactly one bet; several singles are placed one after another. Reason: B1
defines the builder as one bet of up to 20 legs; mixing "these legs are one bet" with "these are
separate bets" in one sheet is the most likely source of mistaken stakes.

### OQ-28 (Low) — Redundant legs

B4 rejects contradictory legs. It says nothing about a leg implied by another in the same match
("Over 2.5" with "Over 1.5"). **Recommended default:** refuse the second leg with a plain message.
Reason: it adds a leg toward the 20 without changing the bet and confuses the price. If the owner
prefers strict PRD scope, allow such legs; the joint model prices them correctly either way.

### OQ-22 (Medium) — Odds that move between pricing and placing

T4 records "the odds at placement". **Recommended default:** the server prices again when the bet
arrives; if payout odds differ from what the user saw, the bet is not placed and the user is shown
old and new odds to confirm. Reason: a user should never get odds they did not see. Alternative:
accept automatically when the odds improved.

### OQ-20 (Medium) — Who writes the P4 explanation

P4 asks for "a written explanation" of any builder. If each request calls the Claude API it draws
on the 8 euro monthly cap, which the PRD reserves in its description of the match analyst.
**Recommended default:** the explanation is assembled by the server from the pricing result using
fixed sentence patterns, varied by the user's settings; no per-request Claude call. Reason: cost
is predictable and the text cannot state a number that differs from the price. To be confirmed
with Backend against the budget.

## Tournaments

### OQ-10 (Medium) — v1.3 tournament rules that T2 does not list

The v1.3 form has goal balance, minimum and maximum single odds, "stake % above threshold",
"prefer double chance" and "one bet at a time". T2's list has none of them. **Recommended
default:** treat T2 as complete and drop all six. Reason: T2 says what the creator sets; "prefer
double chance" is a personal preference and now belongs to assistant settings. The owner's v1.3
tournament used "one bet at a time" and a minimum single odds of 1.35, so the owner should confirm
they are meant to go.

### OQ-11 (High) — Start, end, close, and the window for corrections

T2 has "dates"; T6 credits prizes "when the tournament closes"; T7 allows corrections without
saying until when. **Recommended default:** a bet may be placed only if every leg kicks off on or
after the start date and before the end of the end date, in the time zone fixed at creation. The
tournament is "Ended - settling" after the end date and becomes "Closed" 24 hours after its last
bet is settled or voided; prizes are credited at that moment and no correction is possible
afterwards. Reason: the 24 hours give the creator time to void a wrong settlement before prizes
are fixed; because a missing result voids after 48 hours, closing always happens within about
three days of the last match.

### OQ-12 (Medium) — Limits on the creator's correction power

**Recommended default:** the creator may void any settled bet including their own; a reason is
required; a void cannot be reversed. Reason: T7 gives the power to "the creator" without
exception, and the public log is the safeguard. Unresolved: whether the admin can reverse a
creator's void on appeal.

### OQ-15 (Medium) — A member whose balance reaches zero

**Recommended default:** the member stays on the leaderboard and can place no further bets in
that tournament; there is no top-up. Starting balance must be above 0. Reason: a top-up is a
balance change outside the ledger's bet-and-settle entries (T3). v1.3 allowed a starting balance
of 0 with balances typed in by hand; that has no meaning on a server ledger.

### OQ-23 (Medium) — Late joining, leaving, size, and who may invite

**Recommended default:** anyone with the code can join until the end date and starts with the full
starting balance; every member can see and share the code; a member may leave but not rejoin; no
member limit is shown (the PRD expects tens of users in total). Reason: the simplest rules for a
group of friends. Unresolved: whether the creator may remove a member.

### OQ-16 (Medium) — The unit shown for virtual money

v1.3 formats balances as dollars (`$1,234.56`). **Recommended default:** show a neutral unit, for
example "credits" or a coin symbol, never a currency sign. Reason: the Compliance section asks for
a clear statement that money is virtual; a currency sign on every balance works against it and
would matter for a later public release.

### OQ-17 (Medium) — v1.3 on-device data and the one-time import

The plan lists a "one-time import of v1.3 history" in phase 1 but not where it goes.
**Recommended default:** offer the import once after first sign-in; imported tournaments and bets
become a read-only "v1.3 archive" visible only to that user, shown under Bets, not counted in the
lifetime record and not placed in any server tournament. Reason: those bets were settled by hand
on one phone and cannot be verified, so they should not sit beside server-settled results.
Between phase 1 and phase 2 the Tournaments and Bets tabs would show this archive only.

## Sharing

### OQ-8 (Medium) — Who sees a feed post

S1 says "a feed seen by their tournament members". Practice bets are now decided (private unless
shared), which makes the second half of this question live. **Recommended default:** a tournament
bet posted to the feed is seen by members of that tournament only; a practice bet posted to the
feed is seen by members of every tournament the sharer is in. One Feed tab shows all of it with a
filter per tournament. Reason: a tournament bet's stake and balance only mean something inside
that tournament.

### OQ-9 (Medium) — Who can open a share link

**Recommended default:** a link opens only in the app, for a signed-in user. For a tournament bet
it shows only what the per-leg reveal allows (`FLOWS.md` 10.2), to members and non-members alike. There is no public web
view of a bet. Reason: the PRD has no web client, and an open web page showing bets would be the
nearest thing in the product to public gambling content.

### OQ-30 (Low) — What an invite or share link shows on a phone without the app

The app is installed directly, not from a store, so a link cannot send a new person to a store
page. **Recommended default:** a single static page with the invite code and the sentence "Bet
Analyst is installed by invitation; ask the person who sent this link." No download link, no
content. Reason: something must be at the address; this adds no feature. Unverified: where such a
page would be hosted on the free tier.

## Assistant

### OQ-21 (Medium) — What a reset (P5) clears

**Recommended default:** two choices. "Reset learned patterns" deletes the derived profile and
makes the assistant ignore bets placed before the reset; "Reset everything" also clears the P1
settings and the note. Neither touches bets, balances or the lifetime record. "My patterns" (P3)
still reports on all bets, because it is a report of facts and not something the assistant
learned. Reason: the ledger cannot be erased, so "reset" has to mean the assistant stops using
old history. The owner should confirm that P3 keeps its full history after a reset.

## Raised by decision D1 (16 Nov, 22:31)

### OQ-40 (Medium) — Labels and rules for "Shared forecast" and "My model" (new)

Decide: (a) the label pair (`FORECAST_LABELS.md` section 2; recommended pair 1, the owner's own
words); (b) the smallest disagreement that gets a sentence (recommended 5 points); (c) whether My
model may order the "For you" view or feed assistant text (recommended no: it is shown, not
used); (d) whether a reinstall, which loses learning, gets a warning on the My model screen
(recommended: one line "Learned from 0 matches" is enough). Documents follow the recommendations.
