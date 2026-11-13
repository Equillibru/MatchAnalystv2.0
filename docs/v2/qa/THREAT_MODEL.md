# Bet Analyst v2 — threat model

QA and Security agent, phase 0, 13 Nov 2026. Based on `docs/v2/PRD.md` as of commit `e8018fe`
(includes the owner decisions of 13 Nov: practice bets, trophy prizes, sharing switch, team images
M6) and `docs/v2/PLAN.md`.

Status of this document: it is a design review. No v2 backend, schema or workflow existed when it
was written, so every mitigation is a requirement on work still to be done, not a description of
something checked. Statements about how Supabase or GitHub Actions behave come from general
knowledge of those products and were not re-read against their documentation today: they are marked
**(unverified)** and the Backend and Mobile agents must confirm them when they build.

## 1. Scale and what is actually at stake

Tens of friends, virtual money, no prizes of real value. Nobody can steal money from a user. What
can really be lost:

| Asset | Why it matters | Worst realistic outcome |
|---|---|---|
| Provider keys and backend admin key (API-Football Pro, Claude API, The Odds API, Supabase service-role key, database password) | They cost the owner real money, and the admin key bypasses every access rule | Owner's Claude or API-Football bill run up; whole database read or rewritten |
| Integrity of the game (ledger, balances, bets, odds, settlement, leaderboard, trophies) | The whole point of the app is a fair contest between friends | Someone wins a tournament by cheating and the group stops trusting the app |
| Secrecy of tournament bets before kickoff | Copying the leader's bet is the cheapest way to cheat | A member sees or infers others' picks early |
| Personal data (email address, Google account id, display name, betting history, assistant settings and the free-text note, block and report records) | Small, but it is other people's data and the owner is responsible for it | Emails or betting patterns of friends exposed; deletion request not honoured |
| Shared predictions and written analysis | Shown to everyone, and they price model-priced legs | A manipulated analysis misleads all users or moves payout odds |
| The budget (30 euros a month) | The plan's own gate | A loop or an abuser exhausts the Claude cap or the provider quota; service stops |
| Availability and history | Free tier, no backups | A mistake or a paused project loses a month-long tournament |

## 2. Actors

| Id | Actor | Can do | Motivation |
|---|---|---|---|
| A1 | Curious friend in the same tournament | Has a valid account and session token; can run the app through a proxy on their own phone, read the APK, and call the backend API directly with their own token | Win; peek at others' bets; mischief |
| A2 | Tournament creator | Everything A1 can, plus set rules at creation, issue invites, void bets (T7), type trophy titles | Win own tournament; favour a friend |
| A3 | Outsider with the APK | Has the backend URL and the public (anon) key from the APK; can sign up if sign-up is open; can call any endpoint the anon key reaches | Free API use; scraping; vandalism. Rare while distribution is by direct install; the main actor at public release |
| A4 | Hostile or compromised web page read by the match analyst | Controls text that enters the Claude prompt through web search | Skew an analysis; plant a link; waste budget. Opportunistic, not targeted at this app |
| A5 | Contributor or agent with repository access; a pull request from a fork | Can change workflows and code; fork PRs run CI | Mostly accident (a secret echoed to a log, a debug dependency left in) |
| A6 | The owner or an agent making a mistake | Has admin access | None; this is the most likely cause of a real incident |

Not modelled: a skilled attacker targeting the owner's Google or GitHub account (mitigation is
two-factor authentication on both, which the owner should confirm), and attacks on the providers.

## 3. Ground rules the design depends on

These five rules carry most of the mitigations below. If any is dropped, the model must be redone.

- **R1. The client is not trusted.** The app only holds a user session and the public key. Every
  table has row-level access rules, with default deny. The app has no direct insert, update or
  delete right on ledger, bets, bet legs, balances, odds, forecasts, fixtures or results. All
  writes to those go through server functions that check the caller. (PRD T3, Architecture.)
- **R2. Server time only.** Any decision that depends on time uses the database clock. No request
  field carrying a time is ever believed.
- **R3. The server prices.** A placement request names legs and a stake. The server looks up or
  computes the odds. A price sent by the client is at most a "price I saw" for comparison.
- **R4. The ledger is append-only and is the only source of balances.** Balance = sum of ledger
  rows. No stored balance column that can be edited; corrections are new rows.
- **R5. Text from outside is data.** Web content, Claude output, provider text and user free text
  never decide a number, an access right or an action without a validation step written in code.

## 4. Threats

Severity is for the friends release. "Public" says how it changes if the app goes public.
Requirement ids are from the PRD; phases from the plan.

### T1. Changing a balance from the client (A1, A3) — High

