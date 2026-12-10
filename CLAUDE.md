# CLAUDE.md: Daak (formerly "BD Dialer Pro") (android-dialer)

> **Brand vs identity:** the user-facing name is **Daak** (`app_name`). The package / `applicationId` `com.bdlookup.dialer`, Kotlin packages, preference files (`bd_dialer_*`), the database name and notification channel IDs keep their old names **on purpose** — renaming any of them breaks in-place updates, the default-dialer role or user data. Never rename them.

Offline-first native Android **dialer + Bangladesh caller ID**. It is the default phone app (`ROLE_DIALER`), the call-screening app (`ROLE_CALL_SCREENING`) and owns ringing (`IN_CALL_SERVICE_RINGING=true`).
Kotlin · Jetpack Compose (Material 3) · SQLite (`SQLiteOpenHelper`) · OkHttp · kotlinx-serialization.
`compileSdk`/`targetSdk` **36**, `minSdk` **26** (Android 8.0). Package `com.bdlookup.dialer`.

For current progress and the next-phase plan, see **`PHASE2_HANDOFF.md`**.

## Build & test
```
./gradlew testDebugUnitTest lint assembleRelease   # the gate: must be green, 0 lint errors
./gradlew testDebugUnitTest --tests "*SomeTest*"   # single suite
./gradlew compileDebugKotlin                       # fast compile check
```
- Unit tests are JVM + **Robolectric** (`@Config(sdk = [35])`) + Compose UI test + OkHttp **MockWebServer**. There are no instrumented tests.
- **Screenshot tests:** Roborazzi (library only, no Gradle plugin) in `Phase2cScreenshotTest`; goldens in `app/src/test/screenshots` (every main screen × Midnight / Paper / Midnight 200% font). `testDebugUnitTest` verifies against them by default. After an intended UI change, re-record and **look at the new PNGs** before keeping them:
  `./gradlew testDebugUnitTest --tests "*Phase2cScreenshotTest*" -Proborazzi.record=true`
  Keep them deterministic: use `LocalClock` for "now" in UI, fixed data, reduce-motion on.
- Lint: `NewApi` is **fatal**. Never suppress it; add a compat helper instead (e.g. `telecom/CallCompat.kt`).
- Release builds use R8 minify + shrink. Keep `app/proguard-rules.pro` serialization rules intact; any new `@Serializable` class under `com.bdlookup.dialer` is already kept.
- Signing: one release key for every build place. Gradle takes it from the `BD_RELEASE_STORE_FILE` / `_STORE_PASSWORD` / `_KEY_ALIAS` / `_KEY_PASSWORD` env vars (GitHub secrets), else from `~/.daak-keys/signing.properties` (laptop, made once by `tools/setup-release-signing.ps1`). Neither = unsigned APK (normal in cloud sessions). Never commit keys or `signing.properties`.
- Versioning: `versionCode` = minutes since 2025-01-01 UTC, `versionName` = `yyyy.MM.dd-HHmm[-branch|-laptop|-local]` (Asia/Dhaka). Same formula on the laptop and in CI, so a newer APK always installs over an older one. Don't hard-code versions.
- Laptop signed APK: `powershell -ExecutionPolicy Bypass -File tools\build-release.ps1 [-Install] [-WithChecks]` → `dist/Daak-<version>-laptop.apk`.
- CI (`.github/workflows/`): `android-release.yml` builds a signed APK on every push (any branch) and on "Run workflow"; `main` → GitHub Release `v<version>` (Latest, newest 10 kept), other branches → pre-release `test-build` (replaced each time). `android.yml` runs `testDebugUnitTest lint` on PRs and pushes to `main`. CI gets live-lookup values only from the optional `BD_UPSTREAM_*` secrets, and only while the repo is private.

## Git workflow: laptop + phone without conflicts
Repo: `github.com/canvahme-cell/DaaK` (**public**: code, Releases and APKs are visible to anyone; never commit secrets, real numbers or personal data). CI bakes the `BD_UPSTREAM_*` live-lookup secrets into the APK only while the repo is private, so GitHub-built APKs have live lookup OFF while public; laptop builds always have it. Work happens in two places: the Windows laptop (Claude Code desktop) and the Claude mobile app (cloud sessions, Linux). **GitHub `main` is the single source of truth.**
1. **Start of every task:** `git fetch origin` and bring your branch up to date (`git pull --rebase origin main` on the laptop) before editing. Never start from a stale tree.
2. **Cloud / mobile sessions:** work on your own branch, never commit straight to `main`. Commit in small logical steps, push the branch (that alone builds a test APK), and open a PR into `main` when the task is done. Merge only when the user asks.
3. **Laptop:** small fixes may go to `main` after `git pull --rebase`; anything bigger goes on a branch + PR, like the cloud.
4. **End of every laptop task:** commit and `git push`, so the phone sees the work. Uncommitted laptop changes are invisible to the cloud and are the #1 source of conflicts.
5. Never force-push `main`, never rewrite pushed history, never commit secrets (`local.properties`, `*.jks`, `signing.properties`).
6. On a merge/rebase conflict: keep both sides' intent, run the gate, then continue. Never silently drop the other side's work. Screenshot goldens (`app/src/test/screenshots`) conflict as binaries: re-record them after resolving the code.
7. Line endings are fixed by `.gitattributes`; don't reformat whole files.

