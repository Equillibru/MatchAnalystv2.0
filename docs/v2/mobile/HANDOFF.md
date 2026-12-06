# Mobile — phase 0 handoff

13 Nov 2026 · Mobile agent · branch `v2/p0-mobile-ci`

## What was done

1. `.github/workflows/android.yml`: on every push and pull request it checks out the code, installs JDK 21
   (JetBrains Runtime), the Android SDK packages for API 34, sets up Gradle with caching, runs
   `./gradlew assembleDebug testDebugUnitTest --continue --stacktrace`, and uploads the debug APK
   (`bet-analyst-debug-apk`) and the unit-test reports (`unit-test-reports`, uploaded even when tests fail).
   It also prints a warning, without failing, if the build changes the Room schema under `app/schemas`.
2. `docs/v2/mobile/MIGRATION_INVENTORY.md`: every package and file with its v2 destination, where keys live,
   every provider call, the seams, local storage, the M6 badge section, a phase 1 order and risks.
3. `gradlew` was already executable in git (mode 100755, LF line endings); nothing to change.
4. `origin/main` (PRD with M6) merged into the branch (fast-forward).

No app code, Gradle file, version or dependency was changed.

## The workflow has run

The push of the workflow file was accepted, and GitHub ran it on that push.

| Fact | Value | Source |
| --- | --- | --- |
| First run | 43515475239, commit `96579c5`, **success**, job time 4 min 4 s | `gh run view` |
| Gradle result | `BUILD SUCCESSFUL in 3m 31s`, 44 tasks executed | run log |
| Tasks seen | `kspDebugKotlin`, `compileDebugKotlin`, `checkDebugAarMetadata`, `packageDebug`, `assembleDebug`, `compileDebugUnitTestKotlin`, then the test task before the success line | run log |
| JDK used | `Launcher JVM: 21.0.11 (JetBrains s.r.o.)`; `Daemon JVM: Compatible with Java 21, JetBrains (from gradle/gradle-daemon-jvm.properties)` | `./gradlew --version` in the log |
| Gradle / Kotlin | Gradle 9.3.1; Gradle's embedded Kotlin 2.2.21 | same |
| Runner | `ubuntu-latest` = Ubuntu 26.04 image 20261101.186.1; SDK at `/usr/local/lib/android/sdk` | run log |
| Artifacts | APK artifact 19,851,028 bytes; test-report artifact 33,842 bytes, 32 files | GitHub API, upload log |
| Room schema | The drift step printed nothing: generated schema equals `app/schemas/…/1.json` | run log |

So v1.3 as committed compiles on a clean Linux runner, including the Compose UI, Room/KSP and WorkManager code
that the v1.3 handoff could only review by reading.

A second run, for the commit that adds this file and moves `actions/setup-java` from v4 to v5, is reported in
the final message to the project manager; check the Actions tab for its state.

## JDK and SDK choices

- **JDK 21, JetBrains Runtime** (`actions/setup-java`, `distribution: jetbrains`). Reason:
  `gradle/gradle-daemon-jvm.properties` sets `toolchainVersion=21` and `toolchainVendor=JETBRAINS`, and Gradle
  9.3.1 applies these criteria ahead of `JAVA_HOME`. AGP 9.1.1 needs JDK 17 or newer (Android release notes), so
  21 satisfies it. The build sets no separate compile toolchain; sources compile on this JDK to Java 17
  bytecode (`sourceCompatibility`/`jvmTarget` 17). Confirmed by the log lines above. Had the installed JDK not
  matched, Gradle would have downloaded one from the foojay URLs in that file (auto-download is not switched
  off, and the foojay resolver plugin is applied in `settings.gradle.kts`).
- **Android SDK**: `platforms;android-34` (compileSdk 34), `build-tools;36.0.0` (the default and minimum for
  AGP 9.1.x per its release notes; the build file sets no `buildToolsVersion`), `platform-tools`. Installed
  with `android-actions/setup-android@v3`, which also accepts the licences. No NDK or emulator is needed.

## Build risks looked for, and what the run showed

| Risk | Finding |
| --- | --- |
| `local.properties` not in git (no `sdk.dir`) | Not a problem: `ANDROID_HOME` is set on the runner |
| Daemon JVM criteria: JetBrains JDK 21 required | Met by the installed JBR 21 |
| Toolchain auto-download through foojay | Not needed in this run. Still a dependency if the JDK step ever changes |
| `kotlinOptions { jvmTarget }` in `app/build.gradle.kts`: the Kotlin 2.2 compatibility guide says this DSL becomes an error | **Only a warning here** ("deprecated, migrate to compilerOptions"). It will break on a later Kotlin/AGP upgrade |
| Room schema export to `$projectDir/schemas` with KSP | Works; no drift |
| KSP 2.3.2 with Kotlin plugin 2.2.10, Room 2.8.5, library `minCompileSdk` against compileSdk 34 | `kspDebugKotlin` and `checkDebugAarMetadata` passed |
| Windows-only paths, CRLF in `gradlew`, case-sensitive file names | None found: no absolute paths in build files; `gradlew` is LF; every Kotlin file's package matches its folder; asset names match their use |
| Unit tests touching Android classes without Robolectric (`ApiStore` calls `AppDatabase.peek()`) | Tests ran and the build succeeded |
| Wrapper jar validity | `setup-gradle` validates it; passed |
| `gradle-wrapper.properties` `networkTimeout=10000` | A slow download of the Gradle distribution could fail a run; not seen. Caching makes it rare |
| Seven `android.*` flags in `gradle.properties` are reported as deprecated by AGP 9.1.1 (`builtInKotlin=false`, `newDsl=false`, and five more) | Warnings only. They will need a migration before AGP 10 |
| Action versions | Run 1 warned that `setup-java@v4` is deprecated and that `checkout@v4`, `upload-artifact@v4`, `setup-android@v3`, `setup-gradle@v4` target Node 20 (forced onto Node 24, still working). `setup-java` moved to v5 in the second commit; the others are left because their newer major versions were not verified |
| **Debug signing key** | The runner creates a fresh debug keystore on every run. A CI-built APK has a different signature from the owner's Android Studio build **and from the previous CI build**. Android will refuse to install it over an existing install; uninstalling deletes the v1.3 tournaments and bets. Not a build failure, but it matters for the phase 0 gate ("installable v1.3") |

Suggested build-file changes (not made, outside this task):

1. Signing: add a `signingConfigs` entry in `app/build.gradle.kts` that reads a keystore from environment
   variables (owner adds the keystore as repository secrets) and falls back to the default debug key when they
   are absent. Simplest alternative: the owner exports the `debug.keystore` from the Windows PC
   (`%USERPROFILE%\.android\debug.keystore`) into a secret, so CI builds install over the current app.
2. Replace `kotlinOptions { jvmTarget = "17" }` with
   `kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }`.
   Unverified until a run with it is green.

## Verified, and how

- Workflow YAML parses (`python3` + PyYAML) and runs green on GitHub (above).
- Inventory facts come from reading and searching the source: key storage and readers (search for `keys()`,
  `saveKeys`, header and parameter names), provider base URLs, both `OkHttpClient` instances, all
  `SharedPreferences`/file/Room uses, container usage per file, concrete-class casts. A script confirmed that
  every one of the 84 files under `app/src/main/java` has a row.
- No image loading library in `gradle/libs.versions.toml` or `app/build.gradle.kts` (read both).
- AGP 9.1.1 requirements (Gradle 9.3.1, Build Tools 36.0.0, JDK 17, Kotlin plugin 2.2.10) from
  developer.android.com release notes.

## Not verified

- The APK was not installed on any device. The proxy in the agent workspace blocks artifact downloads, so
  neither the APK nor the test reports were opened; the number of tests run is not known from the log
  (v1.3 handoff says 96). The owner or QA should open `unit-test-reports` once.
- Whether the workflow runs for pull requests from forks, and how it behaves when two events fire for one
  commit (push and pull_request both run; this doubles minutes on PR branches).
- Runner minutes: if the repository is private, each run costs about 4–5 minutes of the free allowance.
- Everything in the inventory about v2 design (which files "stay") is a proposal, not a decision.
- Coil versions and compatibility, image formats in the feed, Glide's Compose artifact status.
- `tools/jvm-check/run.sh` is not part of this workflow (PLAN.md says it must keep passing). It needs a Kotlin
  compiler from PyPI; whether to add it to CI is for QA and the project manager.

## Open questions

1. Signing: will the owner provide a keystore as a secret, so CI builds can replace the installed app without
   losing data? This should be answered before the owner installs a CI build.
2. Should the workflow also run on a schedule or only on changes? Should PR and push runs be de-duplicated?
3. After the engine moves to the server, where do the engine and golden tests live, and which job runs them?
4. Contract items for Backend from the inventory: team and fixture ids in every leg; team image URLs (M6);
   an idempotency key for placing a bet from the slip; what the session storage is.
5. Is the v1.3 learning data (`settled_selections`, `ml_state.json`) part of the history import or discarded?
6. Which notifications, if any, remain in v2 given "no push" and "no notifications that urge betting"?

---

# Phase 1, task 1: Google sign-in and read-only Shared forecast

16 Nov 2026 · Mobile agent · branch `v2/p1-mobile-signin`

## What changed

- New package `app/src/main/java/com/rk/betanalyst/v2/`:
  `V2Config` (Supabase URL, publishable key, Google web client ID, all public; no secret), `GoogleSignIn`
  (Credential Manager, "Sign in with Google" option, hashed nonce), `SupabaseApi` (plain OkHttp: ID-token exchange at
  `/auth/v1/token?grant_type=id_token`, refresh on 401, profile read, fixtures and forecasts read under RLS),
  `SessionStore` (tokens in EncryptedSharedPreferences), `AccountScreen`.
- New "Account" screen, opened by a new person icon in the top bar (left of Settings). Signed out: a checkbox
  ("18 or older, accept terms; virtual money only") then "Sign in with Google". Signed in: email, the profile row
  (display name and avatar), Refresh, Sign out, and "Upcoming matches" with the **Shared forecast** label
  (pair 1 of `FORECAST_LABELS.md`) and its explainer, plus the line "Bets are priced from the shared forecast."
  Shows home/draw/away, over 2.5 and both teams to score from the `blend` row of `current_forecasts`.
- After sign-in the app calls `accept_terms` (best effort; if the function does not exist yet the screen says so).
  The profile row is created by the database trigger `on_auth_user_created`; the app only reads it (the app has no insert right).