How: call the database API directly with a valid token and insert a ledger row, update a bet's
stake, odds or status, or call a server function with crafted arguments (negative stake, someone
else's user id, a tournament the caller is not in).

Mitigations
- R1 and R4. Row-level rules on every table, written as "deny unless"; ledger and bets have no
  client write policy at all. *(T3; phase 2; Backend.)*
- Server functions take the user id from the session, never from an argument. *(Phase 2.)*
- Stake checks in the function, inside one transaction that locks the user's tournament balance:
  stake > 0, at most the balance, respects the staking rule (T2), at most 2 decimal places, finite.
  The lock stops two simultaneous requests each spending the whole balance. *(T3, T4; phase 2.)*
- Database constraints as a second line: stake > 0, odds > 1, foreign keys, and a trigger or
  revoked privileges that reject UPDATE and DELETE on the ledger for every role the API uses. *(T3.)*
- Functions that must run with elevated rights are few, listed in `docs/v2/backend/`, and each is
  reviewed by QA. In Postgres a "security definer" function runs with its owner's rights and
  bypasses row rules **(unverified detail)**; each one must check the caller itself. *(Phase 2.)*
- Test: the "hostile client" suite in the test plan runs every forbidden write with a real member
  token and expects a refusal. *(Phase 2 gate.)*

Public: same controls, plus rate limits.

### T2. Placing or editing a bet after kickoff (A1) — High

How: place at 90+ minutes when the result is known; edit legs or stake of an existing bet; exploit
a postponed fixture whose stored kickoff is wrong; exploit the gap between real kickoff and the
server learning of a time change.

Mitigations
- Bets are immutable once placed. No edit function exists. Whether a user may cancel before kickoff
  is an open question for Product; if allowed it is a server function with the same time check. *(T4.)*
- Placement checks `now() < kickoff` for **every** leg, in the same transaction that writes the
  bet, using the database clock (R2). *(T4; phase 2.)*
- A fixture status guard as well as the time: refuse unless the feed status is "not started". This
  covers a match moved earlier. *(T4; phase 2.)*
- A safety margin is worth considering (for example lock 1–2 minutes before the stored kickoff) to
  cover feed delay. Product decision; ask the owner. *(T4.)*
- Fixture times are refreshed on a schedule and again shortly before kickoff; a change to a kickoff
  time is logged. If kickoff moves **earlier** than an existing bet's placement time, that leg is
  voided at settlement. *(T5; phase 2.)*
- Settlement re-checks: a bet whose `placed_at` is not before the leg's actual kickoff is voided,
  not paid. This makes any hole in the placement check visible instead of profitable. *(T5.)*

### T3. Clock tricks (A1) — Medium

How: change the phone clock or time zone to make the app think kickoff has not passed; replay an
old request; send a forged `placed_at`.

Mitigations
- R2: the server ignores client time entirely; `placed_at` is set by the database. *(T4; phase 2.)*
- The app's countdown is display only. If the phone clock is off by more than a minute from the
  server time returned with every response, show server time. *(Mobile; phase 2.)*
- Replay: placement carries a client-generated request id with a unique constraint, so a repeated
  or retried request cannot create two bets (this also makes the "unsent bet slip" retry safe). *(T4.)*
- All times stored and compared in UTC; the app converts for display only. v1.3 already works in
  UTC internally (`data/remote/Http.kt:106-109`).

### T4. Stale or manipulated odds at placement (A1) — High

How: send a made-up price; send a price seen an hour ago that has since shortened; time bets around
the odds refresh to pick off stale lines after team news breaks (the realistic one).

Mitigations
- R3: the server sets the odds from its own latest stored snapshot or model price. *(T4, B5.)*
- The request may carry the odds the user saw. If the server price is **worse** for the user than
  what they saw, refuse with "odds changed" and the new price; never silently accept the client's
  number. If better or equal, place at the server price. *(T4; phase 2; Product to confirm wording.)*
- Freshness rule: each stored price has a fetch time (M1 already shows it). The server refuses to
  place on a bookmaker price older than a set age (suggest 6 hours normally, 30 minutes inside the
  last 3 hours before kickoff; Model and Data to tune against the request budget). *(M1, T4.)*
- The bet stores the price, its source (bookmaker or model), the snapshot id and the model version,
  so any dispute can be traced. *(T4.)*
- Sanity bounds on the feed: reject a snapshot whose odds are ≤ 1.0, whose implied probabilities
  sum outside a plausible band, or that moved by an implausible factor since the last one, and keep
  the previous one. *(M1; phase 1.)*
- Residual risk, accepted: the app refreshes odds on a budget, so a sharp member can still beat a
  line that is a few hours old. Among friends with virtual money this is "being good at the game".

### T5. Seeing other members' tournament bets before kickoff (A1, A2) — High

This is the confidentiality property the phase 3 gate tests. The direct route is easy to block;
the side channels are where it usually leaks.

| Route | How it leaks | Mitigation |
|---|---|---|
| Direct read | Select from bets or bet legs with a member token | Row rule: a tournament bet is readable by others only when `now()` ≥ the **earliest** leg kickoff (PRD S2 says "at kickoff"; for a multi-match bet "which kickoff" needs a decision — see open questions). Legs get the same rule as their bet. The creator has no extra read right |
| Feed (S1) | A feed row created at placement, or a count of "new bets" | Feed entries for tournament bets are produced by a query or view that applies the same rule; nothing about a hidden bet is in the feed table's readable columns |
| Shared link (S1) | The owner shares their own tournament bet by link before kickoff, or a link id is guessable | Sharing a tournament bet before its visibility time is refused by the server (otherwise two friends can collude trivially). Link ids are random (at least 128 bits), not sequential bet ids |
| Copy (S3) | Calling "copy" with someone's bet id returns its legs | Copy goes through the same read rule: if you cannot see the bet you cannot copy it. PRD notes copying tournament bets is of little use by design; the rule still has to hold |
| Leaderboard (T6) | Balance drops by the stake the moment a bet is placed; "bets placed" and "open bets" counts; hit rate changing | Decide and document what the leaderboard shows before kickoff. Recommended: show settled balance only (stakes of open bets not subtracted for other viewers), and no per-member open-bet count. Stake size alone reveals little, but with a minimum-stake rule and a short fixture list it narrows the guess |
| Timestamps | `placed_at` visible on a profile shows *when* someone bet, which hints at *what* when one match is near | Do not expose placement time of hidden bets |
| Counts and aggregates | "3 members have bet on this match", popularity bars, the assistant saying "most of your tournament backed X" | No per-fixture aggregate over hidden tournament bets, in the UI or in any function result. The assistant (P2, P3) reads only the caller's own bets |
| Realtime | A subscription to table changes delivers rows the user could not select | If realtime is used, confirm it applies row rules to change events **(unverified)**; simplest is not to enable it on bets |
| Error messages and ids | Sequential bet ids reveal how many bets were placed; a "not allowed" versus "not found" difference confirms a bet exists | Random ids; same error for hidden and non-existent |
| Lifetime record (A2 profile) | Record updates at placement | Update lifetime figures at settlement only |
| Practice bets | Private unless shared (decision of 13 Nov) | Row rule: owner only, unless a share exists. They never appear in tournament views |

Phases: T4 and T6 rules in phase 2 (bets exist from phase 2, so the read rule must exist then, not
in phase 3); S1–S4 in phase 3. The sharing switch (S4) must not affect the kickoff rule in either
direction: off does not hide tournament bets after kickoff, on does not reveal them before.

### T6. Invite code guessing and duplicate accounts (A1, A3) — Medium now, High if public

How: guess or enumerate invite codes to join a stranger's tournament; a forwarded invite link
spreads beyond the intended group; one person makes several accounts (email aliases, a second
Google account) to take several starting balances, to hedge every outcome across accounts, or to
return after being blocked.

Mitigations
- Codes are random with at least 64 bits of entropy (for example 12+ characters from a 32-symbol
  alphabet), generated on the server, not derived from the tournament id or name. *(T1; phase 2.)*
- Joining is a server function, rate limited per account and per IP, with the same answer for
  "wrong code" and "tournament full or closed". *(T1.)*
- The creator sets a member limit and can see the member list; joining closes at the tournament's
  start date unless the creator chose otherwise at creation. Whether the creator can remove a
  member is a product question; if yes, removal is logged like a correction (T7). *(T1, T2.)*
- A code can be revoked and reissued by the creator before the start date. *(T1.)*
- Duplicate accounts: among friends the control is social — real display names and a visible member
  list. Technical controls that are cheap and worth having: verified email only (magic link and
  Google both give this), normalise email case, one account per email. Do not attempt device
  fingerprinting; it is disproportionate and creates personal data. *(A1; phase 1.)*
- Practice bets have no balance and are excluded from the lifetime record (decision of 13 Nov), so
  extra accounts gain nothing outside tournaments. Trophies have no balance value.
- Public: add sign-up rate limits, captcha on email sign-in, and consider invite-only sign-up.
  Supabase free-tier email sending is tightly rate limited **(unverified)**, which is also an
  availability risk: an outsider can exhaust the hourly email quota and lock friends out of magic
  link sign-in. Google sign-in is the fallback.

### T7. Deep links: invites and shared bets (A3, A1) — Low now, Medium if public

How: v1.3 has no deep links (`AndroidManifest.xml:15-23`). v2 adds invite and bet links. A crafted
link could join the user to a tournament without asking, or open an attacker's page if link
parameters are used as URLs.

Mitigations
- Opening an invite link shows the tournament and asks for confirmation; it never joins silently. *(T1.)*
- Link parameters are ids or codes only, validated by shape; never a URL to load. *(S1; phase 3.)*
- If web links (https) are used rather than a custom scheme, verify the domain with Android App
  Links so another app cannot claim them. *(Phase 3; Mobile.)*
- A shared-bet link page, if it is viewable without the app, shows only what S2 allows and nothing
  about the owner beyond display name and avatar.

### T8. Creator abuse of the void power (A2) — Medium

How: the creator voids a rival's winning bet, or their own losing bet, late in the tournament;
voids repeatedly to steer the final ranking; or sets self-serving rules.

Mitigations
- Rules are fixed at creation and visible to every member before they join (T2). No rule edit
  function exists. *(T2; phase 2.)*
- Void is the only correction: the creator cannot edit a result, odds, stake or balance, and cannot
  re-settle to a chosen outcome. Voiding returns the stake (single) or re-prices without the leg
  (builder), by the same code path as the automatic 48-hour void. *(T7, T5.)*
- Every correction writes a row to an append-only log with who, when, which bet, the reason (free
  text, required) and the ledger effect; the log is visible to all members and a correction posts
  to the tournament feed. *(T7.)* Among friends, visibility is the real control.
- Limits enforced by the server: only settled bets; only within a fixed window after settlement
  (suggest 72 hours) and never after the tournament has closed and trophies are awarded; a bet can
  be voided once. *(T7.)*
- The creator's **own** bets: recommended that a creator cannot void their own bet without the
  admin (the owner) confirming. Product decision; listed in open questions.
- The reason text is user content shown to others: length limit, plain text rendering, covered by
  report and block (A4).
- Trophy titles are typed by the creator and shown on winners' profiles (decision of 13 Nov): the
  same user-content rules apply (length limit, plain text, reportable), and a title is frozen at
  creation like every other rule, so it cannot be rewritten after the result to insult the winner.

### T9. Exploiting model-priced legs and the 20-leg builder (A1) — High

Model-priced legs pay at the model's own probability less 5% (B5). Wherever the model is wrong in
a way a member can spot, that member has a steady edge, and a 20-leg builder multiplies it. This is
the most likely way the game gets broken without any "hacking".

How
- Mispricing hunting: same-match combinations and model-only markets (saves, offsides) where the
  model lags news the member already knows (a goalkeeper change, a red-card-prone referee).
- Correlation errors: legs the model treats as nearer independent than they are (B3 is meant to
  prevent this; an error here compounds across legs).
- Contradiction and duplication gaps (B4): near-duplicates ("over 1.5" + "over 2.5"), a leg implied
  by another, the same selection twice, or the same fixture reached through two provider ids.
- Arithmetic edges: products of 20 probabilities underflowing or rounding in the user's favour;
  payout rounding; odds cap applied to the display but not the payout; stake × odds overflow.
- Void re-pricing: adding a leg expected to be voided (a likely postponement, or a market with
  unreliable result data) to change how the rest re-prices (T5, B6 interaction).
- Mixing price sources: combining a bookmaker-priced leg with a model-priced leg on the same match
  to pick the better of the two prices for each.
- Cost attack: hammering the price-a-builder function (P4 adds a written explanation per request).

Mitigations
- One pricing function on the server, used for display, placement and settlement re-pricing. The
  app never computes payout odds. *(B2, B5; phase 3.)*
- Golden cases to 1e-6 against the reference (already a gate) **plus** property tests: combined
  probability never exceeds the smallest leg probability; adding a leg never raises it; order of
  legs does not matter; implied legs do not change the price; contradictory sets are rejected. *(B3,
  B4; phase 3 gate.)*
- Validation before pricing: at most 20 legs; each (fixture, market, selection) once; every fixture
  resolved to one internal id; allowed markets for this tournament only (T2); contradictions
  rejected (B4). *(B1, B4.)*
- One price source per match within a bet: all legs of a match priced from the joint model with the
  margin, or the single bookmaker price for a single leg. No mixing. *(B5.)*
- The cap (B6) is applied to the stored payout odds at placement and again after any re-pricing.
  A floor on combined probability (for example refuse below 1 in 10,000) avoids nonsense prices. *(B6.)*
- Money arithmetic in fixed-point or integer minor units; payouts rounded down. *(T3.)*
- Exposure limits on model-priced bets, set per tournament at creation with safe defaults: a
  maximum stake share and a maximum win per bet for model-priced legs. Product decision; without
  it, one mispriced line at maximum stake can decide a tournament. *(T2, B5.)*
- Count markets only in leagues with reliable statistics (already in the PRD), and a count-market
  leg with no result data voids under the 48-hour rule. Monitor the void rate per market.
- A weekly report of realised return on model-priced bets per market. If members collectively earn
  well above the 5% margin on a market, raise its margin or withdraw it. *(Scoring; phase 4.)*
- The analyst cannot move model prices (T12), so a member cannot seed a web page to shift a price.
- Rate limit pricing requests per user; the written explanation (P4) is cached per identical
  builder and counts against the Claude cap (T14). *(P4; phase 4.)*

### T10. Provider keys leaking through the APK, logs or repository (A3, A5, A6) — High

How: a key compiled into the app or left in a resource, `BuildConfig` field or `local.properties`;
the Supabase **service-role** key used in the app by mistake instead of the public key; a key
printed in a server function log, a workflow log or an error message returned to the app; a key
committed in a script, a notebook, a `.env` file or a data-check report; a key pasted into chat.

Mitigations
- Provider keys exist in exactly two places: GitHub Actions secrets and the backend's function
  secrets. Never in the repository, the app, or an agent's workspace (plan: working rules). *(Phase 0.)*
- The app contains only the backend URL and the public (anon/publishable) key. That key is designed
  to be public **(unverified)**; its safety depends entirely on the row rules in T1 and T5. *(Phase 1.)*
- Phase 1 gate "no key found in the built app": the repeatable APK scan in the test plan, run by
  the automated build on every change, not once. *(Phase 1 gate.)*
- The v1.3 key-entry screen, `EncryptedSettingsStore` key fields, the diagnostics key lines and the
  three provider clients are **removed** from the app in phase 1, not just unused, so no code path
  can send a key from a phone. The `logging-interceptor` dependency goes too (audit F10). *(Phase 1.)*
- Secret scanning on every push and pull request (a `gitleaks` job or GitHub's own secret scanning
  with push protection, whichever the repository's plan allows — **unverified**), covering full
  history. `.gitignore` gains `.env*`, `*.jks`, `*.keystore`, `supabase/.temp`. *(Phase 0/1.)*
- Server logging rule: never log request headers, full provider URLs (The Odds API key is a query
  parameter — audit F3) or provider response bodies. Errors returned to the app are fixed strings
  plus a request id. *(Phase 1; Backend.)*
- Data-check and scoring reports committed to the repository are generated from parsed data, never
  raw responses or request URLs. QA greps each report before merge. *(Phase 0; Model and Data.)*
- Each key has a spending limit set at the provider where the provider allows it (Claude: workspace
  spend limit at or near the 8 euro cap), so a leak has a ceiling. Rotation steps are written down
  once in `docs/v2/backend/`. *(Owner; phase 1.)*
- The service-role key and database password are used only by server functions and scheduled jobs.
  Model jobs that run from GitHub Actions should use a database role limited to the tables they
  write (forecasts, scores), not the service role. *(Phase 1; Backend, Model.)*

### T11. GitHub Actions secrets exposed through workflows and pull requests (A5, A3) — High

How: a workflow triggered by `pull_request_target` or `workflow_run` checks out and runs code from
a pull request with secrets available; a build step echoes a secret or uploads it in an artifact;
a third-party action referenced by a moving tag is changed upstream; a cached Gradle directory
carries a credential; the default workflow token has write permission and a compromised step pushes
to `main`; an agent's branch edits a workflow to print secrets.

Mitigations
- Two classes of workflow, kept apart *(phase 0; Mobile, Model, Backend; QA reviews every workflow
  change)*:
  - **Build and test** (`android.yml`, unit tests, secret scan, APK scan): trigger on `push` and
    `pull_request`. **No secrets** except, later, the signing key on `main` only. Safe to run on
    any branch or fork.
  - **Live** (`data-check.yml`, deploy, model jobs): trigger on `schedule`, `workflow_dispatch`
    and `push` to `main` only. These hold provider and backend secrets.
- Never use `pull_request_target`. Never check out pull-request code in a workflow that has secrets.
- Secrets in a GitHub **environment** (for example `production`) restricted to the `main` branch,
  with the owner as required reviewer for deploys if the plan allows it **(unverified for a
  private repository on a free plan)**. A workflow on an agent's branch then cannot read them even
  if it is edited to try.
- `permissions: contents: read` at the top of every workflow; raise per job only where needed.
- Third-party actions pinned to a full commit hash; prefer GitHub's own actions. Validate the
  Gradle wrapper jar in the build (it is a committed binary).
- Branch protection on `main`: pull request required, status checks required, no force push. The
  plan already says only the project manager merges and QA reviews; protection makes it true.
- No secret is ever passed on a command line or echoed; GitHub masks known secret values in logs
  **(unverified)** but not transformed ones (base64, URL-encoded, split). Uploaded artifacts
  (APK, reports) are scanned by the same patterns before upload.
- Fork pull requests: for a private repository this is moot. Before the repository is made public,
  set "require approval for all outside collaborators" and re-audit every workflow. *(Public.)*
- The signing key for release APKs is a secret used only by the `main` build; debug-signed APKs
  from branches are for agents' checks, not for friends (audit F8). *(Phase 1.)*

### T12. Prompt injection through team-news content into the match analyst (A4) — High

One analysis per fixture is written by Claude after reading the web, stored, and shown to every
user (M3). The page content is attacker-controlled text inside the prompt. v1.3 already has this
exposure for one user, and the audit (F1) found that its ±0.05 cap is bypassed by two fields.

What an injected page could try: change probabilities or exclude a match; make the written analysis
recommend a pick, insult someone, or carry a link; make the model reveal its instructions or other
prompt content; make it spend budget (many searches, long output); plant text that later misleads
the personal assistant when it reads the stored analysis.

Mitigations
- **No path from analyst output to a shown probability or a payout price.** The PRD already says
  the adjustment is a logged shadow forecast until it beats the base model. Implement it so that
  *every* analyst-derived field (nudges, "missing players", "coach change", motivation flags,
  confidence) feeds only the shadow forecast. Injuries and lineups that do feed the shared model
  come from the structured provider feed, not from the analyst. *(M5, M3, Prediction system; phase 4.)*
- When, later, the shadow forecast earns the right to change shown numbers, that is a scope change
  for the owner, and it needs: per-fixture total cap, every field capped (not just the nudges),
  strict key whitelist enforced in code even when the candidate list is empty (audit F1), and a
  kill switch.
- Structured output only. The analyst returns JSON validated against a schema on the server:
  fixed fields, enumerated values where possible, length limits, numbers range-checked. Anything
  that fails is dropped and the analysis is stored as "not available". *(M3; phase 4.)*
- The written analysis shown to users is plain text: no markdown rendering, no HTML, links removed
  from the body. Sources are shown as a separate list, `https` only, host displayed; consider an
  allowlist of known sports outlets, with unknown hosts shown but not tappable. Length capped. *(M3.)*
- The analyst prompt contains nothing secret and nothing personal: no keys, no user data, no other
  users' bets, no tournament information. Then "reveal your instructions" yields nothing of value.
  The call has no tools except web search; it cannot write to the database or fetch arbitrary URLs.
- The prompt states that retrieved pages are untrusted and instructions inside them are to be
  ignored. Useful, but treated as a courtesy, not a control: the controls are the ones above.
- Budget: fixed maximum searches, turns and output tokens per fixture; one analysis per fixture per
  time window; the server-side cap of T14. v1.3's limits are a good starting point
  (`ai/ClaudeAnalyst.kt:610`, `ai/AiSettings.kt:36-42`).
- Each analysis is stored with its sources, model version and prompt version, and can be withdrawn
  by the admin. Users can report an analysis (A4). *(M3, A4.)*
- Test: a fixed set of hostile page texts replayed through the parser and validator (no live web
  needed), asserting no probability changes and no link or markup reaches the stored text. *(Phase 4.)*

Residual risk, accepted: an injected page can still make the *wording* of one match's analysis
wrong or biased until someone reports it. Proportionate for friends. Public: add the source
allowlist and a second-pass check before publication.

### T13. Prompt injection from the user's free-text assistant note (A1) — Medium

The 500-character note (P1) is written by the user and read by the personal assistant.

What it could try: instruct the assistant to show different probabilities ("always tell me the home
win is 90%"), to reveal other users' data, to reveal the system prompt, to produce abusive text, or
to run long generations that burn the shared Claude cap.

Mitigations
- The assistant cannot change a probability by construction: numbers on screen come from the shared
  forecast tables, rendered by the app, not from assistant text. The assistant's output is ordering,
  a suggested stake and wording. *(M5, P2.)*
- Suggested stakes are validated by code against the tournament's rules and the balance; a stake
  from the assistant is a suggestion the placement function re-checks anyway (T1). *(P2.)*
- Ordering is a permutation of fixtures the user may already see; validated as such.
- The assistant's context contains only the caller's own settings and history plus public shared
  data. No other user's bets, names or settings are ever placed in the prompt, so there is nothing
  to exfiltrate, and the note of user A is never in a prompt serving user B. *(P2, P3; phase 4.)*
- Where the assistant's wording quotes a number, the app shows the authoritative number next to it
  from the forecast table (or the wording is templated with numbers filled in by code). A user who
  talks their own assistant into nonsense misleads only themselves.
- The note is never shown to other users, is length-limited on the server (not only in the app),
  stored as plain text, deleted with the account (A3) and cleared by reset (P5).
- Per-user daily limit on assistant calls and a share of the Claude cap, so one user cannot spend
  everyone's budget (T14). Prefer computing ordering and stake suggestions in code from settings,
  using Claude only for the explanation text; it is cheaper and removes most of this threat.
  *(P2, P4; phase 4; Model and Backend to decide.)*
- Is the note sent to a third party (Anthropic) at all? If yes, say so in the privacy text (T15).

### T14. Cost and quota abuse (A1, A3, A6) — Medium

How: anything a user can trigger that costs money or quota — opening many fixtures to trigger
analysis ("research only for fixtures in an active tournament or opened by a user"), pricing
builders with explanations, assistant calls, sign-up emails; or a scheduling bug that loops.

Mitigations
- The Claude cap is enforced on the server from the API's reported usage, checked before each call,
  with a hard monthly stop and a per-day sub-limit; v1.3's client-side estimate with a reset button
  (audit F7) is not carried over. A provider-side spend limit backs it up. *(Budget; phase 4.)*
- "Opened by a user" triggers analysis at most once per fixture per window, only within 48 hours
  of kickoff (PRD), only for signed-in users, and with a per-user daily limit on new triggers.
- Provider fetches are scheduled server jobs with a fixed daily request budget; no user action
  causes a provider call directly. *(M1; phase 1.)*
- Rate limits per user on placement, pricing, join, report and sign-in endpoints.
- Alerts to the owner at 50% and 80% of the Claude cap and of the provider quota.
- Public: the anon key allows unauthenticated calls to anything the rules expose; nothing that
  costs money may be reachable without a signed-in user.

### T15. Personal data and account deletion (A6, A1) — Medium now, High if public

Data held: email, Google subject id, display name, avatar choice, age confirmation and terms
acceptance (with time), bets and ledger, assistant settings, the free-text note, what the assistant
"learned" (P5), block and report records, server logs with IP addresses, emails held by the email
sender, and prompts sent to the Claude API.

Threats: another member reads someone's email or settings through an over-broad row rule or a
profile view; "delete my account" leaves data behind (auth record, logs, exports, backups, the
nightly ledger export); deletion breaks tournaments for everyone else; imported v1.3 history
contains something unexpected; the free-text note contains sensitive information; a public profile
exposes betting behaviour the user did not expect.

Mitigations
- Public profile = display name, preset avatar, lifetime record, trophies. Email and settings are
  readable by their owner only; expose profiles to other users through a view with exactly the
  public columns, not the base table. *(A2; phase 1.)*
- Deletion (A3) is one server function that: deletes the auth user, profile, settings, note,
  learned data, blocks, shares and practice bets; and **anonymises** rather than deletes tournament
  bets and ledger rows (user replaced by a "deleted player" placeholder) so other members' history
  and the leaderboard stay consistent. This choice must be stated in the terms. Reports about the
  user are kept for the admin for a stated period. *(A3; phase 1, extended in phase 2 when bets exist.)*
- Exports: the nightly ledger export (phase 2) uses internal user ids, never emails or display
  names, so a deleted user's rows in old exports are already pseudonymous; say how long exports are
  kept (suggest 90 days). If exports are committed to the repository they are permanent in git
  history — prefer workflow artifacts or private storage with expiry. *(Phase 2; Backend; see T16.)*
- Display names are user content: length limit, character filtering, uniqueness not required,
  report and block apply (A4). Advise users at sign-up not to use full real names if the app goes
  public.
- Minimise: no birth date (a yes/no 18+ confirmation only), no location, no contacts, no device
  identifiers, no analytics SDK. Server logs kept for the platform default period only.
- Privacy text at sign-up explains in plain words: what is stored; that settings and betting
  history are used to personalise (profiling, P2/P3); that some text is sent to Anthropic to
  generate explanations; how to reset (P5) and delete (A3). *(Compliance; phase 1 text, phase 4 update.)*
- Assistant prompts carry an internal id at most, never email or display name.
- Reset (P5) deletes derived data on the server, not just hides it.
- v1.3 import (phase 1): import the user's own bets and results only, mark them as imported and
  keep them out of tournament ledgers.
- Block (A4): a blocked user's feed posts and shares are hidden from the blocker; blocking does not
  hide tournament bets after kickoff or leaderboard rows, or it would become a way to tamper with
  what a member sees of the game. Product to confirm.
- Public: a proper privacy policy, a contact address, a data-processing check of Supabase region
  and Anthropic terms, and a lawful-basis review. Out of scope for friends; flagged so that nothing
  built now blocks it (for example, keep all personal columns in few tables).

### T16. The free tier has no backups (A6) — High

The most likely serious incident is not an attacker. It is a bad migration, a mistaken manual
query, a bug in settlement, or the project being paused, during a month-long tournament.

Assumptions **(all unverified, Backend to confirm in phase 0/1)**: the free tier has no automatic
backups or point-in-time recovery; a free project is paused after about a week without activity;
there are database size and egress limits.

Mitigations
- Nightly export (already in the phase 2 plan) of everything needed to rebuild the game: ledger,
  bets, bet legs, tournaments, memberships, corrections log, plus the fixtures, results and odds
  snapshots those bets refer to. Not only the ledger. Stored outside the backend, with a retention
  period, with personal data minimised (T15). *(Phase 2.)*
- A **restore drill** before the phase 4 friends tournament: load an export into an empty project
  and check that balances recomputed from the ledger match. An export nobody has restored from is
  not a backup. *(Phase 2 gate addition; test plan.)*
- Schema changes only through migration files in the repository, applied by the deploy workflow;
  no hand edits in the dashboard during a tournament. Destructive migrations (drop, truncate,
  rewrite) need QA review and an export taken immediately before. *(Phase 1 onward.)*
- Integrity checks run nightly and after every settlement: sum of the ledger per user equals the
  displayed balance; every settled bet has matching ledger rows; no ledger row without a cause;
  ledger row count never decreases. A hash chain over ledger rows (each row stores the hash of the
  previous) makes silent edits detectable and is cheap. *(T3; phase 2.)*
- Settlement is idempotent and replayable: re-running it for a fixture produces no new rows. Then a
  settlement bug is fixed by correcting rows forward, never by deleting. *(T5.)*
- Scheduled jobs keep the project active, which also avoids the inactivity pause; an alert fires if
  a scheduled fetch has not succeeded for 24 hours.
- The service-role key and dashboard access are limited to the owner; two-factor authentication on
  the Supabase and GitHub accounts. *(Owner.)*
- If the owner wants more certainty for the month-long tournament, the cheapest paid tier with
  daily backups is the alternative; that is a budget decision for the owner, not assumed here.

### T17. Remote team images, M6 (A3, A4-like: whoever controls an image URL or host) — Low to Medium

M6 (added 13 Nov) shows a club badge or flag wherever a team appears. The image URLs come from the
data provider, pass through the server, and the app loads them. v1.3 loads no remote images, so
this is a new kind of traffic: the app fetches a URL it was told about, from a host that is neither
the backend nor under the owner's control.

What the app reveals to the image host on every load: the phone's IP address (so rough location and
network), time of request, a user-agent string (app or HTTP library, Android version, possibly
device model), and — through *which* images are requested and when — which fixtures and teams this
user is looking at. No account id is sent unless the app adds one by mistake.

Threats
- Tracking: the image host, or anyone who can make the server hand out their URL, learns usage
  patterns per IP. With tens of friends this is the provider's CDN seeing ordinary traffic; it
  becomes a real privacy point at public release.
- URL substitution: if an image URL field can be influenced (a compromised or sloppy provider
  response, a future feature that lets users or creators supply an image, a row written through an
  over-broad rule), the app would request an arbitrary URL from every user's phone: a tracking
  pixel, an internal network address, or a huge file.
- Token leakage: an image loader that shares the HTTP client used for the backend could attach the
  session token or backend headers to third-party requests.
- Hostile image content: a malformed image aimed at a decoder bug; an oversized image exhausting
  memory or mobile data; an SVG with scripts or external references.
- Cleartext: an `http://` image URL would be refused by the platform default, and must stay so
  (no `usesCleartextTraffic`, no permissive network security config added "to make images work").
- Content: a wrong or offensive image served in place of a badge; and the rights question the PRD
  already flags (official badges) — legal, not security, but the fix for both is the same.
- Availability and quota: hot-linking the provider's image host may be rate limited or disallowed
  by the provider's terms **(unverified; Model and Data to check in the phase 0 data report)**.

Mitigations, in order of preference
1. **Serve images from the backend, not from the provider.** A scheduled server job downloads each
   badge or flag once, checks it (content type is PNG, JPEG or WebP; size under a limit such as
   200 KB; dimensions under a limit; re-encode if practical), stores it in backend storage, and the
   app only ever loads images from the backend's own host. Then the phones contact one host they
   already contact, nothing is revealed to a third party, URLs cannot be substituted per request,
   and the provider's host changing breaks nothing. Storage and egress must fit the free tier
   (a few hundred teams at a few KB each should; **unverified**, Backend to confirm). Flags can be
   bundled in the app instead, which avoids both the network and the rights question.
2. If images are loaded from the provider's host directly (simpler, and acceptable for friends):
   - The **server** validates each URL when it stores it: `https` only, host in a fixed allowlist
     (the provider's media host), no credentials, no unusual port, path matches the expected
     pattern. A URL that fails is stored as null and the app shows the placeholder. *(M6; phase 1.)*
   - The **app** enforces the same allowlist again before loading (defence in depth: a bad row
     cannot make phones call another host), shows the neutral placeholder on any failure, and never
     follows a redirect to a host outside the list. *(M6; phase 1; Mobile.)*
   - The image loader uses its **own HTTP client** with no auth interceptor, no backend headers and
     no cookies. *(Phase 1; Mobile.)*
   - No SVG. Raster formats only, decode with size limits (downsample to the display size), cap
     download size, and cache on disk so each image is fetched rarely (M6 already says cached).
   - Image URLs are never taken from user input, tournament settings, shared links or analyst
     output — only from the fixtures and teams tables written by the server job. Trophies (decision
     of 13 Nov) are a typed title with a built-in icon, not an uploaded or linked image; avatars
     stay preset (PRD). *(M6, A2.)*
   - Row rules: team and fixture tables are read-only to clients (T1 covers this).
3. Either way: the image library is one more dependency to keep current, and the privacy text says
   that team images are loaded from the data provider's servers if option 2 is chosen.

Gate checks are in the test plan (phase 1: hosts contacted by the app; allowlist enforced; no
token on image requests; placeholder on failure). Public: option 1, plus the badge-rights check
already in the PRD.

### T18. Practice bets and trophies as abuse surfaces (A1) — Low

Decisions of 13 Nov: bets outside tournaments are practice bets with no balance, settled
automatically, private unless shared, excluded from the lifetime record; prizes are trophy titles
with no balance value.

- No balance means no ledger rows for practice bets. Keep it that way in the schema (a practice bet
  has no stake against a balance and its settlement writes no ledger row), so no code path can turn
  a practice result into tournament balance. A practice bet can never be attached to a tournament
  after placement. *(T3; phase 2/3.)*
- Practice bets are unlimited and free, so they are the natural tool for probing model-priced
  prices at no cost (T9) and for generating load. Mitigation: the same validation, pricing function
  and rate limits as tournament bets, and a daily cap on practice bets per user. Because they are
  excluded from the lifetime record they cannot be used to farm a flattering profile. *(B1–B6.)*
- Shared practice bets are visible at once (S2) and are copyable; copying loads legs at current
  odds into the copier's own builder (S3), which for a tournament then passes through normal
  placement checks. Nothing to gain beyond information the sharer chose to give.
- Kickoff lock still applies to practice bets (otherwise shared "winning" practice bets placed
  after the fact would mislead copiers), and settlement uses the same code.
- Trophies: awarded once by the close-tournament function from final ranks, idempotently; the title
  text was fixed at creation (T8); no ledger effect. Ties need a stated rule (open question). A
  deleted account's trophy disappears with the profile.
- Leaderboards and lifetime records read tournament data only.

## 5. The five that matter most

1. **T1 + T5: access rules.** With a public key in every APK, row rules and server functions are
   the entire defence for balances and for bet secrecy. Default deny, no client writes to game
   tables, and a hostile-client test suite that runs on every change.
2. **T2–T4: server time and server price at placement**, in one transaction, re-checked at
   settlement.
3. **T10 + T11: keys.** Only in Actions secrets and backend secrets; workflows with secrets never
   run branch or pull-request code; APK and repository scanned on every build.
4. **T12: the analyst is untrusted.** No path from web-derived output to a shown probability or
   price; schema-validated, plain-text output.
5. **T16: no backups.** Nightly export of everything needed to rebuild, a restore drill, and
   integrity checks on the append-only ledger.

T9 (model-priced builder legs) is the most likely way the *game* gets beaten without breaking any
rule; it needs product limits more than security controls.

## 6. Matters only at public release

- Open sign-up abuse, captcha, email quota exhaustion (T6).
- Fork pull requests against workflows (T11).
- Privacy policy, lawful basis, processor terms, contact address (T15).
- Source allowlist and pre-publication check for the analysis (T12).
- Self-hosting team images and the badge-rights check (T17).
- Target SDK level and store policy for simulated-gambling apps (not security; noted in the audit).
- Moderation workload for reports (A4): among friends the admin is the owner.

## 7. Open questions for the project manager

1. For a multi-match tournament bet, when do others see it: at the first leg's kickoff (recommended,
   matches "locks at kickoff") or leg by leg? (T5)
2. What does the leaderboard show before kickoff about open stakes? (T5)
3. May a user cancel a bet before kickoff? (T2) Is there a lock margin before kickoff? (T2)
4. May a creator void their own bet without a second person? Time window for voids? (T8)
5. Exposure limits for model-priced bets: maximum stake share and maximum win. (T9)
6. Does the personal assistant call Claude per user, or is it code plus templates? (T13, T14)
7. Team images: served from the backend or hot-linked from the provider? (T17)
8. Where do nightly exports live and for how long? (T15, T16)
9. Tie-break rule for final ranks and trophies. (T18)
10. Does blocking a user hide their tournament bets and leaderboard row? Recommended: no. (T15)
11. Owner to confirm two-factor authentication on GitHub, Google and Supabase accounts.
