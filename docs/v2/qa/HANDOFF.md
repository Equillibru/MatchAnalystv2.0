# QA and Security — phase 0 handoff

Branch `v2/p0-qa-security`. Written 13–15 Nov 2026. Work was interrupted twice by a usage limit and
resumed in the same workspace; `main` (PRD update `e8018fe`: M6, practice bets, trophy prizes,
sharing switch) was merged in before the threat model and test plan were written.

## What was done

| File | Content |
|---|---|
| `BASELINE_AUDIT.md` | Security review of v1.3 with file and line references; 12 findings (0 high, 2 medium, 10 low); secret scan method and result |
| `THREAT_MODEL.md` | Assets, actors, 5 design rules, 18 threats with mitigations mapped to requirement ids and phases, what matters only at public release, 11 open questions |
| `TEST_PLAN.md` | Checks, runner and evidence for each phase gate; the "no key in the built app" procedure; the 21-step three-account tournament script |
| `scan-apk.sh` | The APK key scan used by test 1-3 |

No app, build or tool code was changed.

## What was verified, and how

- **Baseline tests — observed.** At commit `38ffa50`, in `/home/claude/wt/qa`:
  `WORK=/tmp/qa-scratch/jvm-check bash tools/jvm-check/run.sh`
  The script downloaded `kotlin_jupyter_kernel-0.19.0.944` from PyPI (bundled Kotlin 2.3.10-RC
  jars) with `pip download`; no extra install was needed. Java was OpenJDK 21.0.12. Output: one
  compiler warning (`ApiFootballClient.kt:209`, redundant `else`) and the line
  **`TESTS: 96 passed, 0 failed`**. Took about 46 seconds. The source has 96 `@Test` annotations in
  13 test classes, so every test ran. Log: `/tmp/qa-scratch/run1.log` (not committed). The run was
  not repeated after merging `e8018fe`, which changed only `docs/v2/PRD.md`.
  What this covers: core, engine, engine/ml, data/remote, data mappers. It does not cover `ui/`,
  `work/`, `ai/`, the Room repositories or anything Android. The run uses stand-ins for JUnit, Room
  and OkHttp (`tools/jvm-check/stubs/`), so it is not the same as `gradlew test`.
- **Audit — by reading.** Every file and line cited in `BASELINE_AUDIT.md` was read in this
  workspace. Searches over `app/src` for logging calls, key use, TLS overrides and cleartext URLs
  were run with `grep` and their full output read.
- **Secret scan — by running.** Pattern scan over all tracked files and all blobs in history;
  0 key-format matches, 0 assignment matches, 18 hex-string matches all inspected and benign.
  Details in the audit, section 7. **No secret found.**
- **`scan-apk.sh` — by running, on synthetic archives only**: clean archive passes; planted 8-bit
  and 16-bit strings are found; an anon-role token passes; a service-role token fails.

## What is not verified

- Nothing was built or run on Android. No real APK was scanned.
- Runtime behaviour in the audit is inferred from source: whether an OkHttp exception message can
  contain the Odds API URL (F3); device-to-device transfer behaviour with `allowBackup=false`.
- Dependency versions (F11) were not checked against any release list or advisory source. The one
  web search made (EncryptedSharedPreferences deprecation) returned article titles only.
- Every statement in the threat model about Supabase and GitHub Actions behaviour is from general
  knowledge and marked "(unverified)": free-tier backups and pausing, email rate limits, realtime
  and row rules, anon key design, environment protection on a private free repository, log masking.
- The threat model reviews a design. No schema, access rule, server function or workflow existed
  to test. The test plan's Part B (16-bit exact-value check) is untested shell.
- Other agents' phase 0 output (schema draft, screen flows, workflows, data report) was not
  reviewed: it was out of bounds for this task. Test plan items 0-9 to 0-12 are that review.

## Things someone else needs to fix or decide

1. `tools/jvm-check/run.sh` exits 0 even when tests fail, because its last command is a pipeline
   ending in `grep`. Any workflow using it must check for the line `TESTS: N passed, 0 failed`, or
   the script should end with a test on that line. Not changed here (outside my write area).
2. Version catalog (`agp 9.1.1`, `kotlin 2.2.10`, Gradle 9.3.1) does not match `HANDOFF.md`
   ("AGP 8.13.2") or the jvm-check comment ("2.0.20"). The first automated build will show whether
   it resolves.
3. Audit F1: v1.3's research parser lets "missing players" and "coach change" from Claude's web
   research alter numbers without a source check or the ±0.05 cap. v2's analyst must not inherit it.
4. Audit F8: a stable signing key as a repository secret before any friend installs a build.
5. `.gitignore` should gain `.env*`, `*.jks`, `*.keystore` before phase 1.
6. The 11 open questions at the end of `THREAT_MODEL.md` (visibility time for multi-match bets,
   leaderboard before kickoff, creator voiding own bets, exposure limits on model-priced bets,
   image hosting, export storage, and others).
7. Owner: confirm two-factor authentication on GitHub, Google and the backend account.