- Dependencies added (3, all required for Credential Manager; nothing else):
  `androidx.credentials:credentials:1.2.2`, `androidx.credentials:credentials-play-services-auth:1.2.2`
  (the Google Play services provider that actually shows the account picker), and
  `com.google.android.libraries.identity.googleid:googleid:1.1.1` (the Google ID token type). No Supabase SDK,
  no Retrofit: the REST calls are about 60 lines of OkHttp, which is already in the app.
- 4 unit tests (`SupabaseParsersTest`): session, profile, fixture and forecast joining, nonce hash.
- Everything v1.3 is untouched: engine, on-device model, Room, scans, tracker, provider keys, notifications.

## Verified

- GitHub Actions "Android build", run 43973178763 on the first commit of this branch of this branch: **green** (assembleDebug and
  testDebugUnitTest, "BUILD SUCCESSFUL in 2m 51s", 44 tasks). Agents cannot open the APK or test reports, so the
  test count is read from the Gradle success line only, not from the report.
- The CI log prints the fixed debug key SHA1 `88:71:1D:CF:51:B2:60:1F:A0:94:D1:0D:66:0B:D6:6A:C1:53:E0:74`, which is
  exactly the SHA-1 the owner registered as the Google Android client. So the APK should be accepted by Google.

## Assumed (never run)

- That sign-in works end to end on the phone: Credential Manager dialog, Supabase accepting the token with the nonce
  (the raw nonce is sent to Supabase, the SHA-256 hex of it goes to Google, as Supabase documents for Android).
  If Supabase answers "nonce mismatch", the fallback is to turn on "Skip nonce checks" for Google in Supabase Auth
  settings or drop the nonce; tell me the on-screen message.
- That the Supabase Google provider has the Web client ID (and, if asked, the Android client ID) in its allowed list.
- That the `profiles` row exists after first sign-in (trigger written, deployed with the schema, never exercised).
- The publishable-key format (`sb_publishable_...`) is sent as `apikey` and the user's access token as Bearer.
- PostgREST embed `home:teams!home_team_id(name)` and the filter `fixture_id=in.(...)` against the real schema.
- The Shared forecast list will be empty ("No upcoming matches on the server yet") until the server jobs seed
  competitions and write fixtures and forecasts. That is expected, not a bug.
- Library versions compile (they did) but runtime behaviour on Android 16 / One UI 8 is untested.

## Not done

- ("My model" row: done in phase 1 task 2, below.)
- Terms text and a real terms version; the checkbox is a placeholder for the A1 screen. The age/terms record depends on
  an `accept_terms` function that is not deployed (it is a Supabase Edge Function in the contract).
- Account deletion, display-name/avatar editing, team badges (M6), cached offline copy of server data.
- Server forecasts are not used anywhere in the v1.3 screens; the Account screen is a separate read-only view.

## What still blocks removing provider keys (the key-removal gate)

Keys (`ApiKeys`: anthropic, footballData, apiFootball, oddsApi) are still typed in Settings, stored by
`EncryptedSettingsStore`, and read by: `ScanViewModel`, `SettingsViewModel`, `ScanDiagnostics`, `DefaultScanRunner`/
`ScanWorker`, `SettlementWorker`, `FootballDataOrgClient`, `ApiFootballClient`, `OddsApiClient`, `ClaudeAnalyst`, and the
onboarding step in `AppRoot` that checks whether a key is set. To remove them: (1) the server must serve fixtures, odds
and forecasts for the pilot competitions (jobs not built); (2) the Scan/Picks flow must read server fixtures instead of the
`CompositeFootballGateway`; (3) settlement moves server side (`SettlementWorker`); (4) `ClaudeAnalyst` and the news
adjuster are retired or moved server side; (5) delete the Settings key fields and the onboarding key step, then run
`qa/scan-apk.sh` on the APK. Until then v1.3 needs its keys.

## Owner: test sign-in on the Galaxy S22 Ultra

Before you start: your Gmail must be on the Google "test users" list (Google Cloud console, Google Auth platform,
Audience, Test users). Do not uninstall the app (that would delete your v1.3 tournament).

1. On the PC, open https://github.com/Equillibru/BetAnalyst/actions, click the newest "Android build" run for branch
   `v2/p1-mobile-signin` (green tick; run 43973178763 or later).
2. Scroll to "Artifacts" at the bottom, click `bet-analyst-debug-apk` to download a zip; unzip it to get
   `app-debug.apk`.
3. Move the file to the phone (USB cable, or send it to yourself by email or Drive) and tap it in "My Files".
4. If Android asks, allow installing from this source. Tap "Install" and "Update" (it installs over the existing app
   because the signing key is the same). Open Bet Analyst; your tournament should still be there.
5. Tap the person icon at the top right (next to the gear). The Account screen opens.
6. Tick the box about being 18 or older, then tap "Sign in with Google".
7. Choose your test-user Gmail in the Google dialog and confirm. (A "Google hasn't verified this app" screen is normal in
   Testing mode: tap Continue.)
8. Expected: the screen switches to "Account", shows "Signed in as <your email>" and "Profile: Player XXXXX
   (avatar 1)", then "Upcoming matches" with "No upcoming matches on the server yet" (the server has no fixtures yet).
9. Close the app fully and reopen it, tap the person icon: you should still be signed in. Tap "Sign out" to test that too.
10. Check v1.3 still works: Tournaments, Scan, Bets tabs open as before. Turn on airplane mode: they should still work.
11. If anything fails, take a screenshot of the red message on the Account screen and send it to the project manager.
    Useful ones: "Google sign-in failed: ..." (Google or SHA-1 setup), "Sign-in refused (400/422): ..." (Supabase
    provider or nonce setting), "Server said 401/403 ..." (database access), "Profile: loading or not found".


---

# Phase 1, task 2: "My model" (Option A of HYBRID_OPTIONS)

17 Nov 2026 · Mobile agent · branch `v2/p1-mobile-mymodel`

## What changed

- The v1.3 learning model (`engine/ml`, the two seed assets, `ml_state.json`) stays. `MIGRATION_INVENTORY.md` is updated:
  every "retired" or "Server" row for them now says Kept, with a reversal section at the end.
- Account screen, under each upcoming match that has a Shared forecast: a **My model** row with its explainer ("Learns on this
  phone from finished matches. Not used for prices."), the phone model's home/draw/away, over 2.5 and both-teams-to-score, a
  "Learned from {n} matches." line, the 5-point neutral sentence(s) and, under both rows, "Bets are priced from the shared
  forecast." Wording is COPY C27 verbatim. No Add button, no colour, no sorting; nothing in any builder (there is none in the
  app yet). No Add button exists on the Account screen at all.
- States: covered (percentages), limited (percentages plus "Limited data here. Treat as rough."), not covered ("My model does
  not cover this competition."), team not matched ("My model could not match one of these teams."), catching up ("My model
  is catching up on {n} finished matches.", percentages hidden), loading ("..." in the My model row only), error ("My model
  is not available right now."). One string is new and not in C27: "My model is not available for this match." (competition
  identifiers disagree, bad kickoff time, or the model threw): UX to confirm or replace.
- Mapping (new `v2/MyModel.kt`, class `MyModelMapper`): the server's football-data code, Odds API sport key and competition
  name are each looked up in the model's alias table; all that resolve must agree (disagree = unavailable, none = not covered).
  Server `pilot_status = out` and Romania are not covered; `limited` adds the tag. Teams use a new strict lookup
  `MlEngine.resolveTeamExact`: exact normalised name, or exactly one alias entry in that competition's pool, and the team must
  already be in the model. No fuzzy matching and no new cold-start teams, because a wrong guess would corrupt ratings or show a
  wrong number. The prediction is re-checked: if the model's own resolution picked different keys, the row says team not matched.
