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
