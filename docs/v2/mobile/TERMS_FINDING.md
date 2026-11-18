# Why the owner never saw the terms screen (finding of 18 Nov 2026)

Owner report: "I can't see the terms and conditions anywhere when logging into the app." The adults-only screen never appeared after
installing the build that has the terms gate, signed in with an account that already existed.

**Method.** Read `TermsGate` (`v2/TournamentFlow.kt`), `TermsLogic` (`v2/TournamentApi.kt`), `AppRoot.kt` (where the gate is drawn),
`WelcomeScreen`, `AccountScreen`, the git history of those files, and migrations 0001 and 0003 (grants, row-level security,
`accept_terms`, `terms_enforced`). **Not done:** the server was not queried (no credentials in the agent workspace), so the owner's
actual `profile_settings` row was not read. The conclusion is ranked by what the code proves, and the new on-screen line settles it.

## What the gate does (before this change)

1. `AppRoot` runs `TermsGate.refresh` once per app start. With no session it sets `Ok` and shows nothing.
2. With a session it reads `profile_settings` (own row) and `app_config.terms_version`. The screen is shown only when
   `age_confirmed_at` or `terms_accepted_at` is empty, or the accepted version differs from the server's.
3. **Everything else left the gate silent:** any thrown error (offline, HTTP 4xx or 5xx, a parse error) was swallowed by
   `catch (e: Exception) {}`, and a missing row made `parseNeeded` return null, which `refresh` turned into `return`
   (state stays `Unknown`, nothing is shown). Nothing on screen or in a log said that a check had been skipped.
4. The terms text was reachable only inside that screen. There was no menu entry, no link on the sign-in screens, and the
   Welcome and Account sign-in screens carry only the sentence "You confirm your age and accept the terms on the next screen."

## Findings

| # | Cause | Evidence | Verdict |
| --- | --- | --- | --- |
| 1 | **The account had already accepted.** The first sign-in build (16 Nov, commit d8b7719) showed a checkbox "I am 18 or older and accept the terms" and, after Google sign-in, called `accept_terms` best effort. `accept_terms` is idempotent and writes `age_confirmed_at`, `terms_accepted_at` and `terms_version = app_config.terms_version` ("1"). If that account's call succeeded, the row equals the server version and the gate is correctly quiet. The owner then never sees the screen again. | `git show d8b7719:.../AccountScreen.kt` lines 54 to 104; `0003` `accept_terms`; `TermsLogic.needed` | **Most likely, and by design.** Not a bug in the gate, but the terms were then reachable nowhere. |
| 2 | **A reachable server answered with an error and the gate swallowed it** (for example HTTP 401 after a failed token refresh, 403, 5xx, or a missing `profile_settings` row). Grants and policies in 0001 are correct for the happy path (`grant select on app_config, profile_settings to authenticated`, `profile_settings_read_own`, `app_config_read`), so this would be an environment problem, but the old code made it invisible. | `TermsGate.refresh` catch block; `parseNeeded` null path | **App-side bug, fixed.** Cannot be ruled in or out for the owner's account without the server. |
| 3 | The phone was offline or the request timed out at start-up. The gate stays quiet by design ("the server enforces it anyway"), and `terms_enforced` is false by default so nothing else prompts. | `TermsGate` doc comment; `0003` `app_config.terms_enforced default false` | Possible, harmless once the terms are always reachable. |
| 4 | The owner was signed out when the app started (the session store fails closed to memory only when the encrypted store cannot be opened, QA M-2), so the gate had no session; the Welcome screen then said the terms come "on the next screen", which after an accepted sign-in they do not. | `SessionStore` memory-only note; `WelcomeScreen` | Possible; the Welcome wording is now backed by a visible "Read the terms" link. |
| 5 | The gate is drawn at the end of `AppRoot`, over everything including the Welcome overlay, so it is not hidden by another screen. | `AppRoot.kt` end of the root composable | Ruled out. |
| 6 | Row-level security or a missing grant on `app_config` or `profile_settings`. | 0001 lines 1936 to 1954 and 1995 to 2030 | Ruled out in the repository: both tables are granted to `authenticated` with read policies. A deployed database that differs from the migrations is not ruled out. |

**Conclusion.** Most probably finding 1: the account had accepted through the earlier checkbox, so the gate had nothing to ask,
and the app offered no other place to read the terms. Finding 2 is a real defect (silent skip while the server is reachable) and
is fixed. The owner's own row decides between them, and the new line below shows it without anyone querying the database.

## Fix

- **Never silent on a reachable server.** `TermsGate.refresh` now separates the cases. Offline or timed out: quiet, as before, with a
  diagnostic line. HTTP 401 (expired session): quiet with a diagnostic line (the sign-in flow handles it). Any other HTTP error, a
  missing settings row, or an answer that cannot be read: **the terms screen is shown** with the sentence "We could not check whether
  you have accepted the terms. Read and accept below; this only records it again." Accepting calls `accept_terms`, which is
  idempotent and reports a real problem in plain words if there is one.
- **A visible diagnostic line** (small print, 12 sp) on the terms screens, for example
  `Terms check: accepted 17 Nov 2026, version 1, server version 1.` or
  `Terms check: not accepted (age not confirmed, terms not accepted, accepted version none, server version 1).` or
  `Terms check could not finish: the server answered 403.` No codes or JSON beyond that.
- **Always reachable.** Profile (tap the account circle) > "Terms and age confirmation" opens the same text read-only (C28 wording
  unchanged) with "Accepted on 17 Nov 2026" or "Not accepted yet"; when not accepted and signed in it shows the two boxes and an
  Accept button (`accept_terms`). Settings > About has the same link. The first-run screen and the Account sign-in screen carry a
  small "Read the terms" link that opens the text before signing in (signed out: the text, plus "Sign in to accept the terms.").
- Tests (`TermsGateTest`): details kept for the accepted-on line, date formatting, diagnostic wording for old version and for
  nothing accepted, every unreadable case returns null with a reason, accept answer timestamp.

## What the owner should do to settle it

Install the build, open Profile > "Terms and age confirmation". The status line and the small print state exactly what the server
holds for the account. "Accepted on 17 Nov 2026" confirms finding 1 (nothing was broken). "Not accepted yet" with a server error line
confirms finding 2, which this build now handles by showing the gate.
