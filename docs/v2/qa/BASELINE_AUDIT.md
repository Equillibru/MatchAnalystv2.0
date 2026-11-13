# Bet Analyst v1.3 — baseline security audit

QA and Security agent, phase 0, 13 Nov 2026. Reviewed commit `f9354bf` (v1.3 baseline, versionCode 4).

Method: read-through of the files named below, plus a scripted secret scan (section 7). Nothing was
run on a device and no APK was built or inspected, so everything about runtime behaviour is a reading
of the source, not an observation. Paths are relative to `app/src/main/java/com/rk/betanalyst/`
unless they start with `app/`, `gradle/` or the repository root.

Severity is for the app as it exists today: one user, one phone, the user's own provider keys.
"v2" says whether the approved v2 design removes the finding or it has to be fixed by someone.

## 1. Summary

No high-severity finding in v1.3. No secret was found in the repository or its history.

| # | Finding | Severity | v2 |
|---|---|---|---|
| F1 | Claude research output can move model numbers outside the ±0.05 cap through "missing players" and "coach change" fields, which have no source check | Medium | Must be fixed (design rule for the match analyst, phase 4) |
| F2 | Key store falls back to plain SharedPreferences silently when encryption cannot be set up | Medium | Removed (no provider keys in the app); the same pattern must not be reused for the session token |
| F3 | The Odds API key travels in the URL query string | Low | Removed from the app; carries over to the server (log hygiene) |
| F4 | Diagnostics report prints the last 4 characters of every key and is copied to the clipboard | Low | Removed with the keys; keep the rule "no part of a secret in any report" |
| F5 | Web-derived and provider text is written to logcat | Low | Must be fixed (logging rule for app and server) |
| F6 | Keys held in `rememberSaveable` state on the Settings screen | Low | Removed |
| F7 | The spending cap on Claude is a client-side estimate the user can reset | Low | Must be fixed server-side (PRD: 8 euro cap) |
| F8 | Release build type is unminified and signed with the debug key | Low today, Medium for v2 | Must be fixed before friends install v2 (phase 1) |
| F9 | Notification text shows picks and stake on the lock screen | Low | Removed (PRD: no push notifications); revisit if notifications return |
| F10 | `okhttp logging-interceptor` is a dependency but unused | Low | Must be fixed (remove it, phase 1) |
| F11 | Dependency versions: one alpha security library, version catalog does not match the handoff | Low, unverified | Must be checked by the automated build (phase 0/1) |
| F12 | Source links from research open in the browser with no confirmation | Low | Carries over; keep the http(s)-only filter |

Things checked and found sound: backups are off; no cleartext endpoint; default certificate checking
with no overrides; no key written to logs, notifications or the database cache; the free-text
instruction parser cannot change a probability.

## 2. Provider keys: storage and use

Storage
- `data/EncryptedSettingsStore.kt:25-35` — the four keys (Anthropic, football-data.org, API-Football,
  The Odds API) are stored in `EncryptedSharedPreferences` (file `betanalyst_secure_prefs`,
  AES256-SIV keys, AES256-GCM values, master key in the Android keystore). Key names at lines 113-116.
- **F2 (medium).** `data/EncryptedSettingsStore.kt:36-39` — if creating the encrypted store throws,
  the class uses plain `SharedPreferences` (`betanalyst_prefs`, line 112) instead. The flag
  `usingFallback` (line 19) is set but nothing else in the app reads it (searched all of `app/src`),
  so the user is never told their keys are stored unencrypted. The file is still private to the app
  and excluded from backup (section 4), so exposure needs a rooted phone or a debuggable build.
  v2: provider keys leave the app, so this instance goes away. The pattern must not be copied for
  the v2 sign-in session: fail closed (sign the user out) rather than fall back to plain storage.
- `ai/AiSettings.kt:19-20` — plain SharedPreferences `ai_settings`. Holds only research switches,
  limits and the spend estimate (lines 72-76). No secret.