## Cloud sessions (Claude mobile app / claude.ai/code)
- A SessionStart hook (`.claude/hooks/session-start.sh`) installs JDK 17 + the Android SDK in the background. Log: `/tmp/android-setup.log`. Ready marker: `~/.android-sdk/.ready` (`.failed` on error).
- Before Gradle: `export ANDROID_HOME=$HOME/.android-sdk; for i in $(seq 90); do [ -f $ANDROID_HOME/.ready ] && break; [ -f $ANDROID_HOME/.failed ] && break; sleep 5; done`. If neither marker appears and nothing is running, run `bash tools/cloud/setup-android-sdk.sh` yourself.
- If setup failed because `dl.google.com` is blocked, tell the user (in simple words) to add `dl.google.com` to the cloud environment's **Allowed domains**, and meanwhile push and let GitHub Actions build and test.
- The VM is small (4 vCPU / 16 GB): prefer `./gradlew --no-daemon compileDebugKotlin` and targeted `--tests`; the full gate runs in CI on the PR.
- Check CI from the cloud with REST (GraphQL `gh pr` is blocked): `gh api "repos/canvahme-cell/DaaK/actions/runs?branch=<branch>&per_page=3" --jq '.workflow_runs[] | [.name,.status,.conclusion,.html_url] | @tsv'`. Rebuild without a code change: `gh workflow run android-release.yml --ref <branch>` (if refused, ask the user to press "Run workflow" on GitHub).
- When the APK is ready, give the user the download link: `https://github.com/canvahme-cell/DaaK/releases` (`test-build` for branches, Latest for `main`).
- Device used for verification: Vivo V2424, Android 16, adb id `10AEBF199300174`. adb lives in `%LOCALAPPDATA%\Android\Sdk\platform-tools`.

## Architecture (package map)
```
domain/      Pure Kotlin, no Android deps. Unit-test everything here.
  BdOperator.kt         Number normalisation (canonicalKey, normalizeBdNumber, MNP resolve), PrefixRules, TrustLevel
  CallerModels.kt       Models (PII-masking toString!), RecentsGrouping, SimLabels, SimAccountOption
  ContactIndex.kt       A–Z + Bengali অ–হ buckets      HybridContactSearch.kt  contact/T9/digit/phonetic scoring
  LookupOutcome.kt      Found/Unverified/NotFound/Offline/Disabled/Invalid
  ScreeningDecider.kt   Ordered incoming-call screening rules (pure, lazy lookups)
  Phase2bRules.kt       OperatorRouting, UnreturnedCalls, QuietHoursPolicy, RepeatCallerTracker, SpamAction, BanglaPhonetic
  Pii.kt                maskNumber / maskName
usecase/     PlaceCallUseCase (SIM decision: pin → on-net → last-used → ask), BackupUseCase
data/
  local/     DialerDatabaseHelper (v2), LocalCacheDataSource (cache TTL 30 d, cap 5000, CUSTOM_TAG protected),
             DialerPreferences (all settings as StateFlows), DeviceContactsAndLogsDataSource, DeviceDataObserver
  remote/    UpstreamLookupDataSource (LiveLookupSource impl; cancellable OkHttp race, token cache), UpstreamConfig
  repository/DefaultCallerLookupRepository (CallerLookupRepository impl; shared in-flight incoming lookups in appScope)
  backup/    ShieldBackupCodec (optional PBKDF2 + AES-256-GCM, strict validation)
  crypto/    TargetCrypto (upstream protocol)
telecom/     DialerInCallService (owns calls, ringing, notifications, proximity), CallManager (main-thread-confined
             call state), IncomingCallScreeningService, InCallActivity (+ SwipeAnswerControl), CallNotificationHelper,
             InCallRingtoneController (DND, call-waiting tone), ProximityScreenController, ForegroundAppDetector,
             CallReminderReceiver (+ BOOT_COMPLETED), NetworkConnectivityObserver, CallCompat, OncePerKey
ui/
  dialer/    DialerViewModel (state + delegation), DialerActions/DefaultDialerActions/NoOpDialerActions, DialerHost,
             DialerTabStates (per-tab @Immutable slices + DialerSettingsState), DialerAppScreen (route + scaffold + tabs),
             ContactsTabContent, NumberHistorySheet, PostCallAndSimDialogs, ContactEditorSheet,
             ShieldSettingsSections, ShieldDialogs (Setup Health, backup/consent dialogs), Phase2bComponents
  components/ContactAvatar (byte-sized LruCache, single-read photo decode)
  theme/     Color (Midnight/Paper), Theme (BdPalette + Dynamic Color), Type (M3 type scale + BdShapes)
BDDialerApp.kt  AppContainer (manual DI) + appScope + StrictMode in debug
MainActivity.kt DialerHost implementation, permission / SAF launchers
```

