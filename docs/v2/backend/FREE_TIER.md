# Supabase free tier — what it allows and where it bites (phase 0)

Pages were read between 13 and 15 Nov 2026, through a fetch tool that returns the page's text;
I did not open a Supabase account or project. Each fact names the Supabase page it came from.
"Unverified" means I could not confirm it from a Supabase page. Size and volume estimates are my
own arithmetic, not measurements, and are labelled as estimates.

**Changed on 16 Nov:** sign-in by email link is no longer a requirement (owner decision of
15 Nov: Google sign-in only). The summary row and point 1 under "What this means for the plan"
were rewritten to say so. No Supabase fact was re-read or changed.

## Summary

| Question | Answer |
| --- | --- |
| Can the backend cost nothing at friends scale? | Yes for database, functions and sign-in volume, with the conditions below. |
| Is any requirement not met by the free tier as it stands? | **No, since 15 Nov.** The first PRD asked for sign-in by email link, which the free tier cannot serve: Supabase's built-in email sender delivers only to the project's own team members and is limited to 2 emails an hour. The owner decided on 15 Nov that sign-in is Google only (A1), so nothing in the app sends email. |
| Biggest operational risks | No automatic backups; the project is paused after a week of low activity; logs kept for one day. |

## Facts from Supabase's pages

| Topic | What the page says | Source |
| --- | --- | --- |
| Database size | Free plan: 500 MB database size per project | https://supabase.com/pricing |
| Going over the size | The organisation can be put under a fair-use restriction in which requests return HTTP 402. It is judged on the average daily size over the billing period, so shrinking the database does not lift it at once. The page says the 500 MB quota does not by itself trigger read-only mode (that is tied to disk usage). | https://supabase.com/docs/guides/platform/database-size |
| Number of projects | Limit of 2 active free projects | https://supabase.com/pricing |
| Compute | Shared CPU, 500 MB RAM | https://supabase.com/pricing |
| Pausing | "Free projects are paused after 1 week of inactivity." The pausing page describes it as low activity over a 7-day period, says a few user requests to the database each day is typically enough, and that the owner gets a warning email first. Paid projects are not paused. | https://supabase.com/pricing , https://supabase.com/docs/guides/platform/free-project-pausing |
| Restoring a paused project | The pausing page's text says a paused project can be restored for up to 1 year; a Supabase changelog entry is titled "Paused Free Plan projects are restorable for 90 days". The two disagree. **Unverified which is current.** | https://supabase.com/docs/guides/platform/free-project-pausing , https://supabase.com/changelog/27497-paused-free-plan-projects-are-restorable-for-90-days |
| Backups | Automatic backups are not included in the free plan. Daily backups start on Pro (7 days kept). Supabase advises free projects to export their data regularly with the CLI `db dump` command and keep the copies elsewhere. | https://supabase.com/pricing , https://supabase.com/docs/guides/platform/backups |
| Sign-in volume | 50,000 monthly active users | https://supabase.com/pricing |
| Built-in email | 2 emails per hour for the whole project; delivered only to addresses in the project's team; described as not meant for production use. The limit becomes configurable with custom SMTP. | https://supabase.com/docs/guides/auth/rate-limits , https://supabase.com/docs/guides/auth/auth-smtp |
| Edge function calls | 500,000 invocations a month included. What happens above that on the free plan is not stated on the page. **Unverified.** | https://supabase.com/pricing , https://supabase.com/docs/guides/functions/pricing |
| Edge function limits | 256 MB memory; 150 seconds wall-clock on the free plan (400 on paid); 2 seconds of CPU time per request (waiting on network calls not counted); 150-second idle timeout; 100 functions per project on free; 20 MB bundle; 100 secrets per project | https://supabase.com/docs/guides/functions/limits |
| Scheduled jobs | Supabase Cron is built on the `pg_cron` extension; a job can run SQL or a database function, or make an HTTP request such as calling an edge function (that needs the `pg_net` extension); schedules from every second to yearly; guidance of at most 8 jobs running at once and 10 minutes per job. | https://supabase.com/docs/guides/cron , https://supabase.com/docs/guides/cron/quickstart |
| Scheduled jobs on the free plan | Neither Cron page mentions any plan restriction. I found no Supabase page that says in so many words "Cron is available on the Free plan". **Treated as available; unverified until tried on a real free project.** | same pages |
| Data transfer | 5 GB egress a month | https://supabase.com/pricing |
| Logs | 1 day of API and database log retention | https://supabase.com/pricing |
| File storage | 1 GB (not needed: avatars are presets and team images are URLs from the feed) | https://supabase.com/pricing |