- `ai/ClaudeAnalyst.kt:56-57, 612` — plain SharedPreferences `ai_research_cache` holds research
  results for 6 hours. Public news text, no secret.
- `data/remote/Http.kt:48-100` and `data/Entities.kt:105-109` — the response cache (`api_cache`
  table). Cache keys are built from path and parameters without the provider key:
  `ApiFootballClient.kt:81`, `FootballDataOrgClient.kt:34`, and the fixed strings in
  `OddsApiClient.kt:101, 185, 218, 372, 482`. No key is written to the database.

Use
- API-Football: header `x-apisports-key`, `data/remote/ApiFootballClient.kt:113`.
- football-data.org: header `X-Auth-Token`, `data/remote/FootballDataOrgClient.kt:66`.
- Claude API: header `x-api-key`, `ai/ClaudeAnalyst.kt:428` and `:480`.
- **F3 (low).** The Odds API: query parameter `apiKey`, `data/remote/OddsApiClient.kt:64`. This is
  how that provider's API is called, but a key in a URL is more likely to end up in a proxy log, an
  exception message or a crash report than a header. In v1.3 the URL is not logged: the only place
  it could surface is `OddsApiClient.kt:74`, which puts `e.message` of a network exception into a
  user-visible error. Whether any OkHttp exception message contains the full URL was not tested
  (unverified; typical messages name the host only). v2: the call moves to the server; the same
  care applies to server function logs (threat model T10).
- **F6 (low).** `ui/settings/SettingsViewModel.kt:51-57` loads the keys into screen state and
  `ui/settings/SettingsScreen.kt:76-79` holds them in `rememberSaveable`, which Android writes into
  the activity's saved-state bundle. The fields are masked by default (`SettingsScreen.kt:209`).
  Removed by v2.

## 3. Can keys or personal data reach logs, notifications, diagnostics or backups?

Logs (`android.util.Log`; every call site listed by `grep -rn 'Log\.'`)
- No call logs a key, a request header or a request URL. Checked each site in `ai/ClaudeAnalyst.kt`,
  `work/*.kt`, `core/AppContainer.kt`.
- **F5 (low).** Untrusted or provider-supplied text is logged:
  `ai/ClaudeAnalyst.kt:196` (first 300 characters of Claude's research answer, which is derived from
  web pages), `ai/ClaudeAnalyst.kt:437` and `:490` (API error text; falls back to the first 300
  characters of the raw body at `:528-535`), `work/SettlementWorker.kt:352` (provider error message).
  On current Android other apps cannot read this app's logcat, so the practical risk is a bug report
  or an `adb logcat` paste shared with someone. v2 rule: log identifiers and status codes, not
  provider bodies or model output; applies to server functions too.
- **F10 (low).** `app/build.gradle.kts:53` ships `okhttp logging-interceptor`. No source file uses
  `HttpLoggingInterceptor` (searched), so nothing is logged today, but if someone wires it in at
  BODY or HEADERS level it logs keys and, in v2, the session token. Remove the dependency.

Notifications
- **F9 (low).** `work/Notifications.kt:53-65` and `:114-131` put match names, picks, odds and the
  suggested stake in the notification text. No key. No lock-screen visibility is set, so the
  phone's own setting decides what shows when locked. The intent is immutable (`:107`).

Diagnostics report
- **F4 (low).** `work/ScanDiagnostics.kt:41` prints the last 4 characters of each key that is set.
  `ui/settings/DiagnosticsReport.kt:109` copies the whole report to the clipboard, and the v1.3
  handoff shows these reports are pasted to agents. Four characters do not let anyone use a key, but
  it is a habit worth ending. The report also carries the tournament name and balance
  (`ScanDiagnostics.kt:65`); no other personal data. `ui/common/Components.kt:324` is a second
  copy-to-clipboard button (full text of a pick); no key reaches it.
- No key or key fragment is in any other diagnostics line (read `ScanDiagnostics.kt:35-175`).