- Learning feed (new `v2/MyModelController.kt`): after the fixtures load, the phone reads finished fixtures with scores from the
  server (read only, `status = finished`, kickoff after the last position; first run starts at the seed's date 2026-10-06),
  looks up each one's pre-match server `market` odds row (bookmaker = market, newest row fetched at or before kickoff) and feeds
  `MlEngine.updateAll` with match id `sv:<fixture id>` so a result is never counted twice. A week of overlap is re-read each
  time to catch late results. Results with `score_basis = unverified`, unmapped competitions or unmatched teams are skipped.
  A fixture's upcoming forecast uses the `market` row only if it was seen in the last 48 hours; otherwise the model-only set is
  shown (same rule as v1.3: market-blended set when 1X2 prices exist).
- Never sent to the server: `SupabaseApi` has only reads for this feature (fixtures, odds_snapshots) and no method takes a model
  probability; My model numbers exist only in memory and in `ml_state.json`. Search `MlProbs` in `v2/SupabaseApi.kt`: no hits.
- Tests: `MyModelTest` (19 cases): competition mapping (known, limited, out, Championship, Africa Cup, Romania, conflicting ids,
  missing), team mapping (provider spellings, fuzzy and unknown rejected), forecast states, odds freshness, settled mapping,
  learning once-only and effect, server parsers, the disagreement sentence (below 5, at 5, higher/lower, rounding on shown
  percentages, fixed order) and a banned-words check. v1.3 tests and the 12 golden tests are untouched; `MlEngine` only gained
  three additive methods.

## Verified

GitHub Actions "Android build" run 43978255943 (commit after the copy-test fix): green, `BUILD SUCCESSFUL in 1m 23s`, assembleDebug and testDebugUnitTest. The first run (43977580959) compiled the app but failed one of my own tests (banned-word check wrongly flagged the approved wording "available right now"); fixed in the test. Agents cannot open the APK or test reports, so the test count is not read.

## Assumed (never run on a device or against the real server)

- The server's `fixtures.status` value for a finished match is `finished`, `finished_at`/`score_basis` are filled by the result
  job (a null `score_basis` is accepted; only `unverified` is skipped), and the embedded names are the football-data spelling.
  If the server has no finished fixtures yet, "Learned from 0 matches." is correct, not a bug.
- `odds_snapshots` rows with `bookmaker = market` are readable under RLS (policy `odds_snapshots_read`: yes, all signed-in users)
  and `prices` has the documented shape.
- PostgREST accepts `home_goals=not.is.null`, `fixture_id=in.(...)` with up to 80 ids and the embedded competition columns.
- Competition columns `football_data_code`, `odds_api_sport_key`, `pilot_status` are filled by the seed (CR-5). If they are null the
  mapping falls back to the name only; a name the model does not know shows "does not cover this competition".
- Until the server has fixtures and forecasts the My model rows are not visible at all (they sit beside a Shared forecast).
- UI on a real device (spacing, row height) is unseen.

## Known limits and risks

- Clubs missing from the seed (promoted or newly listed since 2026-10-06) show "could not match" and are not learned.
- Double learning: while v1.3's provider keys and `SettlementWorker.teachModel` still exist, the same real match can be taught
  once from the provider (id `m:<id>`) and once from the server (`sv:<id>`). Small effect; it disappears when the key-removal gate
  retires the worker. Not changed here to keep v1.3 behaviour intact.
- A reinstall (or clearing app data) loses what the phone learned; the first run after that re-learns from 2026-10-06.
- Different phones start learning at different times, so numbers differ between phones by design.
- "Learned from {n} matches" counts matches learned from the server by this phone since this feature was installed (not the
  seed's history). C27 wording is literal, so "1 matches" appears for one match.
- Not built: the "My model" screen (tapping the label), the "How to read this" entries, match detail with server forecasts (the
  v1.3 match detail never shows server forecasts; the Account list is the only place server forecasts appear today), My model
  in the assistant text or "For you" ordering (must stay off), and the tournament Rules line.

## Owner: test "My model" on the Galaxy S22 Ultra

Same install route as before (Actions page, newest green "Android build" for branch `v2/p1-mobile-mymodel`, download
`bet-analyst-debug-apk`, unzip, tap `app-debug.apk`, Update; do not uninstall). The server needs fixtures with forecasts for
anything to show; if it has none you will see "No upcoming matches on the server yet" and that is expected.

1. Open Bet Analyst, tap the person icon (top right, next to the gear). If signed out, tick the box and sign in with Google.
2. Wait a few seconds. Under "Upcoming matches" each match with a forecast shows "Shared forecast" and its numbers first.
3. Under them look for "My model", the line "Learns on this phone from finished matches. Not used for prices.", then one of:
   percentages; "My model is catching up on N finished matches." (first run only, then it switches to percentages);
   "My model could not match one of these teams."; "My model does not cover this competition."
4. Check each card: "Learned from N matches." under the percentages; "Bets are priced from the shared forecast." at the bottom of the
   card; no "Add" button on any row.
5. Find a match where the two Home/Draw/Away numbers differ by 5 points or more: a plain sentence "My model is N points higher
   (or lower) than the shared forecast for ..." should appear in normal text colour. Where they differ by less, no sentence.
6. Tap Refresh. The Shared forecast stays on screen; the My model row may show "..." briefly then return.
7. Turn on airplane mode, close and reopen the app, open Account: sign-in persists but the match list needs internet, so the screen
   shows the "No connection" message; that is as designed this slice. v1.3 screens still work offline.
8. Close the app fully, reopen: "Learned from N matches." keeps its number (it is stored on the phone).
9. Send the project manager a screenshot of one card for each state you see, and any red message.

---

# Phase 1, task 3: UI polish 1 (branch `v2/p1-mobile-polish1`)

17 Nov 2026 · Mobile agent. CI: every step pushed and built; final run 43980454732 green. One intermediate run failed on a missing import (fixed in the next commit).

Done: M1 neutral "Gap: +N points" with a "?" help dialog everywhere value/EDGE/break-even was shown (engine text from v1.3 is filtered at display by `NeutralText`; stored data and engine tests untouched); M4 "Bet builder" / "Add to bet" / "Place bet"; S5 whole-percent chips in one colour, odds with two decimals, "Pays X for each 1" helper; M2 spoken one-sentence summaries on suggestion rows, pick cards, bet cards and server match cards; M3 body text 14sp, labels 12sp, 48dp and 8dp gaps on Won/Lost/More, tab labels capped at 130% font scale; M5 server match card (placeholder initials badge, data-age and kickoff flags, Shared forecast row then My model row with identical bars, "Home win pays X", no Add on My model); S1 Scan and Picks merged into a Matches tab with a labelled "Scan for new matches" button (the scan screen is a sub-screen with Back); S4 one profile button (Account, Settings) and an always-visible tournament chip (with "Create or join").
Tests added: FormatTest, SpeakTest, MatchCardTextTest.

Not verified (no device): visual layout and spacing, TalkBack reading order, 200% font scale (the five-label bar is now four labels and capped at 130%), the Won/Lost/More row at large fonts, dark and light themes.
Not done: Add button on the server match card (the builder cannot place bets on server fixtures yet; the shared row shows the price only), real team badges (M6 needs image URLs), server matches inside the Matches tab (they remain on Account), S2 first-run order, S3, S6, C items. "Gap" is model chance minus 1/odds (price implied chance); older picks used expected return, so numbers differ from v1.3.

---

# Phase 1, task 4: redesign screens and themes (branch `v2/p1-mobile-redesign`)

17 Nov 2026 · Mobile agent. CI: Android build green on the screens commit (run 44092571174) and the themes commit (run 44093025728); two earlier runs failed on one wrong test expectation, fixed.

## What changed (from docs/v2/ux/redesign/*.dc.html)
1. **Matches tab** (home): server matches as cards: competition and kickoff, two team rows with placeholder initials badges, ONE stacked bar per forecast with three percentages under it, My model smaller and in the second accent, a gap line only at 5 points or more ("Gap: +7 points on Away win", with "What does this mean?"), an "Odds N h old" tag only when stale over 6 h, filter chips Today / Tomorrow / Weekend / All leagues (starts on Today if anything is on today, else All). Explainers, "Learned from N matches" and the C27 sentences are behind the info marks and the gap link. Buttons below the list: "Scan for new matches", "My scanned picks" (the old Picks screen), "Refresh matches". Signed out: a card with "Sign in".
2. **Match detail** (tap a card): teams, Shared forecast card, Markets list (1X2, Over 2.5, both teams to score, double chance) with Add where the server has a price, My model block without Add, bottom bar "Your bet: N legs / Combined odds / Open".
3. **Builder** (full screen): tournament or Practice switch (active v1.3 tournament), legs with remove, stake chips 10/25/50/100, "Returns if all win" largest, rule checks from the tournament's local rules (odds limit, stake rule, first kickoff), Place bet.
4. **Tournament home**: header and cards filled from the active local tournament (balance, goal, rules as sentences); your row is real; friends and ranking are a clearly marked placeholder. The old tournament list, edit and New stay below ("All tournaments").
5. **Stats**: new header, accuracy block (shows "collecting data", no numbers: nothing is scored yet), "Your bets in <tournament>" placed/won/lost and net result from this phone's bets. The old charts stay below. "Your pattern" block not built.
6. **Welcome** replaces the old key-first intro: logo, three points, terms checkbox, Sign in with Google, hint that keys live under Settings > Advanced. Added "Continue without signing in" (not in the mockup). Settings: key section renamed "Advanced: API keys".
7. **Account** is now a small profile/sign-out screen (server matches were removed from it). Bottom bar: Matches, Tournaments, My bets, Stats; own headers replace the app bar on Matches, Tournaments, Stats, match detail and builder.
8. **Themes**: tokens in `ui/theme/AppThemes.kt`; Pitch, Midnight, Graphite, Daylight, Sunrise, Follow phone (Pitch/Daylight). Settings > Appearance lists them with swatch strips; applies at once; stored in SharedPreferences `ui_theme` (phone only). Status and navigation bar colours and icon tone follow the theme. The redesign screens take every colour from the tokens (`rd()`); older v1.3 screens follow through the Material scheme built from the same tokens. `ThemeContrastTest` computes WCAG ratios: text, muted text, both accents and button text must be 4.5:1 on background, card, inner card and nav in all five palettes; Shared forecast and My model accents must differ in luminance by at least 0.05.

## Deviations from the mockups
- Pitch My model blue is #A8C6FF, not #8FB8FF: the README blue is almost the same lightness as the green, which breaks the "not by hue alone" rule.
- Team names are shown in full next to the badge (the mockup has them swapped with the initials).
- The mockup's chips are 44dp tall (touch target) instead of about 34.

## Stubs and placeholders (said plainly)
- **Place bet does nothing on the server**: `place_bet` and `price_builder` are text only in API_CONTRACT. The builder shows "Placing bets on server matches is coming next. Nothing was placed." Combined odds and returns are the plain product of leg prices, labelled as such; the server prices same-match legs together.
- The scanned picks still use the old bet slip bar and sheet (restyled only by the theme colours), because they create local bets.
- Tournament standings, accuracy percentages and bookmaker accuracy are placeholders (no data yet). Team badges are initials (M6 needs image URLs).

## Not verified (no device)
Everything visual: card layout, spacing, bar proportions, every theme on screen (none checked by eye, all five palettes only by the contrast test), status/navigation bar colours on One UI 8, light and dark system bars, TalkBack order on the new screens, 200% font scale, the Welcome layout on a small screen. Server field names read for markets (btts, double_chance keys) follow API_CONTRACT and were never run against the real server.

## Owner test on the S22 Ultra
Install over the existing app (no uninstall): newest green "Android build" on branch v2/p1-mobile-redesign, artifact `bet-analyst-debug-apk`.
1. First run of this build shows your old intro state: to see the new Welcome open Settings (profile icon, Settings), tap "Show the intro again", then restart the app.
2. Matches (home tab, signed in): cards with two stacked bars; tap the "i" marks and "What does this mean?" for the explanations; filter chips; "Scan for new matches" and "My scanned picks" still work.
3. Tap a card: markets list; tap the green plus on two markets; tap Open on the bottom bar: Builder; try the switch, stake chips and the checks; tap Place bet and read the "coming next" message.
4. Tournaments: home block on top, your older tournaments below. Stats: new top blocks, old charts below.
5. Settings > Appearance: tap each theme; the whole app, status bar and bottom bar should change at once; close and reopen the app: the choice stays. "Follow phone": switch the phone between light and dark.
6. Send screenshots of Matches, Match detail and Builder in two themes, plus anything unreadable.

---

# Team badges and flags (M6) - branch `v2/p1-mobile-badges`

Branched from `v2/p1-mobile-redesign` (origin/main does not yet contain the redesign, and the badges build on its screens).

- **Library**: Coil 2.7.0 (`coil-compose` plus `coil-svg`), added to `gradle/libs.versions.toml` and `app/build.gradle.kts`. Chosen because it is small, Compose native, and decodes SVG (football-data crests are often `.svg`). It uses the OkHttp already in the app. The image loader is set once in `BetAnalystApp` (SVG decoder, 50 MB disk cache in the app's own cache folder `team_badges`, so no storage permission; INTERNET was already declared).
- **Data**: the fixtures query now selects `home:teams!home_team_id(name,image_url)` and the same for away. `FixtureWithForecast` has `homeImage` / `awayImage`; `SupabaseParsers.imageUrl` accepts only http(s) addresses. `ServerLeg` carries both teams' names and images.
- **Where shown**: Matches cards, match detail header (52dp), Builder legs (two 24dp badges). `TeamBadge(name, ..., imageUrl)` falls back to the initials circle when the address is null, while loading, and when loading fails.
- **TalkBack**: the image is decorative; the team name is always in the card's spoken sentence, so "Badge of X" would only repeat it.
- **Not done**: the scanned picks (old v1.3 flow) and v1.3 tournament cards show no badges: that data comes from the v1.3 providers, which hold no image address. The tournament home shows no team. Shown only for server matches.
- **Not verified**: I cannot run the app. Unverified: that crests render (SVG especially), their look on each theme (transparent crests sit on the card colour), the cache working offline, and that the real `teams.image_url` values are filled. The wrong-team data bug (Roma vs Romania) is a server matter and is not worked around.

---

# Place bet on server matches (branch `v2/p1-mobile-placebet`)

Replaces the "coming next" stub. The phone calls the database functions of migration 0001 over PostgREST (`/rest/v1/rpc/<name>`) with the signed-in user's own token and the publishable key. No service key, no edge function for these calls. The API_CONTRACT text says `/functions/v1/place_bet`; the deployed reality is the SQL function with `p_` parameters, and that is what the app uses.

## What the app does
- **Live preview**: `price_builder(p_legs, p_tournament_id)` on every change of picks or target. Odds, cap, per-leg odds, model-priced marker and stake limits are the server's. The phone computes no price for a server match (the old "Combined odds" product was removed from the match screen bar and the builder).
- **Place bet**: confirmation dialog (legs, odds, stake, returns = stake x server odds, "Priced from the shared forecast.", "You can cancel until ...", C9 visibility line), then `place_bet(p_client_request_id, p_tournament_id, p_legs, p_stake, p_expected_odds)`. One request id per slip (new id when picks, target or stake change, and after a success), so a retry returns the original bet (`replayed`). The button is disabled while the call runs. No reply: "Checking whether your bet was placed..." then a read of `bets` by `client_request_id`, then "Your bet was placed." or "Your bet was not placed. Nothing was taken from your balance."
- **ODDS_CHANGED**: nothing placed; the dialog shows old and new odds and needs a second tap ("Confirm at 4.50") or Back. **FIXTURE_STARTED** with a leg number removes that pick (C7). Other codes show COPY wording (C5, C7, C14, C24) in `BetErrors.text`; wording I had to write because COPY has none: ODDS_STALE, MARKET_UNAVAILABLE, DUPLICATE_LEG, NO_LEGS, INVALID_REQUEST, INVITE_USED_UP, TOURNAMENT_FULL, the unknown-code line.
- **Tournaments**: read from the server (`tournaments`, `my_balances`; row-level security returns only the user's own). Switch Tournament / Practice in the builder. With no server tournament, Place bet is a Practice bet. **Join with a code** calls `join_tournament`. The local v1.3 tournaments are untouched and no longer used by this builder.
- **My bets**: new switch "Server bets" / "Scanned picks" (the old tracker, unchanged). Server bets are read from `bets` (own, `origin = app`) and `bet_legs` (named columns): status word (Open, Locked, Won, Lost, Void, Cancelled), legs, odds, stake, payout, and Cancel bet until the first kickoff, with the C24 dialog and messages. `cancel_bet` is the authority; a late tap shows the locked message.
- Nothing from My model is sent: the leg body holds only fixture id, market, selection and line (unit-tested).

## Not available on the server yet (checked in 0001)
- `create_tournament`, `create_invite`, `preview_invite`: do not exist, so tournaments cannot be created in the app; the owner must create one another way (or the Backend agent must add them). Joining needs an existing invite row.
- `accept_terms`: the contract describes it, but there is no SQL function and no grant in 0001, and no edge function is known to be deployed. The app still calls `/functions/v1/accept_terms` after sign-in as before (best effort, result ignored). `place_bet` does not check terms in SQL, so it does not block. Needs a decision from Backend.
- `share_bet`, `copy_bet`, the tournament leaderboard screen: not part of this task.

## Limits and not verified
- No device and no live call were possible. Never run: the real PostgREST error body shape (I read `message` as the code and `details` as JSON text, per `private.fail`; the HTTP status is ignored on purpose), the `my_balances` read, `bet_legs` column reads, join with a real code, a real cancel.
- The Open/Locked word and the Cancel button use the phone clock (display only). The server decides, so a wrong clock shows a button that answers "locked". FLOWS asks for server time.
- Practice stake: the chosen stake is sent (the server allows it) so a payout can be shown; it uses no balance.
- Stake field limits come from the last `price_builder` answer; the balance shown is the server's at that moment.
- Unit tests: request bodies, parsers, every error code mapped and worded, stake checks, banned words (`BetApiTest`).

---

# QA round 3 fixes (branch `v2/p1-mobile-qa3`)

## M-2 session storage fails closed (done)
`data/SecureKv.kt` (`FailClosedKv`) is now the only storage path for `v2/SessionStore.kt` and for `data/EncryptedSettingsStore.kt` (the v1.3 keys). If the encrypted file cannot be opened (one retry after deleting an unreadable file) or a write to it fails, values stay in memory until the app closes and are never written to plain preferences; both plain-file fallbacks (`v2_session_plain`, `betanalyst_prefs`) are gone. The Account screen then says: "This phone could not open its secure storage. You stay signed in only until you close the app, then you sign in again." Effect for the owner: only if the keystore is broken, a typed v1.3 key is lost at app close. Existing values keep loading (numbers and flags stored natively by older versions are read as text). Tests: `FailClosedKvTest`.

## M-3 badge images (done, app side)
`v2/BadgeUrls.kt`: only `https`, host exactly `crests.football-data.org`, default port, no user name or password, file type png/svg/jpg/jpeg/webp, at most 300 characters. Checked when the server row is read and again in `TeamBadge`. The image loader's own HTTP client refuses any request or redirect hop to another host or to http, and any body over 1 MB. Because only that host passes, `SvgDecoder` only ever sees football-data files (they serve SVG). Anything else shows the initials circle. Tests: `BadgeUrlsTest`, `TeamImageParseTest`. Not done here: the matching check in `model/server/jobs.py` (Model agent's area). Risk to confirm: if the database holds crests from another host (older football-data v2 data used Wikimedia addresses for some clubs), those teams show initials until the host is added to `BadgeUrls.ALLOWED_HOSTS` on purpose.

## M-4 v1.3 provider code (inventory and plan; NOT removed, owner decision needed)
`okhttp-logging` was unused and is removed (done). Everything else is the working v1.3 scan engine; removing it removes features the owner uses, so I stopped.

Files holding the strings `scan-apk.sh` looks for (host or header names), from a search of `app/src/main`:
- `data/remote/FootballDataOrgClient.kt` (api.football-data.org, X-Auth-Token), `data/remote/ApiFootballClient.kt` (api-sports host, x-apisports-key), `data/remote/OddsApiClient.kt` (the-odds-api.com), `data/remote/Dtos.kt` (odds API comments)
- `ai/ClaudeAnalyst.kt` (api.anthropic.com, x-api-key, anthropic-version)
- `data/EncryptedSettingsStore.kt` (key_anthropic, key_football_data, key_api_football, key_odds_api)
- `core/Contracts.kt` (comments naming the headers and hosts), `ui/settings/SettingsScreen.kt` (two host names in help text)
Callers that depend on them: `data/remote/CompositeFootballGateway.kt`, `core/AppContainer.kt`, `work/DefaultScanRunner.kt`, `work/ScanDiagnostics.kt`, `ui/scan/ScanViewModel.kt`.
These files are the scan: fetching matches and odds, the Claude analysis, and the keys. "Scan for new matches" and "My scanned picks" cannot work without them.

Options (not chosen by me):
1. Allowlist in `scan-apk.sh` (HOSTS and NAMES only, never FORMATS or JWT) with a removal date. App unchanged, owner loses nothing; the gate then no longer proves the app is free of provider calls.
2. Two build flavours: `v2` (no v1.3 clients; scan and picks screens and key settings hidden, interfaces bound to empty implementations) and `legacy` (today's app, for the owner). The gate scans the `v2` APK. Owner keeps scan on the legacy build only. Medium work: Gradle flavours, source sets, empty `FootballDataGateway`/scan runner. I would not hide strings by splitting or encoding them: that only defeats the scan.
3. Remove the v1.3 clients, key screens and scan now. Owner loses Scan for new matches, My scanned picks (and the bets made from them), Claude analysis and the Advanced key screen; keeps server matches, My model, Builder with server bets, tournaments from the server, themes. Local tournaments and tracker remain but fill only from server bets.
4. Move scanning to the server (the intended end state): the server job fetches provider data, the app shows its results; then option 3 loses nothing.

My recommendation: option 1 now (so the gate can run on a real APK), option 2 or 4 before the gate counts as proof. Tell me which to build.

## L-items in the app area
None of the L items is an app defect. L-3: the app does not read `ledger_entries` at all (it reads `my_balances`), so `idempotency_key` can be revoked for clients without affecting the app. The backup note (`dataExtractionRules`) stays unneeded while `allowBackup=false`.

## Ran vs read
Ran: CI build and all unit tests green (including the new ones). Read only: no device test of storage failure (it needs a broken keystore), no real crest load, no APK scan (`scan-apk.sh` was not run on the built APK by me).

---

# Phase 1, task 5: terms gate, create tournament, invite and join, creator Void bet (branch `v2/p1-mobile-tournaments`)

17 Nov 2026 · Mobile agent. Cut from the then-current origin/main (c2200d9; the local tracking ref was stale at e7f6624). Backend 0003 and 0004 are the contract; where API_CONTRACT section 4 bodies and the changes table at the top disagree, the table matches the SQL and the app follows the table (see "Contract notes").

## What changed
1. **Terms and age gate** (`v2/TournamentFlow.kt` `TermsGate`, `ui/redesign/TermsScreen.kt`). After sign-in, and at every start while signed in, the app reads its own `profile_settings` row and `app_config.terms_version`. If age or terms are missing or older than the server's version, a full-screen "Adults only" screen covers the app: the C1 statement, five plain lines of terms, two separate unticked boxes (18+, accept), Continue (calls `accept_terms` with `p_age_confirmed: true`, `p_terms_version`) and Sign out. Any call that answers `TERMS_REQUIRED` (checked centrally in `SupabaseApi.rpc`) opens the same screen. Failures are mapped from the real PostgREST shape (message = code, details = JSON text) to plain sentences; no code or JSON is shown. If the server's terms version is newer than the app's, it says "Update the app" and does not send an acceptance. Offline at start: the gate stays quiet (the server enforces). The old Welcome and Account checkboxes and the old `/functions/v1/accept_terms` call are gone; both screens now say the confirmation is on the next screen.
2. **Create tournament** (`CreateTournamentScreen.kt`, route `tournament/new`, opened from Tournaments > "Create a tournament"). Name, start/end date pickers (time zone shown, ends at 23:59 of the last day), competitions read from the server (the active seeded ones, grouped Club / National teams, Select all / Clear), starting balance (default 100), four allowed markets (saves and offsides are not offered), staking rule none or minimum share % plus threshold, odds limit 2 to 500 (default 500), up to 10 typed prize titles (UX limit; backend allows 20). "Review" shows the rules as the C12 sentences, then "Create tournament". One `client_request_id` per form content (new id when anything changes, new id after success), so a retry or a lost reply returns the original tournament. A server `INVALID_REQUEST` reopens the form with the named field marked. The new tournament becomes the one the builder uses.
3. **Invites and join** (`ServerTournaments.kt`, `JoinScreen.kt`, route `tournament/join`). Each server tournament card on the Tournaments tab shows its code from `get_invite` with Copy code and Share link (C13 text through the Android share sheet). Creator only: "New code" (`create_invite` with `p_revoke_others: true`), "Stop this code" (`revoke_invite`), "Make a code" when none. Join: code field, "Find" (`preview_invite`) shows creator, members and the rules in sentences, then "Join {name}" (`join_tournament`). Already a member says so and opens it. **Every unknown, revoked, expired, blocked or deleted-creator code is the one message** "No tournament matches that code. Check it and try again." (the server already sends one code). The old Builder join dialog was replaced by this screen. Deep link: `betanalyst://join/CODE` (intent filter on the main activity) opens the join screen with the code and shows the rules; it never joins by itself.
4. **Void bet** (creator only). On a tournament the signed-in user created, "Settled bets (creator tools)" lists won and lost bets from `get_visible_bets` (the S2-safe path; only bets shown in full), with member names and legs. "Void bet" opens a sheet with the C19 effect text, a required reason (10 to 200 characters; backend accepts 3 to 280) and `correct_bet` (`p_action: "void_bet"`). The list reloads after success. Members never see the button.
5. **Redesign**: all five screens use the theme tokens (`rd()`), card radius 18, 52dp pill buttons, 44dp+ touch targets, chips, no new colours or hosts; image loading and `BadgeUrls` untouched.

Also: `ServerTournament` gained `creatorId` (read with the tournaments query); the local v1.3 tournament editor is unchanged except its buttons now read "New on this phone" so they are not confused with server tournaments. v1.3 scan code is untouched.

## Contract notes (observed, not blocking)
- API_CONTRACT sections 4.2 to 4.4 and 4.10 still describe the old bodies (`{tournament, server_time}`, `{invite}` with 201, `{correction, bet}`, `BET_NOT_SETTLED`, `NO_CHANGE`). The SQL and the table at the top return a flat tournament object plus `replayed`, `{invite, server_time}`, `{bet_id, correction_id, balance_change, new_status, already_corrected}` and `NOT_CORRECTABLE`. The app reads the SQL shapes and also accepts the wrapped shapes. Backend should refresh those sections.
- `TOO_MANY_INVITES` exists in SQL but not in the contract; the app words it.
- Contract says 10 wrong codes per hour; the SQL has no limit yet (known). `RATE_LIMITED` is worded in case an edge layer adds it.
- FLOWS 2.4 says a new account that never completes the terms step "is removed by the server" on sign-out. No such server behaviour exists; the app only signs out.

## Verified (ran)
- GitHub Actions "Android build" on this branch: green (assembleDebug and testDebugUnitTest), run 44123577166 for the code commit.
- `TournamentApiTest` (36 cases) also compiled and run on the JVM with the PyPI Kotlin compiler (all 36 passed): terms logic and real error shapes, every form rule, exact request bodies (create, invite, void, accept), plain numbers (no `5E+2`), idempotent body, 10-prize limit, invite parsing and C13 text, link parsing (only `betanalyst://join/CODE`), the one neutral INVITE_NOT_FOUND message, rule sentences, void list filtering and effect text, creator-only errors, a banned-word scan of every new string, and that no model number is in any body.
- Not run in CI by me: the number of tests (report not opened by agents).

## Not verified (no device, no live calls)
Everything on screen (layout, date picker look per theme, keyboard handling, TalkBack order, 200% font); the real server answers (the app was written against the SQL, never called with a user token); `profile_settings` and `app_config` reads under RLS from the phone; the Android share sheet and clipboard; the deep link from a real chat app (custom schemes are often not tappable; the code is in the shared text too); rotation while the form is open (saved with a saver, untested); `get_visible_bets` row shape through PostgREST; `profiles` read of other members' names; the creator list on a tournament with real settled bets.

## Decisions for the owner
1. Terms wording: C2's second box says "read and accept the Terms of use and the Privacy notice", but those documents do not exist (OQ-25). I used "I accept the terms below." with five lines of terms (C28 in COPY.md). Approve or supply the documents.
2. Invite link: custom scheme `betanalyst://join/CODE` (placeholder from the contract) works only if the receiver's app makes it tappable. Keep as is, or host a plain web page later (FLOWS 5.3).
3. Prize and reason limits: app enforces 10 prizes (UX) and reasons of 10 to 200 (UX) although the backend allows more. Keep the stricter UX limits?
4. Void sheet shows the change ("goes down by 100") not "from {old} to {new}", because the phone does not read other members' balances.
5. When to switch `terms_enforced` on: only after the owner's own account has passed the gate once.

## Owner: test on the S22 Ultra
Install over the existing app (no uninstall): newest green "Android build" for branch `v2/p1-mobile-tournaments`, artifact `bet-analyst-debug-apk`.
1. Open the app. The terms screen should cover everything (your account has not accepted yet). Check both boxes are unticked, Continue is grey until both are ticked, tap Continue. Matches appears. Close and reopen: no terms screen.
2. Tournaments tab, "With friends": tap "Create a tournament". Try Review with an empty name: a message appears. Fill name, pick a few competitions, leave the rest, Review, read the sentences, Create tournament. You return to Tournaments and the new card shows a code.
3. Tap Copy code, paste it somewhere; tap Share link and send it to a second account/phone. "New code" changes the code; the old one stops working.
4. On the second account: Tournaments > Join with a code, type the code in lower case with a space, Find: the rules appear; Join. A wrong code shows "No tournament matches that code..."; same message for a stopped code.
5. Tap the shared link on the second phone if it is tappable: the join screen opens with the code and the rules, nothing joined yet.
6. Void bet (needs a settled bet in a tournament you created, so after a match finishes): open "Settled bets (creator tools)", Void bet, a reason under 10 characters keeps the button grey, then confirm. The second account's bet should show Void and the stake back. Only your own tournaments show this link.
7. Settings > Appearance: switch themes and look at the terms screen, create form and join screen (open each from the app). Send screenshots of anything unreadable.

---

# Declutter, warm themes, tab navigation (branch `v2/p1-mobile-declutter`)

17 Nov 2026 · Mobile agent. Cut from origin/main 918272b (terms gate, create/join tournament, void bet). Details, before/after per screen and the rule: `docs/v2/mobile/DECLUTTER.md`. Wording: `docs/v2/ux/COPY.md` C29.

## What changed
1. **Declutter** (owner: "too crowded"): create tournament is four steps with defaults (every competition chosen, 100 to start, all four bet types, no staking rule, odds limit 500); terms, join, tournament cards, match card, match detail, account and the Tournaments home were cut to one primary thing and a few lines, the rest under `Show` rows (`RdMore`). Logic is in `v2/DeclutterCopy.kt` (steps, presets, short rule sentences, market sections, card status) and is unit tested.
2. **Themes**: Ember, Cocoa, Terracotta, Sand added (Sunrise is grouped Warm too); Midnight softened; picker grouped Dark / Light / Warm / Automatic with swatches. Contrast test extended (10 choices, 9 palettes, warm check, group coverage, unknown id falls back to Pitch).
3. **Navigation**: `ui/nav/TabNav.kt` holds the route-to-tab and tap-plan rules; `AppRoot.goTab` follows them. A bottom-tab tap on Settings, Account, Profile, Create or Join leaves that screen and lights the tab.
4. **Badges**: fixed-size slot for crest and initials; tidier initials (`badgeLetters`). `BadgeUrls` untouched.

## Ran vs read-only
- Ran on the JVM with the PyPI Kotlin compiler (same method as phase 1 task 5): `DeclutterTest`, `TabNavTest`, `TournamentApiTest` (53 tests, 0 failed) and `ThemeContrastTest` (12, 0 failed, with a 6-line `Context` stand-in). Contrast ratios of all nine palettes were also recomputed in Python.
- CI "Android build" (assembleDebug + testDebugUnitTest), run 44147899967 on the code commit: green (4m19s), so the Compose files compile. No Android SDK in this workspace; test counts not read from the report.
- Read-only: every screen's look (layout, spacing, 200% font, TalkBack order of the new `Show` rows), the share sheet and date picker per theme, back-stack behaviour on a device.

## Decisions for the owner
1. Taps to create: 2 with the "Use the standard setup" link, 4 through all steps. You asked for 3. Merge Rules into Review to get 3, or keep Review as its own step?
2. Joining: the rules are one tap away (`See the rules`) rather than open; FLOWS says read before joining. Keep?
3. Terms: the full C1 statement and the five points are under `Read the terms`. Legal text visibility is your call.
4. Members on the tournament card need the count from the server (no column in the plain `tournaments` read). Backend: add `member_count` to a view or RPC; the app already reads it if present.
5. Match card no longer shows the competition name (it is on the detail header). Add it back as a small line?

## Owner: test on the S22 Ultra
Install over the existing app: newest green "Android build" for this branch.
1. Settings > Appearance: groups Dark / Light / Warm / Automatic. Try Midnight (calmer blue), Ember, Cocoa, Terracotta, Sand; reopen the app, the choice stays.
2. Open Settings (profile icon, Settings). Tap Tournaments in the bottom bar: you land on Tournaments, Settings is gone. Repeat from Settings with My bets and Stats. From Settings tap Matches. Open Account and tap a tab. System Back from a tab still works.
3. Tournaments tab: one filled button "Create a tournament", link "Join with a code". Create: type a name, tap "Use the standard setup", read three lines, "Create tournament". Then again through Next, Next, Review. Card shows name, status, code; tap Details for Copy, Share and the rest.
4. Join with a code: Find shows creator, members, your starting money; "See the rules" opens the list.
5. Matches: cards show kickoff, two teams with badges, Shared forecast and My model only; "More" holds Scan, Scanned picks, Refresh. Open a match: forecast first, "Match result" open, other sections closed, "About these numbers" at the bottom. Add a pick in Goals: the section title shows "1 chosen".
6. Badges: a team without a crest shows a neat initials circle of the same size as crests.
7. Send screenshots of anything still crowded or unreadable, in two themes.


---

# Phase 1: dense Matches list

17 Nov 2026 · Mobile agent · branch `v2/p1-mobile-dense` (from origin/main 6543375)

## What changed

Matches tab shows one short row per match by default (Compact), under sticky day headers, with one forecast summary per row (`Home 52%` and a thin bar). Tapping the summary opens both forecasts (Shared forecast and My model) inline; tapping the rest of the row opens match detail. The four filter chips became one filter button. Settings > Match list switches between Compact (default) and Comfortable (the previous cards). Estimate: about 2 matches per screen before, about 8 to 9 after on an S22 Ultra; the arithmetic is in `docs/v2/mobile/DENSITY.md`. COPY C30 lists the new wording. No server, engine, scan, image-host or theme-token changes; My model numbers are not sent anywhere.

## Verified, assumed

- Not built locally: the workspace could not download Gradle (proxy 403). GitHub Actions "Android build" run 44167846573 (assembleDebug + testDebugUnitTest) on the first commit: green, 3m39s. Test count not read (reports not downloadable by agents).
- Row heights, rows-per-screen and the look on a real device are estimates from layout arithmetic, never seen on a screen. Dropdown menu colours follow the Material theme and were not checked per theme.
- `MatchDensityTest` (9 tests) covers the pure logic only; the Compose layout has no UI test.

## Decisions for the owner

1. Is 64 dp per row right, or squeeze to about 56 dp (10 to 11 rows)?
2. Competition lines: none in Compact (inside the opened row and detail). Add a small header per league if wanted.
3. Keep Compact as the default?


---

# Dense list fix: rows without teams

Branch `v2/p1-mobile-dense-fix` (from origin/main ac22b04). Root cause, fix and tests: `docs/v2/mobile/DENSITY.md`, last section. In short: the forecast cell's full-width bar took the whole row, leaving the teams 0 dp; the cell is now a fixed 104 dp without a bar, names the favourite team, and the tournament line moved into the filter menu. COPY C30 row and summary wording updated. Not seen on a device by this agent.

---

# Compact opened row and sorting

Branch `v2/p1-mobile-sort` (from origin/main f4a7ebe). Details: `docs/v2/mobile/SORTING.md`, `docs/v2/mobile/DENSITY.md` (last section), COPY C31.

- Opened row: about 200 dp before (My model not covering) or 238 dp (with My model), about 92 dp now: one strip with `Shared` and `My model` lines, Home / Draw / Away labelled once, `Open match ›` as a text button, tinted square band, light animation.
- Sort pill next to the filter pill: Kickoff time (default), Shared and My model each with Strongest favourite / Home win / Draw / Away win. Flat list with date and time on each row, sticky `Kickoff order` way back, missing My model numbers at the end with `My model n/a`, ties by kickoff, persists on the phone, no network call, numbers stay on the phone.
- Verification: no Android SDK here (assembleDebug and tests run only in GitHub Actions); layout never seen on a screen. New tests in `MatchSortTest`.
- Decisions for the owner: Over 2.5 and Both teams to score are not sortable (the row does not show them); the Sort pill moves to a second bar row while a forecast sort is active on a 412 dp phone (long label); `n/a` as the short My model fallback in the opened row.



---

# Sort / filter sheet and bookmaker quotes

Branch `v2/p1-mobile-odds` (from origin/main cd65440, merged with 2a27a7c). Owner feedback from the phone: (A) "I can't filter by all options, my model being one of them"; (B) "The matches don't show any existing quotes when selected."

## A. Sort / filter (details: `docs/v2/mobile/SORTING.md`, COPY C32)

- One `Sort / filter` bottom sheet replaces the Sort menu: Source (Shared forecast / My model), Market chips (Kickoff time, Strongest favourite, Home win, Draw, Away win, 1X, X2, 12, Over 2.5, Under 2.5, Both teams to score), Order (High to low default / Low to high), Minimum chance chips (Any, 40, 50, 60, 70), switch `Only matches My model covers`, `Reset`, and a button that shows how many matches are left.
- Active choices are removable chips on one line under the title bar; one-tap `Reset`. With a market chosen the right cell of each row shows that market's percentage for the chosen source with a tiny label (`Over 2.5` over `61%`).
- All local: no extra request, My model numbers never leave the phone. Choice persisted (`ui_sort`, `match_sort`, new five-field value; the old two-field value still loads). Missing numbers go last, or are left out when a minimum or the switch is on; nothing is invented (Shared double chance and Under 2.5 are not derived from 1X2).
- Only the 2.5 goal line exists in the app (match detail and My model), so no other lines are offered.

## B. Quotes (finding and fix: `docs/v2/mobile/ODDS_FINDING.md`)

- **Root cause of `-`:** the app reads `odds_snapshots` (`bookmaker = market`) correctly. A tile is `-` when the fixture has no stored row, or when the read failed: the failure was swallowed (`catch ... emptyMap()`), which looked identical. Why the server has no row is not visible from the app (workspace cannot reach Supabase); the likeliest causes are the missing `ODDS_API_KEY` secret, the 48-hour look-up window, and unmatched Odds API events. Needed from the server: the three queries in ODDS_FINDING (or the Model job `odds-audit` mode). No server code or migration touched.
- **App fixes:** odds read failure surfaced (`oddsError`, line in match detail, text in `About these numbers`); `-` replaced by `No quote yet`; opened row has an `Odds` line under Home / Draw / Away with `2 h ago`; match detail shows the freshness or a one-line reason; each tile shows `Shared 61%` and the quote; bet-builder legs show their quote and the combined price (`Quotes multiplied` until the server prices the bet, then `Combined odds`).
- Tests: `OddsTextTest` (quote format, owner example line, partial and missing quotes, age, as-of time, stale tag, reasons, tiles, combined preview, parsing of the documented `prices` shape into tiles, banned words), `MatchSortTest` (rewritten for markets, minimum, covered switch, chips, persistence).

## Verified, assumed

- Ran: 53 pure-logic tests (the four v2 test classes touched, plus density and parser tests) on the JVM with the `tools/jvm-check` Kotlin compiler; GitHub Actions "Android build" on the pushed branch (run id in the final report).
- Never run: the screens on a phone; the bottom sheet, chip wrapping at 200% font and the second title line are from layout reading. Never run: any call to Supabase from this workspace.
- The extra 48 dp title-bar line on phones is a cost to row density (before: none in the default state).

## Decisions for the owner

1. Is the always-present `Sort / filter` line under the title bar (48 dp on phones) acceptable, or should the button return to the title row and only the chips appear when active?
2. Double chance and Both teams to score cannot be added to a bet because the server stores no quote for them; allow them as model-priced legs (contract B5 already prices them from the forecast)?
3. Look up odds earlier than 48 hours before kickoff (more Odds API credits)? (Model/Backend.)
4. Show which bookmaker a quote is (Pinnacle or the median of others, column `basis`)?


---

# Separate Sort and Filter buttons

Branch `v2/p1-mobile-sortfilter` (from origin/main 3ab5bbd). Owner feedback (S22 Ultra, Sand/dark-warm): the single `Sort / filter` button sat on its own line (wasting a row) and the model was wrong. Details: `docs/v2/mobile/SORTING.md`, `DENSITY.md` (last section), COPY C33.

- Two compact buttons in the title row next to the account circle: `Sort` (how to arrange) and `Filter` (what to show). Short active labels (`Sort: 1 ↓`, `Filter: My model`). No line under the title bar, no chip line. They wrap to a second row only below 360 dp or at font scale 1.15 and up.
- Sort sheet: `Ranking by: My model` with one-tap switch to the other forecast; rank by Kickoff time (default), 1, X, 2, 1X, X2, 12, Over 2.5, Under 2.5, Both teams to score; Highest first (default) or Lowest first.
- Filter sheet: When (Today, Tomorrow, Weekend, All leagues, moved from the title-bar menu), Forecast source (Shared forecast / My model), switch `Only matches My model covers`, minimum chance (Any, 40, 50, 60, 70) for the outcome chosen in Sort.
- Owner flow: Filter: My model (optionally the covered switch); Sort: 1, Highest first; then X, then 1X.
- Rows keep time and both team names and the 104 dp cell; the cell now reads `1` / `X` / `2` / `1X` ... over the percentage. "Strongest favourite" was removed (old saved value keeps the rest and ranks by kickoff). Saved value format unchanged, so old saves migrate.
- Rows per screen (estimate, S22 Ultra default font): about 9 before, about 10 after (one 48 dp row back); 360 dp phone: about 7 to about 8.
- Verified: the pure logic and tests (`MatchSortTest` 30 tests, `MatchDensityTest` 11) compiled and passed on the JVM with the `tools/jvm-check` Kotlin compiler (core, engine, v2 pure files with small stubs for the Android-only types). Read only: all Compose code (`SortFilterSheet`, `CompactMatchRow`, `MatchesScreen`), which needs the Android SDK; GitHub Actions is the first real compile. Never seen on a phone.
- Decisions for the owner: (1) the `Filter` button has no day label any more (the day is in the Filter sheet and, when ranked, on each row); is that clear enough, or should it read `Filter: Today`? (2) Cell label `1` over `62%` instead of the literal `1 · 62%`: fine? (3) Source is one setting shared by Sort and Filter (flipping in either changes both): confirm. (4) `Strongest favourite` removed as asked; bring it back?


---

# API-Football: badge host, member counts, double chance and BTTS quotes

Branch `v2/p1-mobile-apif` (from origin/main 02677b1). The server flips its source later; until then everything old keeps working.

- Badges: `BadgeUrls.ALLOWED_HOSTS` is now exactly `crests.football-data.org` and `media.api-sports.io` (no wildcard). All other rules unchanged (https only, port 443, no user info, png/svg/jpg/jpeg/webp, at most 300 characters, loader refuses other hosts, redirects, http, over 1 MB). Tests: the api-sports logo is accepted; `media.api-sports.io.evil.com`, `api-sports.io`, `cdn.api-sports.io`, `v3.football.api-sports.io`, http, `user:pass@`, port 8443, gif, no extension, too long stay refused.
- Tournaments: `BetFlow.loadTournaments` calls `POST /rest/v1/rpc/list_my_tournaments` (body `{}`) first. `BetParsers.myTournaments` reads the flat objects, keeps open tournaments, orders by start date (as the old read did) and reads `member_count`; `staking_rule` is an object in this RPC (text column in the plain read), both shapes are read. Any failure (not 2xx, not an array, no connection) falls back to the old `tournaments` read with no count and no error text. The card already shows `N members` (`DeclutterText.members`) when the count is known. `my_role`, `joined_at`, `my_final_rank` are ignored for now (closed tournaments are not listed by the app).
- Quotes: parsing of `double_chance` (1X, X2, 12), `btts` (yes, no) and `total_goals` 2.5 over/under from the `market` row already matched the contract. Change: `OddsText.tileReason` now says `Not quoted for this market.` whenever the match has a stored odds row but not that key (before it assumed double chance and BTTS were never quoted); with no stored row it gives the match-level reason; the tile reads `No quote yet`. A tile with a quote is a bet leg at that quote (the screen already enabled a tile only when `odds != null`); without a quote the tile stays disabled. Server check: `price_legs` (0001, 0004) accepts `double_chance` (1X, 12, X2) and `btts` (yes, no) with no line, and `total_goals` with a line 0.5..10.5, so these legs are priceable; the app sends only fixture, market, selection, line and the server re-prices (tested).
- Not done: only Over 2.5 is a tile (Under 2.5, BTTS No and other goal lines have no tile); `bttsNo` and `under25` are parsed but unused by the tiles.
- Ran: pure parsers (`BetParsers.myTournaments`, `tournaments`) compiled with the Kotlin 2.0.21 compiler from the Gradle distribution and run on sample bodies (empty list, missing fields, bad bodies, object staking rule). Read only: `BadgeUrlsTest`, `OddsTextTest`, `BetApiTest` additions (not run: no Android SDK or Gradle download here), `BetFlow` (Android, network); CI is the first full compile. Never seen on a phone.
- Decisions: show BTTS No / Under 2.5 / other goal lines as tiles now that the server can hold them? Show closed tournaments from `list_my_tournaments` (with `my_final_rank`) in a past-tournaments list?
- Phone test after the server flips: (1) Matches tab, open a match of a club that had no crest before: the api-sports logo shows, else initials. (2) Tournaments tab: each card reads `N members` under the name; in airplane mode or with the RPC missing the card shows no count and no error. (3) Open a match in one of the 15 quoted competitions: Both teams to score, `1X`, `X2`, `12` tiles show prices (e.g. 1.50) and can be added; a match without them shows `No quote yet` and `Not quoted for this market.` with the tile not addable. (4) Add `1X` and Both teams to score to a slip: the server price is shown and the bet places.


---

# Brand, terms visibility, preset avatars, Profile screen, themes (18 Nov)

Branch `v2/p1-mobile-brand` (from origin/main c5b82a8). Owner requests of 18 Nov. Terms finding: `docs/v2/mobile/TERMS_FINDING.md`.

1. **Terms.** Cause and fix in TERMS_FINDING.md. The gate no longer skips silently while the server is reachable; the terms are
   reachable from Profile > "Terms and age confirmation" (read-only text, "Accepted on <date>" or "Not accepted yet", Accept button),
   from Settings > About, and as a "Read the terms" link on the first-run and Account sign-in screens. A one-line diagnostic is shown in small print.
2. **Name.** User-visible name is Match Analyst (manifest label via `app_name`, Welcome, title fallback, onboarding, notification, scan diagnostics,
   share text C13, terms text, docs/COPY). `applicationId`, package, deep link `betanalyst://`, prefs keys and signing are unchanged.
3. **Icon mock-ups.** `docs/v2/ux/icon/` (four SVG concepts, `ICON_SHEET.html`, README with the adaptive-icon plan). Launcher icon not changed.
4. **Avatars.** `v2/AvatarCatalog.kt` (pure: ids 1..64, fallback, glyph and colourway mapping, initials, name rules, PATCH body),
   `v2/ProfileStore.kt` (read profile, optimistic save, revert with a plain sentence), `ui/profile/AvatarView.kt` (Canvas, 16 original glyphs in 4 colourways, no image files),
   `ui/profile/ProfileScreen.kt` (picker sheet: scrollable grid of 56 dp tiles). `SupabaseApi.patchProfile` is `PATCH /rest/v1/profiles?id=eq.<me>`
   with `Prefer: return=representation` (the column grant allows only `display_name` and `avatar_id`); a 200 with no row is treated as failure.
   Decision: **preset 1 is the initials avatar** (it is the database default, so "unset" and "chose 1" cannot be told apart); presets 2..64 are glyphs.
   Shown in the title-row account circle (Matches header and app bar), on the Profile screen, on the join preview (creator) and next to member names in the void list.
   `get_leaderboard` returns `avatar_id`, but the app has no leaderboard screen yet, so nothing there; `CorrectionApi.parseAvatars` is the reusable reader.
   No upload, camera, gallery or storage permission was added. An on-device-only photo would be a separate owner decision (it would need a picker or camera permission and would not be seen by other players).
5. **Profile and Theme.** Tapping the account circle opens Profile: avatar, name, Theme (tiles grouped Dark / Light / Warm / Automatic, one tap applies),
   then Account, Terms and age confirmation, Settings. Settings keeps a link ("Choose a theme") to it. The picker code moved from `ui/settings/AppearanceSection.kt` to `ui/profile/ThemePicker.kt`.
6. **Themes.** Removed Ember, Terracotta, Sunrise. Added Ocean (dark teal-navy, cyan), Violet (dark aubergine, lilac), Sky (light blue-white, cobalt, My model deep plum),
   Rose (light rose-white, deep rose, My model deep teal). Reason: the old set was mostly brown; the new accents are at hues 187, 275, 217 and 343 degrees, and
   `ThemeContrastTest` requires accents of the same mode to be at least 25 degrees apart. Saved ids migrate (`AppThemes.migrated`: Ember to Cocoa, Terracotta to Rose,
   Sunrise to Daylight; the stored value is rewritten once); unknown ids fall back to Pitch. Contrast test extended (11 choices, 10 palettes, hue spread, migration);
   every palette: body, muted and both accents 4.5:1 on bg, card, inner and nav; button text 4.5:1; badge initials 4.5:1; accent on bg at least 3:1.
   Earlier text in this file that lists Ember, Terracotta or Sunrise is history.

---

# Phase 1, task: Tips of the day, competition groups, Personalise, photo, disclaimer (18 Nov 2026)

Branch `v2/p1-mobile-tips` (from origin/main 0438d08). Owner requests A to F of 18 Nov (after testing the latest build).

## What changed

| Request | Change | Where |
| --- | --- | --- |
| A Profile | One `Personalise` button (sheet: photo, name, 64 presets) replaces `Choose a picture` and `Edit name`; the Theme section is one row `Theme: Midnight` with a small swatch, opening a sheet of 3-per-row swatches (one tap applies and closes). Entries: Account, Terms and disclaimer, Settings | `ui/profile/ProfileScreen.kt`, `ThemePicker.kt`, `v2/ProfileText.kt` |
| B Photo | Photo Picker, 256 x 256 circle PNG in the private no-backup folder, shown in the title circle and the Profile; never uploaded; `Remove photo`; cleared on sign-out. See `PHOTO.md` | `v2/LocalPhotoStore.kt`, `v2/PhotoMath.kt`, `AvatarView.kt` |
| C Terms | Gate unchanged. Disclaimer section added to the screen behind Profile > `Terms and disclaimer` (also Settings > About). `TERMS_REQUIRED` now opens the gate from every authenticated path (reads, database functions, profile update), not only `rpc`. The gate's start-up decision is a pure function (`TermsLogic.stateFor`) with tests | `v2/TournamentCopy.kt`, `TermsInfoScreen.kt`, `SupabaseApi.kt`, `TournamentApi.kt` |
| D Groups | Competition headers inside each day, owner order, European cups first on their days, server `display_order` with built-in fallback, switch in Filter. See `GROUPING.md` | `v2/CompetitionOrder.kt`, `MatchesScreen.kt`, `SortFilterSheet.kt` |
| E Tips | Collapsible `Tips of the day`, top 5, quote >= 1.35, 1/2/1X/X2/12, source chip. See `TIPS.md` | `v2/Tips.kt`, `ui/redesign/TipsSection.kt` |

Profile height (default font, layout arithmetic, not measured): about **400 dp** (12 + avatar row 64 + 12 + button 48 + 12 + theme row 56 + 12 + three entries 3 x 56 + 4 + 12), against about 1070 dp before; it fits a 360 x 640 dp phone (content area about 476 dp) without scrolling. At large text rows grow and the screen scrolls; nothing is cut (buttons and tiles wrap, `heightIn(min)` everywhere).

Matches screen space (S22 Ultra, app area about 755 dp, 65 dp rows): before 10.2 rows; with grouping (one competition header, 36 dp) 9.6; Tips open (120 dp) plus one header 7.8; Tips collapsed (52 dp) plus one header 8.8. Each further competition on screen costs about 0.55 row; the Filter switch gives the old density back.

## Re-verification of TERMS_REQUIRED (request C)

`SupabaseApi.rpc` used to be the only caller of `TermsGate.markNeeded()`. The check is now in `authedRaw` (used by `rpc` and `patchProfile`) and in `authed` (all table reads), through `TermsLogic.isTermsRequired(code, body)`. Test: `ProfileTextTest.termsRequiredIsRecognisedOnEveryFailedAnswerShape` (403, 400, 409, plain and wrapped bodies; never on 2xx or another code), `markNeededOpensTheGate`. "Very next app start": `AppRoot` calls `TermsGate.refresh` on every start; `TermsLogic.stateFor` returns Needed for an account whose `profile_settings` has empty timestamps, an older version, no row, or an unreadable answer (tests `aSignedInAccountWithNoAcceptanceSeesTheGateAtTheNextStart`, `noRowOrAnUnreadableAnswer...`). Limits: the OkHttp call itself is not unit-tested (no mock server dependency; `SessionStore` needs Android); a phone that is offline or whose token expired at start still sees no gate until a call answers (unchanged, documented in TERMS_FINDING.md).

## Not changed

v1.3 scan code, engine, themes and tokens (ThemeContrastTest untouched), Sort sheet, Filter content (one switch added), image hosts, manifest and permissions, server calls (one select gains `display_order` with automatic fallback), My model numbers (never leave the phone), the terms gate screen and its wording (C28).

## Decisions for the owner

1. Tips section height: open 1.8 rows, collapsed 0.8 row. You asked for about 1 to 1.5; say if the open state must also be 1.5 (drop the first card line, 56 dp).
2. Source chip is three-way (Auto, My model, Shared), default Auto. A two-way toggle would lose "My model where it covers, else Shared".
3. Tips follow the Filter day (Tomorrow, Weekend); Today and All use today else the next day with matches.
4. A match with a quote but no Shared double-chance number cannot be tipped as 1X, X2 or 12 from Shared (never derived). Backend could store the server's double-chance probabilities for all matches.
5. Others in the competition list are A to Z; Comfortable cards are not grouped (they have no day headers).
6. Photo: confirm local-only. Shared photos need the server and moderation work in `PHOTO.md`.
7. Competition flags are emoji (no host). If you want real emblems, that is a new image-host decision.
8. No account-deletion screen exists in the app yet; when it is built it must call `LocalPhotoStore.clear(context)`.

---

# 23 Nov 2026: tournament bet fix, competition filter, Agent tab

Branch `v2/agent-filter-betfix`.

- **Bug (owner report): a bet could not be placed in a tournament.** The Builder's pricing `LaunchedEffect` was keyed on
  `price is Idle`. `reprice()` set `Loading`, which recomposed, cancelled the effect and with it the `price_builder` call still
  in flight; the new effect saw "not Idle" and returned. The slip stayed on "Pricing…" and Place bet stayed disabled. Practice
  had the same path. Fix (`BetFlow`): every price carries the slip it is for (`pricedKey` = legs + tournament); the screen
  keys its effect on legs, tournament, `tournamentsLoaded` and `priceNonce` (bumped whenever a price is thrown away); answers
  for a slip that changed are dropped; a cancelled call resets to Idle. This also fixes a second bug: adding a leg after a price
  arrived kept showing (and placing at) the old slip's price.
- **Filter sheet: Competitions.** Grouped list (European club cups, Domestic leagues, National teams, Other competitions) with
  radio marks, flag and match count for the chosen day; more than one can be chosen, "All competitions" clears. Built from the
  matches already loaded (no network), saved on the phone (`ui_competitions`), applied to the list and the tips. The day chip
  "All leagues" is now "All dates". Logic: `v2/CompetitionFilter.kt`, tests `CompetitionFilterTest`.
- **Agent tab** (bottom bar, between Tournaments and My bets). Chat with Claude using the Anthropic key and model from
  Settings. Tools over the loaded Shared forecast: `list_competitions`, `scan_competition`, `find_match`, `propose_bet`.
  `propose_bet` is checked on the phone (known fixture, not started, pick exists, no contradictory result picks, one match for a
  single-match builder, two or more for multi-match) and shown as a card with "Add to slip"; the server prices it in the
  Builder. Combined chance: product across matches; inside one match exact only for result/double-chance legs, otherwise left
  to the server (no guessed product). Spend is added to the AI monthly budget; over budget the agent refuses. Logic:
  `v2/AgentData.kt` (tests `AgentDataTest`), `v2/AgentFlow.kt`; screen `ui/redesign/AgentScreen.kt`.

Verified: GitHub Actions "Android build" compiles and passes unit tests (BUILD SUCCESSFUL). Not verified: anything on the
phone; a live Claude tool-use round trip; the artifact upload failed because the repository's artifact storage quota is full.

# 23 Nov 2026 (afternoon): tournament feed with Copy bet, euros, pull to refresh, tab order

- **Owner decision (23 Nov), replaces the 15 Nov S2 rule:** members of a tournament see each other's bets in full as soon as
  they are placed, so a bet can be copied before kickoff. Server: `migrations/0007_open_tournament_bets.sql` (only
  `private.bet_visibility` changes; every policy and `get_visible_bets` follow). Backend tests: the checks that encoded the
  leg-by-leg reveal (01: 2 checks, 02: 15, 03: 1, 05: 1) now expect the new rule and are labelled `[0007: ...]`; all 11 files
  pass on local PostgreSQL 16. **Needs the "Deploy database" workflow run once** (reset = no) before others' open bets appear.
- App: Tournaments tab, each tournament card has "Bets in this tournament" (`v2/TournamentFeed.kt`,
  `ui/redesign/TournamentFeedBlock.kt`): member name (from `get_leaderboard`), picks, odds, stake, state; another member's
  open bet has **Copy bet** (open legs replace the slip, the tournament is selected, the Builder opens and the server prices it).
- Placing in a tournament: stake buttons follow the tournament's minimum and balance, the stake field starts at the minimum;
  ODDS_STALE names the match and says why. Known server cause seen today: no odds had been fetched since 18 Nov (see the
  model-job fix f08b73d), so every fixture was refused as ODDS_STALE until the manual full run of 23 Nov 12:55 UTC.
- Money shown in euros (`BetErrors.num`, `Fmt.money`, field labels). Claude API costs stay in US dollars.
- Matches: drag down to refresh (`PullToRefreshBox`). Bottom bar: Matches, My bets, Agent, Tournaments, Stats.

# 6 Dec 2026: edit, delete and leave tournaments (branch v2/tournament-manage)

Owner report: "One K" could not be removed and a just-created "10K" could not be changed. Cause: nothing existed for it. Rules were
frozen at creation by triggers (T2), and no function removed a tournament from a list. Also the Tournaments header said "Create one
to start" whenever the phone had no tournament of its own (v1.3), even with server tournaments listed.

- **Server: `migrations/0009_tournament_manage.sql`** (run the Deploy database workflow after merging).
  - `update_tournament` (creator, open): same arguments and checks as create. Name always; end date only later; every other rule
    (dates, competitions, starting balance, bet types, staking rule, odds limit, prizes) only while no bet exists (cancelled bets
    do not count), else `RULES_LOCKED {field}`. A new starting balance gives every member one `balance_adjustment` ledger row
    (new enum value); the ledger stays append-only. The freeze triggers let changes through only inside this function
    (transaction-local setting `betanalyst.rule_edit`, not reachable from the API).
  - `delete_tournament` (creator): refused with `PENDING_BETS` (any open bet) or `OTHERS_HAVE_BETS` (another member bet).
    Otherwise soft: `deleted_at`, status closed, invite codes revoked, hidden from every list. Bets and ledger rows are kept
    (they are append-only by design, review B-3). The One K case (creator alone, bets settled) works.
  - `leave_tournament` (member, not the creator): refused with `PENDING_BETS` for their own open bet; sets
    `tournament_members.left_at`. Their bets and balance stay in the tournament (still counted by the leaderboard). Joining again
    with a code clears `left_at` (`join_tournament` re-created from 0003 with that and "deleted = INVITE_NOT_FOUND").
  - `list_my_tournaments` hides deleted and left tournaments and adds `has_bets`, `my_pending_bets`, `others_have_bets`.
  - Tests: `tests/12_tournament_manage.sql` (31 checks); all 12 files pass on local PostgreSQL 16, with each migration applied
    in its own transaction as the deploy script does.
- **App:** each tournament card has Edit and Delete (creator) or Leave (member) under the invite code
  (`ui/redesign/TournamentManageBlock.kt`). Delete and Leave ask first and say the consequence, or why it is blocked. Edit opens
  the create steps prefilled (`CreateTournamentScreen(editing = ...)`, route `tournament/edit/{id}`); once bets exist it shows only
  the first step with the start date fixed and saves from there. Logic: `v2/TournamentManage.kt` (tests `TournamentManageTest`).
  The header subtitle now counts server tournaments.
- Not done: a left member can still call place_bet through the API (the app no longer lists the tournament); member_count still
  counts members who left.

# 6 Dec 2026: UI/UX upgrade (branch v2/ui-polish, app only)

Problems found, most valuable first, and what changed:
1. A tournament card did not say which competitions or rules it has (all behind "Details"). Now `TournamentGlanceBlock`
   (`ui/redesign/TournamentGlanceBlock.kt`) shows the rules as tiles (dates, start balance, bet types, odds limit, stake rule)
   and the competitions as flagged chips, grouped in Matches-list order, 6 shown, "+N more" expands. Data: one read of
   `tournament_competitions` with the embedded competition name (`v2/TournamentGlance.kt`, members-only by RLS); no model
   change. The balance moved out of Details to the top of the card.
2. Create tournament: competitions were a cloud of chips under "Choose one by one". Now `CompetitionPicker`: always visible,
   one block per group (European club cups, Domestic leagues, National teams, Other), "n of m chosen", Select all / Clear per
   group, full-width 48 dp rows with flag, name and a check box; the chosen rows are tinted. Presets (All, Clubs, National
   teams) stay above.
3. Bet status was plain grey text. `StatusPill` (Won filled accent, Lost, Void, Open/Locked tinted) on My bets and the tournament
   feed, and on each settled leg in My bets. Always the word plus the colour.
4. Builder: a refusal (e.g. the server's reason a bet cannot be placed) now sits in a bordered box in semi-bold, so it reads as
   the reason, not a hint; combined odds are larger.
Left for later: a shared type scale token set (sizes are still per screen), empty-state illustrations, Agent chat bubbles with
markdown, and a compact mode for long tournament feeds. Not touched: the Tournaments header subtitle and tournament
edit/delete/leave (AGENT 1, branch v2/tournament-manage).
Tests: `TournamentGlanceTest` (parse, order, chips folding, group select, rule facts).