## What this means for the plan

**1. Sign-in (A1) — Google only, decided 15 Nov.** Email-link sign-in was dropped because of the
built-in email limit above. Google sign-in does not send email through Supabase, so it is not
affected (setting it up needs a Google Cloud project; whether that has any cost is unverified).

**2. Backups — the nightly export is not optional.** With no automatic backups, the "nightly
ledger export" in the plan is the only backup. Proposal: a scheduled GitHub Actions workflow in
this repository runs a full `db dump` each night with the database password held as a repository
secret, and stores the file as a workflow artifact or in a private location the owner chooses.
GitHub's artifact retention and private-repository minutes are **unverified** here (not a
Supabase fact; I did not check GitHub's pages).

**3. Pausing — low risk in season, real risk off season.** With friends using the app daily the
project stays active. In a quiet week it may be paused and then every request fails until the
owner presses "Resume" in the dashboard. Whether the backend's own scheduled jobs count as
activity is **unverified** (the page speaks of user requests to the database). Mitigation: the
nightly export workflow also makes one ordinary API request, which the page lists as activity.

**4. Database size — fits, if odds history is kept small.** Estimates, not measurements:
user data for tens of users (bets, legs, ledger) is a few MB a year. The bulk is football data.
Assuming about 300 fixtures a week across 22 competitions and one stored odds row of roughly 1 KB
per fixture per price change, 20 changes per fixture come to about 6 MB a week, around 300 MB a
year, which would not last two seasons. Hence two rules in the design: store a snapshot only when
prices change, and prune intermediate snapshots of finished fixtures, keeping the first, the
closing one and any that a bet leg points at. Forecasts are the larger risk: a scoreline table is
about 2–3 KB, and a daily run for three kinds over the week before kickoff would be around
20 rows per fixture, some 15–20 MB a week, which would fill the database within a season. So
superseded forecast runs must be pruned too, keeping per fixture and kind the last one before
kickoff and any that a bet leg points at (the schema's "immutable" rule forbids edits, not
deletion by the server); that brings forecasts to roughly 100 MB a year. These numbers should be replaced by measurements after the first month.

**5. Edge function limits — fine for user calls, need care in fetch jobs.** A month of every
scheduled job in `API_CONTRACT.md` is about 15,000 invocations (estimate), far under 500,000.
Pricing a 20-leg builder from stored tables is small arithmetic; that it stays under 2 seconds
of CPU is expected but **unverified** until measured. Fetch jobs spend their time waiting on the
provider, which does not count as CPU, but must finish inside 150 seconds, so they work through
competitions in batches and resume on the next run.

**6. Scheduling — two workable options.** Preferred: Supabase Cron (`pg_cron`) calling the job
functions through `pg_net`, with the job secret stored in the database's vault (the vault detail
is from my prior knowledge, **unverified** in this check). Fallback if Cron turns out not to be
usable on a free project: scheduled GitHub Actions workflows calling the same functions; those
are less punctual, which matters for the "settled within 3 hours" measure but not for
correctness. Model jobs already run from GitHub Actions per the PRD.

**7. One-day logs.** A settlement problem noticed two days later has no platform logs left. The
`job_runs` table and the append-only `settlements`, `corrections` and `ledger_entries` tables are
the lasting record.

**8. Two free projects.** One production project and at most one test project. Automated tests
of the access rules should run against a local Postgres or the Supabase CLI's local stack rather
than a third hosted project.

**9. Going over a limit is not billed, it is blocked.** On the free plan the consequences I
could confirm are HTTP 402 responses (database size) and pausing. If the service ever goes
public, the Pro plan price must be added to the budget; I did not record the Pro price because
it is outside the 26 euro budget and not needed for this phase.

## Not checked

- Realtime limits (not used by the design).
- API-Football and Claude API limits and prices (Model and Data agent's check).
- Supabase's terms of use on a virtual-money betting simulation.
- Regions and data residency for personal data.