Backups
- `app/src/main/AndroidManifest.xml:9` sets `android:allowBackup="false"`. There is no
  `dataExtractionRules` or `fullBackupContent` attribute and no `res/xml` folder. On Android 12 and
  later, `allowBackup="false"` stops cloud backup but device-to-device transfer can still copy app
  data unless `dataExtractionRules` excludes it (unverified here: this is from Android's
  documentation as I recall it, not re-read today). The encrypted prefs would not decrypt on a new
  phone anyway (the code comment at `EncryptedSettingsStore.kt:43` anticipates this); the plain
  fallback file and the database would transfer. Low. v2: add explicit `dataExtractionRules` that
  exclude the session store.
- `app/schemas/.../1.json` is the Room schema only; no data.

Other manifest points
- Permissions are `INTERNET` and `POST_NOTIFICATIONS` only (`AndroidManifest.xml:4-5`).
- One exported component, the launcher activity (`:15-23`), with no deep-link filter. v2 adds invite
  and shared-bet links, which will need a deep-link filter: see threat model T7.

## 4. Network security

- All four endpoints are `https://` constants: `ai/ClaudeAnalyst.kt:605`, and the `BASE_URL` values
  documented at `ApiFootballClient.kt:27`, `FootballDataOrgClient.kt:16` and used at
  `OddsApiClient.kt:62`. The only `http://` string in the app source is a prefix stripped when
  comparing URLs (`ai/ResearchParser.kt:174`).
- No `networkSecurityConfig` and no `usesCleartextTraffic` attribute in the manifest. With
  `targetSdk = 34` (`app/build.gradle.kts:15`) the platform default is to refuse cleartext.
- `data/remote/Http.kt:23-31` and `ai/ClaudeAnalyst.kt:81-86` build plain `OkHttpClient`s: timeouts
  only. No custom `TrustManager`, `HostnameVerifier`, `sslSocketFactory` or `CertificatePinner`
  anywhere (searched). So certificate checking is the platform default: correct, with no pinning.
  Pinning is not recommended for v2 either (it breaks when the backend rotates certificates and the
  app has no forced-update path).
- A user-installed CA is not trusted by default for apps targeting API 24+, so a person cannot read
  the traffic with a simple proxy unless they repackage the app.

## 5. Untrusted text from the web and from Claude

Two Claude calls exist: **research** (web search, returns JSON that feeds the engine) and **review**
(free text shown to the user).

What limits the research output
- Probability nudges: key must be one the engine offered (`ai/ResearchParser.kt:131`), each delta is
  clamped to ±0.05 (`:137`), needs a reason (`:133`) and a source URL that Claude actually retrieved
  (`:134-135`). In the engine the delta is multiplied by confidence and learned trust and clamped
  again (`engine/NewsAdjuster.kt:85, 99`), and the 1X2 triplet cannot move more than 0.05 in total
  (`NewsAdjuster.kt:61-81`).
- Text fields are length-limited (`ResearchParser.kt:146-147, 179-181`), sources must start with
  `http` (`:149`).