## Conventions (follow these)
- **UI wiring:** screens receive a state *slice* (`KeypadUiState`, `RecentsUiState` …) and call `DialerActions`. Add a new action to the interface + `DefaultDialerActions` + `NoOpDialerActions`. Never thread individual lambdas through `DialerAppScaffold`.
- **Business rules go in `domain/` or `usecase/` as pure functions** with unit tests. The ViewModel only orchestrates.
- **Numbers:** compare with `BdOperator.canonicalKey()` (national `01XXXXXXXXX` for BD, digits otherwise). Never compare raw strings. Prefixes go through `normalizePrefix` (≥4 digits).
- **Text:** use `MaterialTheme.typography.*` roles (no ad-hoc `fontSize` on `Text`), nothing below 11 sp, colours from `LocalBdPalette.current` (`onPrimary` on primary backgrounds), touch targets ≥48 dp. English-only UI strings.
- **State that must survive rotation / process death:** `rememberSaveable` or `SavedStateHandle`.
- **Coroutines:** never `catch (Throwable)` without rethrowing `CancellationException`. ViewModel launches use `errorHandler`. Long-lived work goes in `BDDialerApp.appScope`.
- **Threading:** `CallManager` state is main-thread confined (use its `onMain`). Disk and ContentProvider work runs on `Dispatchers.IO`.
- **Preferences:** add a `StateFlow` + setter in `DialerPreferences` (KTX `prefs.edit { }`), then expose it via `DialerSettingsState` (the `combine` in `DialerViewModel.settings`).
- **Logging:** never log numbers or names. Domain models already mask PII in `toString()`; keep it that way for new models.
- **Tests:** every new rule gets a JVM test; DB / Android behaviour gets a Robolectric test; gestures get a Compose UI test.

## Privacy & telecom constraints (non-negotiable)
- **Only INCOMING calls** are screened or looked up online. Outgoing numbers never leave the device; outgoing calls use local `getInstantMatch` only.
- **Saved contacts are never auto-blocked** by prefix rules or spam rules; only an explicit `blocked_numbers` entry blocks a contact.
- The user's **CUSTOM_TAG always wins** over live results (a refresh only updates the operator / MNP on the tag row).
- **Pre-sync** (bulk lookups of call-log numbers) is OFF by default and needs the consent dialog.
- Private notes are **hidden on the lock screen** (the locked note editor is append-only with Undo). No keyguard-dismiss requests during calls.
- **Backups:** `allowBackup=false` + exclusion rules. The in-app Shield export is optionally encrypted.
- **Secrets:** upstream URL / salt / AES password / proxy list come from **`local.properties`** (`bd.upstream.*`) via `BuildConfig`. Never put them in source. A self-hosted backend broker replaces this in Phase 3.
- **Ringing is owned by the app:** honour `onSilenceRinger`, system DND (`matchesCallFilter` on API 33+), Quiet Hours / VIP / repeat-caller rules and spam Silence; play the call-waiting tone for a 2nd call; the proximity lock lives in the service.
- **Notifications:** the ringing notification must never be `setSilent(true)` (it kills the heads-up popup on Vivo / Android 12+). Alert once per call. `CallStyle` needs a full-screen intent, with a plain-notification fallback.
- **SIM routing:** operator-smart routing only under the Smart policy. Pinned SIM is stored by **slot index**. Never override Always SIM 1/2 or a manual keypad chip. SIM matching is exact by alias, never substring.
- **Product limits:** pure dialer (no default-SMS role), **no call recording**, all features free, 100% on-device analytics, Play-compliant designs (optional special access only).
