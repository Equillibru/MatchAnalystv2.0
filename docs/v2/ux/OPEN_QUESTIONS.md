# Bet Analyst v2 — open questions from Product and UX

Owner: Product and UX agent. Phase 0 document.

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

Still open inside the settled items, and listed below under their own numbers: who sees a shared
practice bet in the feed (OQ-8); the length and number of prize titles, which follow the
recommended 40 characters and 10 ranks until someone objects; whether practice bets have any
limit on stake size, where the recommendation is none because nothing depends on it.

## The ones to decide next

The questions marked High below now block the Backend-Mobile contract: OQ-4, OQ-5, OQ-11, OQ-14,
OQ-26. OQ-32 (team images) blocks M6.

### OQ-32 (High) — Team badges and flags: does the feed supply them, and in what form? (new, M6)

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

### OQ-6 (Medium) — Email-link sign-in on a directly installed app

Opening an emailed link straight into an app that is not from a store depends on how links are
verified for the build, which Mobile and Backend have not yet confirmed. **Recommended default:**
keep the email link as the PRD says, and include a 6-digit code in the same email that can be
typed into the app. Reason: the code works on any phone and when the email is read on another
device; it is the same sign-in method, not a new one. Unverified: whether the chosen backend's
email sign-in offers a code alongside the link.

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

### OQ-14 (High) — What deleting an account does to tournaments

A3 says a user can delete "their account and data". T3 and the append-only ledger mean other
members' standings depend on that user's bets.

**Recommended default:** personal data is deleted (profile, email, settings, note, learned
patterns, practice bets, feed posts, links). Tournament bets and ledger entries stay, detached
from identity, shown as "Deleted user". If the user created a running tournament it continues and
settles automatically; nobody can make corrections in it. Reason: removing the rows would change
other people's history and break the ledger; keeping them without identity is the smallest
retention that keeps tournaments correct. The owner should confirm this reading of "and data".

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

### OQ-5 (High) — When a bet locks, and whether it can be cancelled before then

T4 says a bet "locks at kickoff". For a multi-match bet there are several kickoffs, and the PRD
does not say what is possible before the lock. **Recommended default:** a bet locks at the kickoff
of its earliest leg; S2 visibility uses the same moment; before the lock the owner may cancel the
bet (stake returned, recorded in the ledger) but not edit it. Reason: "locks" implies something
is possible beforehand, and one moment for lock and visibility is easy to explain. Alternative: a
bet is final when placed, and "lock" only means no bets after kickoff; this is simpler for the
ledger and should be chosen if the owner did not intend cancellation.

Consequence, accepted by the owner on 13 Nov (see "Settled 13 Nov"): because a tournament bet is
hidden until its earliest kickoff, a copy (S3) of it always loses at least the earliest leg, and a
one-match tournament bet cannot be copied. If the lock moment were changed by this question, that
accepted limit would change with it.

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
it shows the placeholder until kickoff, to members and non-members alike. There is no public web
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