Where it is weaker than it looks
- **F1 (medium).** Three fields from the same JSON reach the engine without the source check and
  outside the ±0.05 cap:
  - `missingPlayers` — any strings, up to 15 per team (`ResearchParser.kt:178-179`). They are merged
    with provider data (`engine/MatchContext.kt:31-44`, `engine/MatchAnalyser.kt:86-89`) and three
    or more names multiply that team's expected goals by 0.94 (`engine/GoalModel.kt:33, 84-85`) and
    set the `MISSING_KEY_PLAYERS` flag (`MatchAnalyser.kt:158`). That shifts every market read from
    the score matrix, by more than a 0.05 nudge on some lines.
  - `coachAppointed` — any past date (`ResearchParser.kt:182, 187-192`). A date within 14 days
    (`engine/EngineFlags.kt:43`) excludes the match outright (`MatchAnalyser.kt:135-141`).
  - `motivation` — free text matched against keyword lists to set flags
    (`engine/MatchContext.kt:62-99`). Flags and wording only; the code comment says no numeric
    effect (`:66`) and I found none.
  - `confidence` is chosen by the model (`ResearchParser.kt:145`); a page that injects instructions
    can ask for 1.0. It only scales within the cap.
  - The "source was retrieved" check (`ResearchParser.kt:135`) does not defend against a hostile
    page: the hostile page is itself a retrieved source.
  - When the engine offers no candidates the key whitelist is skipped
    (`ResearchParser.kt:131`, `candidateSet.isNotEmpty() &&`), so any well-formed key is accepted.
    The prompt tells the model not to return adjustments in that case (`ClaudeAnalyst.kt:269`), but
    the parser does not enforce it.
  In v1.3 the effect is on one user's own virtual picks, hence medium. In v2 one analysis is served
  to every user and can sit behind payout odds for model-priced legs, so the same weakness matters
  more. The PRD already contains the fix in principle (the analyst's adjustment is a shadow forecast
  that does not change shown probabilities until it has beaten the base model). The implementation
  must make that true for every field, not only the nudges: threat model T12.
- Second-order injection into the review: research text is fed into the review prompt as
  `researchedNews` (`ai/ClaudeAnalyst.kt:552`). The review returns free text only
  (`ClaudeAnalyst.kt:495-514`), stored as `aiReview` (`work/DefaultScanRunner.kt:313-314`); it
  cannot change a number. A hostile page could at worst change what the written review says. Low.
- The user's free-text instruction goes into both prompts (`ClaudeAnalyst.kt:267`, 500 characters;
  `:545`, 1000 characters) and the review prompt says to follow it where it does not conflict with
  the rules (`:657`). In v1.3 the user can only mislead their own review. In v2 the equivalent is
  the 500-character assistant note (P1): threat model T13.
- `engine/DefaultInstructionParser.kt` is rule-based with no network. Input is reduced to
  `[a-z0-9/.:-]` (`:32, 61-65`), and it can only choose competitions, a date window capped at 14
  days (`:30`) and which sections to build. It cannot change a probability. Sound.
- **F12 (low).** Source links: `ui/suggestions/Explain.kt:43-45` accepts only `http://` or
  `https://` URLs and `:119-124` opens them in the browser on tap, showing the real host. A hostile
  page can get its own link shown as a "source". Keep the scheme filter in v2; consider showing
  links only from the server-side analysis record.
- **F7 (low).** The Claude budget is an estimate kept on the phone (`ai/AiSettings.kt:49-66`) with a
  reset button (`:59-63`) and a user-set limit (`:44-46`). Fine when the user pays their own bill;
  in v2 the cap protects the owner's money and must be enforced on the server: threat model T14.

## 6. Build and dependencies

- **F8.** `app/build.gradle.kts:20-23`: the `release` build type has `isMinifyEnabled = false` and
  is signed with the debug signing config. Low for one user building on their own PC. For v2 the
  automated build will produce the APK friends install: it needs its own signing key held as a
  repository secret (a debug key generated on a build runner changes every run, which blocks
  updates in place; a debug key committed to the repository lets anyone sign an "update"). Minifying
  is optional; it is not a security control.
