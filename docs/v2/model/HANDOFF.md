# Model and Data: QA round 3 fixes

17 Nov 2026 · branch `v2/p1-model-qa3` (from main e7f6624) · H-2, M-3, L-5, L-6 of `docs/v2/qa/REVIEW_P1_R3.md`; details in `SERVER_JOB_DESIGN.md` last section.
Ran offline: `test_server.py`, `test_identity.py`, `test_grid_markets.py` (0 failed), workflow YAML parse. Ran against GitHub: `gh run list` for durations, `gh api` for repository visibility (public). Only read: the real settle_bets/close_due_tournaments behaviour (stand-in store returns fixed values; the end-to-end "finished fixture with a bet ends settled" is a database test, not covered here), crest hosts football-data.org really returns (Wikimedia host is unverified), the app side of M-3 (not mine).

---

# Model and Data: phase 1, Lille fix

17 Nov 2026 · branch `v2/p1-model-lillefix` (from main 6fcef2e). After the live repair, fixture 224 (Eliteserien, Sarpsborg v Lille OSC, no football-data id) still pointed at Lille because the Odds API name that identified the real team had been cleared. New repair rule E: an odds-created fixture in a domestic league whose team has football-data fixtures only in other leagues is re-pointed to the team named by the stored Odds API event id (the free /events list, fetched by repair); if the event is not in the list the plan prints UNRESOLVED with the exact manual action and changes nothing. Repair deletes all forecasts before any snapshots (the database guard refuses the reverse; the in-memory store now refuses it too). Audit: ORPHAN_TEAM finding (team with no fixture); POSSIBLE_DUPLICATE only when both clubs share a domestic league, otherwise a note.
Ran offline: `test_identity.py` with a copy of the live state (fixture 224 on Lille, no odds name): plan is exactly re-point 224 to the existing Lillestrom row plus delete its derived rows, no new team, audit afterwards has 0 findings, second plan empty; `test_server.py`, `test_grid_markets.py`. Only read: live data and the live guard behaviour (taken from Backend's note). Limit: the event list holds upcoming matches only, so a finished or past fixture cannot be resolved this way.

---

# Model and Data: phase 1, audit fix

17 Nov 2026 · branch `v2/p1-model-auditfix` (from main 699d40f) · see `TEAM_IDENTITY.md` section "Audit fix".
Done: competitions get a kind from the seed (`league`, `club_cup`, `national`; `seed.comp_kind`), because the database flag `is_international` is true for Champions, Europa and Conference League and caused the 130 false KIND_MISMATCH findings. Audit and repair use the kind. Audit prints every finding with competition, fixture and both teams with ids, adds MULTI_LEAGUE, and gives each mismatch a verdict: WRONG_FLAG (team plays only in one kind of competition, so `is_national` is wrong) or WRONG_POINTER (team plays in both kinds, so the fixture points at the wrong team). Repair is now plan then apply: it prints `PLAN n ...` lines for every row it would change and a summary; `--plan-only` (workflow input `plan_only`) writes nothing, not even a `job_runs` row.
Expectation: the 5 national-in-club-league cases are most likely clubs flagged national when an Odds API event of a UEFA club cup created them; the plan sets `is_national` false for them. Likely more than 5 flag fixes in the live data (any club created that way), check the plan.
Ran offline: `test_identity.py` (copy of the live facts: AS Roma/Romania, Lille/Lillestrom, 5 odd fixtures; plan equals exactly 2 names cleared, 2 fixtures re-pointed, 5 flags, derived rows of 2 fixtures; apply changes only those; second plan empty), `test_server.py`, `test_grid_markets.py`. Only read: live data, DELETE permission, the real Odds API event names.

---

# Model and Data: phase 1, team identity fix

17 Nov 2026 · branch `v2/p1-model-teamfix` · see `TEAM_IDENTITY.md`. Root cause: name fuzzy match across kinds (`token_similarity('romania','roma') = 1.0`) stamped `odds_api_name 'Romania'` on the club AS Roma. Fixed (football_data_id first, same kind only, no prefix similarity, no re-pointing), `audit` (read-only) and `repair` (explicit, main only) added.
Ran offline: `test_identity.py` (30 checks), `test_server.py` (88 checks), CLI dry runs of audit and repair, workflow YAML parse. Only read: backend DELETE permissions, the live data.

---

# Model and Data: phase 1, round 4 (backfill)

17 Nov 2026 · branch `v2/p1-model-backfill` (from main) · agent: Model and Data. Details: `BACKFILL_AND_RATINGS.md`, `CHANGE_REQUESTS_R2.md` section 4.

Done: `backfill` mode (`run.py backfill --from= --to=`, workflow mode `backfill`, main only), hourly `results` mode (workflow cron minute 40), closing odds attached to finished fixtures that have a market row (window widened from 6 h to 3 days; whole range in backfill), unclassifiable scores never written (extra time or penalties without `regularTime`, awarded matches, missing duration), a tail-mass cap with `max_tail` read from `model_params`, ratings coverage table.
Ran offline: `python3 -B -I model/server/test_server.py` (88 checks, 0 failed), `python3 -B -I model/server/run.py {all,backfill,results} --dry-run` (sample data, in-memory store), workflow YAML parsed (no secret in the dry-run job, no Odds API key in the backfill job). Only read: football-data.org behaviour for date ranges (unverified: the job falls back to 10-day windows on HTTP 400), the real trigger.
Not done: backfill for the Odds-API-only competitions (no free source); a `ratings_status` column (R2-8); the owner runs the live backfill.

---

# Model and Data: phase 1, round 3 (server job)

17 Nov 2026 · branch `v2/p1-model-job` (from main after Backend r3) · agent: Model and Data. Earlier handoffs follow below.

## What was done

| Item | Where |
| --- | --- |
| How the "market" is stored: payout odds in the derived `odds_snapshots` row, de-vigged probabilities in the `kind = 'market'` forecast row; no schema change needed; 6 small change requests | `docs/v2/model/CHANGE_REQUESTS_R2.md` |
| The Python job: football-data.org and Odds API clients, credit governor, market series, grid fitting, REST writer, seed of 22 competitions and `model_params` v1, ingest and forecast jobs, CLI | `model/server/` |
| Workflow: schedule 8 runs a day, main only for live, manual dry-run that references no secret | `.github/workflows/model-job.yml` |

Secret names the job reads: `SUPABASE_URL`, `SUPABASE_SERVICE_ROLE_KEY` (both already set), `ODDS_API_KEY`, `FOOTBALL_DATA_KEY` (not yet added: a missing provider key skips that provider; the job still seeds the database, writes a `job_runs` row and so keeps the project awake). Note: SERVER_JOB_DESIGN had proposed `SUPABASE_SERVICE_KEY`; the owner's name is used now.

## Ran vs only read

Ran (all offline): `python3 -B -I model/server/test_server.py` (70 checks, 0 failed), `python3 -B model/test_grid_markets.py` (0 failed), `python3 -B model/check_reference.py` (OK), `python3 -B -I model/server/run.py all --dry-run` (exit 0, in-process sample data, in-memory store), workflow YAML parsed with PyYAML (secrets appear only in the live job).
What the tests cover: provider parsing; market series (Pinnacle and median); every stored forecast row against a Python re-implementation of the backend trigger (`private.grid_valid`, `private.grid_markets`, kickoff check, uniqueness key); blend equals its targets to 1e-8; market-only grid for the Championship; fixture attach and create rules without duplicates; settlement call; closing odds; idempotent reruns; football-data down; credits exhausted; provider out-of-credits; database unreachable; REST request shapes; key redaction; planner over a simulated month (440 credits).
Only read: `0001_init.sql` (never run by me; the emulation is my own reading of lines 225-280 and 1060-1110), `place_bet` pricing path, the live PostgREST behaviour.

## Not verified

No live call of any kind. Provider JSON in `offline.py` is hand-written from the documented shapes, not recorded. Never run against the real Supabase project: PostgREST `on_conflict` with the nulls-not-distinct index (R2-6), RPC grants, the real trigger. Odds API `eu` cost per call, Pinnacle presence, football-data code `ELC`, score delay, extra time: still the probe list in PILOT_DATA_PLAN section 4. Actions minutes (about 8 runs a day, 1 to 2 minutes each).

## Open

First live run should be a manual `live` run of `ingest` with only the Supabase secrets (seeds and checks the writer), then add the two provider keys. Not built: weekly scoring report, retrain, the probe workflow, the on-device model feed (option A), writing per-bookmaker rows, `has_count_stats`. The job does not write `on_device` or `shadow` forecasts.

---

# Model and Data: phase 1, round 2 (pilot plan)

16 Nov 2026 · branch `v2/p1-model-pilot-plan` · agent: Model and Data. The phase 0 handoff follows below, unchanged.

## What was done

| Deliverable | File |
| --- | --- |
| Data plan for the pilot: 22 competitions, credit budget, markets, live-call list | `docs/v2/model/PILOT_DATA_PLAN.md` |
| Server job design: jobs, grid and forecast shape, blend, scoring, tasks, change requests for Backend | `docs/v2/model/SERVER_JOB_DESIGN.md` |
| Prototype: four markets and combinations from one grid, consistency check, margin fitting | `model/grid_markets.py`, `model/test_grid_markets.py` |

Result: 8 competitions IN, 11 IN with limits, 3 OUT (Romania, Africa Cup finals, Africa Cup qualifiers). About 421 of 500 Odds API credits
a month planned (3 odds calls per sport per match week, scores calls for sports football-data.org lacks), 79 spare.

## Verified, and how

| Check | How |
| --- | --- |
| Prototype grid agrees with `engine.py score_probs` to 1e-8 on 6 expected-goals pairs; cells sum to exactly 1e9; 1X2, double chance, totals and BTTS are mutually consistent; an impossible combination prices exactly 0; margin fitting hits 1X2 and over 2.5 targets to 1e-8 | `python3 -B model/test_grid_markets.py`: "TESTS: 0 failed" (36 checks) |
| Provider facts of 16 Nov (Odds API credit rules, free endpoints, the 68 soccer keys incl. Championship, Denmark, Sweden, Norway, Africa Cup, World Cup qualifiers Europe, no Romania; football-data.org 10 calls a minute, 12 free competitions incl. Championship, no odds) | WebFetch of the providers' pages, URLs in PILOT_DATA_PLAN section 0 |
| v1.3 call costs and routing | Read in `Competitions.kt`, `OddsApiClient.kt`, `FootballDataOrgClient.kt`, `NOTES_DATA.md` |
| Seed competition codes | Listed from `model_weights.json` |

Not run: `check_reference.py` and the tools/ml scripts (unchanged). No provider was called. No backend file was edited.

## Unverified

Free Odds API monthly credits (500 is v1.3's constant; the pages do not state it); whether `eu` costs 1 or more regions; Pinnacle in `eu`; totals lines other than 2.5; `btts` and `double_chance` in the bulk call;
extra time in Odds API scores; football-data.org code `ELC`, its score delay, crest URLs and any daily cap; which sports are in season now; whether the repository is private and the free Actions minutes; API-Football 2022-24 history;
whether the training dataset has English Championship matches. The probe workflow in PILOT_DATA_PLAN section 4 resolves most of these.

## Open questions

1. Owner decisions D1 to D9 in SERVER_JOB_DESIGN 4.4 (retire old engine, which bookmaker, weight 0.70, 36 h freshness, no-odds fixtures closed, DC/BTTS at model price, discard learning data, knockout extra time, spend reserve).
2. Backend: change requests CR-1 to CR-9 (SERVER_JOB_DESIGN 3.3). The largest: the grid shape (no overflow cell, integers summing to 1e9) and the odds and results job cadence in API_CONTRACT, which would need about 20 times the free credits.
3. Championship has no ratings; market-only fit proposed, not built.
4. Old open questions 5 to 8 of the phase 0 list below still stand.

---

# Model and Data — phase 0 handoff

13 Nov 2026 · branch `v2/p0-model-review` · agent: Model and Data

## What was done

| Deliverable | File |
| --- | --- |
| Model review (questions a–e) | `docs/v2/model/MODEL_REVIEW.md` |
| Reference checks that run from the repository alone | `model/check_reference.py` |
| Data coverage check for the 22 competitions (API-Football v3) | `tools/datacheck/check_coverage.py` |
| Offline tests for it (hand-written sample responses) | `tools/datacheck/test_check_coverage.py` |
| Manual GitHub Actions workflow | `.github/workflows/data-check.yml` (the push of this workflow file was accepted) |
| Team images for PRD M6 (added by the owner 13 Nov) | column "Team images (M6)" in the report; `team_images()` and `parse_team_record()` in the script; test `test_team_images_m6` |

`origin/main` (PRD with M6) was merged into the branch (fast-forward) before the work was committed.
No existing engine, `tools/ml` or app file was changed.

## How the owner runs the data check

1. Subscribe to API-Football (Pro) and copy the key from the provider's dashboard.
2. On GitHub: repository → Settings → Secrets and variables → Actions → New repository secret,
   name `API_FOOTBALL_KEY`, value = the key. Do not paste the key anywhere else.
3. The workflow only appears under the Actions tab once `.github/workflows/data-check.yml` is on the default
   branch (`main`), so this branch must be merged first. **[GitHub behaviour as I know it; not tested here]**
4. Actions → "Data check (API-Football coverage)" → Run workflow. Leave the request limit at 600 for a Pro
   key; use 100 or less for a free key.
5. The report appears on the run's summary page; both files (`coverage_report.md`, `coverage_report.json`) are
   attached as the artifact `api-football-coverage-report`. Send the summary or the artifact to the project manager.

A full run sends about 250 requests when every league id resolves at the first attempt (2 + 22 × 11 + 4 = 248)
and at most 292 when every competition needs both fallbacks; the hard cap stops it at the limit in any case.

## What was verified, and how

| Check | Result | How |
| --- | --- | --- |
| Python reference engine against the 12 golden predictions and 8 golden updates | 12 of 12 and 8 of 8 match, largest difference 0; name normalisation 17 of 17; similarity 6 of 6 | `python3 -B model/check_reference.py` (reads `app/src/test/resources/GoldenVectors.json`) |
| Shipped seed loads in the Python engine and survives a save/load round trip | OK: version `bet-analyst-ml-1.0.0`, trained through 2026-10-06, 831 teams, 26 competition codes | same script |
| Exact same-match joint vs v1.3 approximation | table in MODEL_REVIEW section b; v1.3 formula differs by up to 0.09 and gives 0.08 to an impossible combination | same script |
| `tools/engine_reference.py` | runs to the end and prints its reference values (old-engine maths) | `python3 -I tools/engine_reference.py` |
| `tools/ml/src/selfcheck.py` as shipped | **Fails**: `FileNotFoundError` for `tools/ml/kotlin/GoldenVectors.json` (it expects the pipeline's own `kotlin/` and `export/` folders, which are not in the repository) | `python3 -I tools/ml/src/selfcheck.py` |
| `tools/ml/src/quicktest.py` as shipped | **Fails**: `FileNotFoundError` for `tools/ml/data/Matches.csv` (needs the downloaded datasets; it also writes to a hard-coded path outside the repository) | `python3 -I tools/ml/src/quicktest.py` |
| Offline tests of the coverage check | 20 tests, all pass | `python3 -B tools/datacheck/test_check_coverage.py` |
| Request cap | never exceeded for caps 1, 2, 3, 7, 45, 100, 600 against the fake API; with cap 100 all 22 competitions get id, season, fixtures and team images, and the deeper checks reach the first few | same tests |
| Key handling | sent only in the `x-apisports-key` header to `v3.football.api-sports.io`; absent from URLs, report and JSON; account name/email from `/status` are dropped | same tests |
| Workflow file | parses as YAML; push accepted by GitHub | `yaml.safe_load`; `git push` |

Not run, on purpose: `tools/jvm-check/run.sh` (QA owns it); `tune.py`, `backtest.py`, `export.py` (need downloads).
The Python runs left a `__pycache__` folder in `tools/ml/src` once; it was deleted and is not committed.

## What is unverified

Nothing has been run against the live API: there is no key. All test responses are hand-written samples.

Provider details and where each stands (the official reference page api-football.com/documentation-v3 could
not be fetched from the workspace: client error, same as recorded in NOTES_DATA):

| Detail | Status |
| --- | --- |
| Base URL, `x-apisports-key` header, `x-ratelimit-requests-remaining`, Free 100 / Pro 7,500 requests a day, `/leagues` filters (`id`, `search` min 3 chars, `current`, `season`, `country`, `type`), `seasons[].coverage` flags, `/fixtures` filters (`league`+`season`, `from`/`to`, `team`+`last`/`next`, `ids`), fixtures carrying team logos, pre-match odds refreshed every 3 h and kept 7 days, injuries filters | Confirmed on the provider's official beginner's guide (api-football.com/news/post/how-to-get-started-with-api-football-the-complete-beginners-guide), fetched 13 Nov 2026 |
| `odds?fixture=`, `fixtures/statistics?fixture=`, `injuries?fixture=`, `fixtures/lineups?fixture=`; bet names "Match Winner", "Double Chance", "Goals Over/Under", "Both Teams Score"; statistic types "Corner Kicks", "Yellow Cards", "Red Cards", "Fouls", "Goalkeeper Saves" | From the v1.3 client only (`ApiFootballClient.kt`, `Dtos.kt`); not confirmed on an official page. The guide writes the bet as "Both Teams to Score"; the script accepts both spellings |
| Exact field names `teams.home.logo`, `teams.away.logo`, `league.flag`, `team.national`, `seasons[].coverage.fixtures.statistics_fixtures`, `/teams?id=` | **Unverified** officially; seen only in third-party client code (pkg.go.dev/github.com/badkaktus/go-api-football) |
| Statistic type name "Offsides" | **Unverified** for v3; listed (with "Free Kicks" and "Throwins") in an older provider news post (api-football.com/news/53/match-facts) |
| `/status` response shape; `/odds/bets` response shape; `fixtures?league=&season=&last=3` (the `last` filter with a league instead of a team) | **Unverified** (memory). Failures are reported in the run, not fatal |
| League ids 39, 61, 78, 135, 140, 94, 144, 88, 283, 203, 197, 2, 3, 848, 5 | From the v1.3 app (`Competitions.kt`); NOTES_DATA says they were not re-checked online |
| League ids 119 (Denmark), 113 (Sweden), 103 (Norway), 40 (Championship), 32 (World Cup qualifiers, Europe), 6 (Africa Cup of Nations), 36 (its qualifiers) | **Unverified**, from memory. The script confirms each id against the returned name and country and searches by name when they do not match; the report says which happened |
| Team image for international competitions: flag or badge | **Unverified.** The script reports the URL field used (`fixtures: teams.home.logo / teams.away.logo`), whether both teams have one, the URL path class, and for internationals `team.national` from one `/teams?id=` call. It cannot look at the picture: someone must open one sample URL from the JSON file. That API-Football puts team images under `/football/teams/` and flags under `/flags/` is from memory |
| Whether image requests count against the quota, and the rights to show official badges | Not checked (the PRD already flags the rights question) |
| The v1.3 notes "free plan refuses the current season" and "no free odds source for Romania" | Treated as leads. A plan refusal shows in the report as `ERROR fixtures: plan (...)`; the Romania row shows what the paid feed returns |
| That the backend's server functions run TypeScript (basis of the recommendation in MODEL_REVIEW section c) | **Unverified**; backend agent to confirm |
| Request estimate for a season of statistics (about 6,000) | Arithmetic only |

Limits of the check itself:

- It samples: 2 upcoming fixtures for odds, 3 finished for statistics, 2 for lineups, 1 + 1 for injuries per
  competition. "Found" in a sample is not "always present".
- Injuries for one fixture can be empty for a good reason. The coverage-flags column is the provider's own
  statement and should be read with it.
- Out-of-season competitions (Sweden and Norway in winter, qualifiers between cycles, the Africa Cup of
  Nations outside the tournament) will show 0 upcoming fixtures and therefore no odds result. That is not
  evidence that odds are missing in season.
- It does not measure the daily request cost of running the service. It prints the number of upcoming
  fixtures in 14 days, which is the main input for that estimate.

## Open questions

1. **Drop the old form engine from shown probabilities?** MODEL_REVIEW recommends one server model (ratings
   grid + fitted market blend) and no port of `GoalModel`/`MatchAnalyser`. This changes numbers relative to
   v1.3. Needs a decision before phase 1.
2. **"World Cup qualifiers": which confederations?** The check covers Europe only. In Nov 2026 there may be no
   active qualifying cycle; the report will show what the provider lists.
3. **Championship and Africa Cup of Nations have no ratings in the shipped seed.** Training history for them
   must come from somewhere (provider results, if the plan allows past seasons — not checked).
4. **Which bookmaker is "the market"** for the blend and for the log-loss target (one named bookmaker or an
   average)? The check reports how many bookmakers a fixture has, not which.
5. **Count legs with goal legs in the same match:** proposed to disallow until a joint model is validated.
   Needs UX and owner agreement.
6. **Grid consistency method** (iterative proportional fitting of the grid to the blended market
   probabilities) is proposed, not implemented or tested. It is the first model task of phase 3, or earlier if
   phase 1 should already show probabilities read from one grid.
7. `tools/ml/src/selfcheck.py` and `quicktest.py` cannot run from the repository as shipped (paths). I did not
   change them (outside this task's write area). `model/check_reference.py` covers the selfcheck's golden replay.
8. `BuilderOptimiser.contradicts()` misses "draw + both teams score: no + over 1.5" (impossible). Harmless once
   pricing sums grid cells; noted for QA.