- **F11 (low, unverified).** `gradle/libs.versions.toml`, read only; I had no access to Maven or
  Google's repository, so none of these was checked against a release list or an advisory database.
  - Line 15: `securityCrypto = "1.1.0-alpha06"` — an alpha release holding the keys. Search results
    seen today (titles only, release notes not read) say Google has since deprecated
    `EncryptedSharedPreferences`. Unverified. v2 removes the provider keys; pick the session-token
    store deliberately in phase 1.
  - Line 12: `okhttp = "4.12.0"` — the last 4.x line as far as I know; no known advisory to my
    knowledge. Unverified.
  - Lines 5-9, 11, 13-14: AndroidX and kotlinx libraries dated around September 2024 with
    `composeBom = "2024.09.03"`, about two years old. Unverified whether any carries an advisory.
  - Lines 2-4 and 10: `agp = "9.1.1"`, `kotlin = "2.2.10"`, `ksp = "2.3.2"`, `room = "2.8.5"` are
    much newer than the rest, and `gradle/wrapper/gradle-wrapper.properties` asks for Gradle 9.3.1.
    This does not match `HANDOFF.md` ("AGP 8.5.2 → 8.13.2") or the comment in
    `tools/jvm-check/run.sh` ("project uses 2.0.20"). Not a vulnerability; it means nobody has
    evidence that this exact catalog builds. The phase 0 automated build settles it.
  - `settings.gradle.kts` uses only `google()`, `mavenCentral()` and the Gradle plugin portal. Good.
  - `gradle/wrapper/gradle-wrapper.jar` is a committed binary. Normal for Gradle; the workflow
    should validate it (test plan, phase 0).
- `compileSdk`/`targetSdk` 34, `minSdk` 26 (`app/build.gradle.kts:11-15`). A public store release
  would need a newer target; not a phase 0 concern.

## 7. Secret scan

Method (script kept at `/tmp/qa-scratch/scan.sh`, not committed; commands reproduced here).
No dedicated scanner was available (`gitleaks` is not on PyPI; none installed), so this is a
pattern scan with `git grep`/`grep -E` over (a) every tracked file in the working tree, including
the JSON assets and all notes, and (b) every blob reachable from every commit (`git rev-list --all`:
6 commits at the time, which includes other agents' branches present in the shared object store).

1. Known key formats: Anthropic (`sk-ant-…`), generic `sk-` + 32 or more characters, AWS (`AKIA…`),
   Google (`AIza…`), GitHub tokens (`ghp_`, `github_pat_` and relatives), Slack, PEM private-key
   headers, JWTs (`eyJ….eyJ…`, which is also the shape of Supabase keys), Supabase `sbp_` and
   `sb_secret_`. **Result: 0 matches in the working tree, 0 in history.**
2. Assignments of a 16+ character literal to anything named key, token, secret, password,
   `x-apisports-key`, `X-Auth-Token` or `authorization`. **Result: 0 matches.**
3. Bare 32-character hex strings (the shape of API-Football, The Odds API and football-data.org
   keys). 18 matches, all looked at and all benign: Odds API **event ids** in test fixtures
   (`app/src/test/java/com/rk/betanalyst/data/remote/OddsApiParsingTest.kt:24, 35, 68, 72, 87, 98`),
   the Room schema identity hash (`app/schemas/com.rk.betanalyst.data.AppDatabase/1.json:5, 555`),
   and JDK download ids (`gradle/gradle-daemon-jvm.properties:2-11`).
4. Any 40+ character token outside the model assets: only paths, URLs and separator lines.
5. Model assets (`app/src/main/assets/ml/*.json`, `app/src/test/resources/GoldenVectors.json`):
   parsed as JSON; long strings are number arrays and team names.
6. Files that should never be tracked (`local.properties`, keystores, `.env`,
   `google-services.json`, `.pem`, `.p12`): none tracked. `.gitignore` covers `local.properties`
   and build output but not keystores or `.env`; add those before phase 1.
7. Email addresses in tracked files: none. Pasted diagnostics lines with key endings: none (the
   only hit is the code that prints them, F4).

**Result: no secret found.** Limits: a pattern scan cannot recognise a key with no distinctive
shape that is not 32 hex characters and not next to a tell-tale name; and it covers this repository
only, not the owner's Claude doc, chat history or the phone.

## 8. What v2 must carry forward

1. No part of a secret in any report, log or error message (F3, F4, F5, F10).
2. Fail closed when secure storage is unavailable (F2).
3. Everything the match analyst returns is untrusted: validate every field, cap every effect, and
   keep it out of shown probabilities until the shadow forecast earns it (F1).
4. Spending caps live on the server (F7).
5. A real signing key, held as a repository secret, from the first APK a friend installs (F8).
