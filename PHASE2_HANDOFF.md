# BD Dialer Pro: Phase 2 Handoff

**Snapshot date:** 2026-11-26
**State:** Phase 2a ✅, Phase 2b ✅ and Phase 2c (Premium UI) ✅ core delivered — see §5a for what landed and what is still open.
**Read with:** `CLAUDE.md` (permanent architecture, conventions and commands) in this folder.

---

## 1. Verification status (at handoff)

| Check | Result |
|---|---|
| `./gradlew testDebugUnitTest` | ✅ **113 / 113** pass across 11 suites (JVM + Robolectric) |
| `./gradlew lint` | ✅ **0 errors**. 16 warnings, all dependency / AGP "newer version available" plus 1 `UnusedAttribute`. `NewApi` is fatal and clean. |
| `./gradlew assembleRelease` | ✅ R8 minify + shrink, about 1.9 MB unsigned APK. All `@Serializable` serializers confirmed present in the release dex. |
| Device | ✅ The release APK (signed with the local **debug** keystore for testing) is installed on Vivo **V2424 / Android 16** (`adb` id `10AEBF199300174`). Cold start ≈ 0.8 s, no crashes across all tabs. |
| Device-verified | Swipe answer/decline, speaker toggle, proximity screen-off, Recents grouping + "Needs call back" lane, Recents search, contact photos, Latin + Bangla phonetic search ("rang" → রাঙ্গাবালী…, no false match on রিওয়ান), SIM labels, Setup Health, release build / R8 behaviour. |
| ⚠️ **Still needs live-call verification on the phone** | **Quiet Hours** silencing, **VIP** ring-through (including during system DND), **repeat-caller breakthrough** (same number within 3 min), **Spam → Silence** mode, the heads-up alert-once behaviour on lookup updates, and operator-smart routing with two *different*-operator SIMs. Both SIMs in the test phone are Grameenphone (470-01), so on-net routing correctly stays inactive there. |
| Phone setup | Android still reports `USE_FULL_SCREEN_INTENT` as rejected on the test phone. The user must allow it via the Keypad banner / Setup Health ("Allow full-screen call screen"). Usage access **is** granted. |
| Git | `android-dialer/` is **untracked** in the `bd-lookup-app` repository (never committed). CI (`.github/workflows/android.yml`) cannot run until it is committed. `local.properties` is git-ignored and holds the upstream secrets. |

Test suites: `NormalizationAndRulesTest`, `SearchGroupingAndModelsTest`, `ShieldBackupCodecTest`, `TargetCryptoAndOperatorTest`, `RepositoryCustomTagTest` (Robolectric/SQLite), `SwipeAnswerControlTest` (Compose UI), `ScreeningAndCallPolicyTest`, `UpstreamLookupDataSourceTest` (MockWebServer), `DatabaseAndNotificationTest` (Robolectric), `DialerViewModelTest` (Robolectric), `Phase2bFeaturesTest`.

Backups of the source taken before each phase are in `G:\Claude\dIAL\backup\` (`android-dialer-before-changes.tgz`, `android-dialer-before-phase2a.tgz`).

---

## 2. Locked product decisions (do not re-ask)

1. **Distribution:** personal / sideload now, **Play Store in about 6 months**. Everything must stay Play-compliant: optional special access (Usage access), clear disclosures, no hidden data flows.
2. **Backend:** a self-hosted **backend broker comes in Phase 3**, right before Play launch. Phase 2 stays 100% on-device. Upstream secrets live in `local.properties` → `BuildConfig` (still extractable from the APK; acceptable only until Phase 3).
3. **Language:** **English-only UI.** No `values-bn`, no Bangla UI strings. **But** keep and grow **Bangla contact search**: the অ–হ fast-scroll index plus Avro-style phonetic matching (Latin "rahim" finds "রহিম").
4. **Themes:** **Midnight** (AMOLED true black) and **Warm Paper** (day) are the signature themes, plus an optional **Material You / Dynamic Color** toggle (Android 12+).
5. **SIM routing:** operator-smart routing applies **only under the `Smart` SIM policy**. Order: **per-number pinned SIM → on-net operator SIM (MNP-aware) → last-used SIM → ask**. It **never** overrides `Always SIM 1` / `Always SIM 2`, and a manual keypad SIM-chip tap always wins.
6. **Analytics:** **100% on-device**; nothing is ever uploaded.
7. **SMS:** **pure dialer**. Never request the default SMS role.
8. **Call recording:** **out of scope**, permanently.
9. **Monetisation:** **everything free and unlocked**; no Pro tier or paywall.

---

## 3. What Phase 2a delivered (foundation + audit fixes)

| Area | Implementation | Key files |
|---|---|---|
| H-1 Full-screen intent | `canUseFullScreenIntent()` checked on every resume; dismissible Keypad banner ("Fix now"); **Setup Health** card with a score (FSI, battery, notifications, optional usage access) and OEM autostart/pop-up guidance | `ui/dialer/ShieldDialogs.kt` (`SetupHealthCard`, `FullScreenIntentWarning`), `MainActivity.kt` |
| H-2 R8 release | `proguard-rules.pro` keeps the kotlinx-serialization serializers; release verified on device | `app/proguard-rules.pro` |
| H-4 Reloads | `DeviceDataObserver` (ContentObservers on Contacts / Data / CallLog, debounced 800 ms) replaces "reload everything on every resume". Resume only refreshes role / permission / SIM state. | `data/local/DeviceDataObserver.kt`, `DialerViewModel.refreshDeviceData` |
| M-1 Call waiting vs Note | The note editor auto-closes when a call starts ringing (draft kept) | `telecom/InCallActivity.kt` |
| M-2 Double answer | `OncePerKey<Call>` guard: at most one `answer()` per call | `telecom/OncePerKey.kt`, `CallManager.answer()` |
| M-3 Alert once | The first ringing post peeks; later updates for the same call (e.g. lookup result) are silent | `DialerInCallService.refreshCallNotification`, `CallNotificationHelper.buildCallNotification(alreadyAlerted)` |
| M-4 Saved state | `rememberSaveable` for note draft / undo, selected contact (by id), dialogs, editor fields; `SavedStateHandle` keeps the typed number and the tab | various UI files, `DialerViewModel` |
| M-5 Play-safe unlocked mode | `IncomingCallStyle.POPUP_WHEN_UNLOCKED` (needs no Usage access). `ForegroundAppDetector` caches launcher packages (10 min) and uses a 1 h window; Smart mode falls back to the popup without access. | `domain/CallerModels.kt`, `telecom/ForegroundAppDetector.kt`, `DialerInCallService.shouldPresentFullScreen` |
| M-6 Call log | "Load older calls" (pages of 400 via the `limit` query parameter); Recents search queries the **whole** call log | `DeviceContactsAndLogsDataSource.searchCallLog`, `DialerViewModel.loadMoreRecents/searchRecents` |
| M-7/M-11 Architecture | `DialerActions` interface (+ `DefaultDialerActions`, `NoOpDialerActions`), `DialerHost` for Activity-only work, `DialerAppScaffold` down to 5 params, **per-tab immutable state slices**, use cases extracted, `ScreeningDecider` extracted | `ui/dialer/DialerActions.kt`, `ui/dialer/DialerTabStates.kt`, `usecase/*`, `domain/ScreeningDecider.kt` |
| M-8 Design tokens | Midnight / Paper palettes with `onPrimary`, Material You toggle, Material 3 **type scale** (all ~190 `Text` calls use `MaterialTheme.typography`, minimum 11 sp), shape tokens | `ui/theme/Color.kt`, `Theme.kt`, `Type.kt` |
| M-9 Lookup outcomes | Sealed `LookupOutcome { Found, Unverified, NotFound, Offline, Disabled, Invalid }`; the "Identity Unverified" fake name is gone; `UnresolvedLookupCard` renders each outcome distinctly | `domain/LookupOutcome.kt`, `DefaultCallerLookupRepository.lookup`, `DialerAppScreen.kt` |
| M-10 | Unused Navigation3 dependencies removed | `app/build.gradle.kts`, `gradle/libs.versions.toml` |
| Low | `enableOnBackInvokedCallback`, Android 8.0 lock-screen window flags, `UseKtx` / `ObsoleteSdkInt` lint fixes, 5 s **Undo** for a note added while locked, "~15m" reminder labels | manifest, `InCallActivity.kt`, `NumberHistorySheet.kt` |
| Tests + CI | Robolectric, MockWebServer, Compose UI test deps; `.github/workflows/android.yml` (at repo root, `working-directory: android-dialer`) | `app/src/test/**`, `../.github/workflows/android.yml` |

Earlier fixes (Phase 1 and the device-bug round) are still in place: Android 8–11 `Call.Details.getState()` compatibility, DND-aware ringing, `onSilenceRinger`, call-waiting tone, swipe-to-answer, the proximity lock owned by the service, outgoing contact-name matching, single-read contact photos, custom-tag protection plus the MNP carrier on refresh, encrypted Shield backup, backup exclusion rules, PII-masking `toString()`, the exact-alias SIM matching, Bengali অ–হ index.

---

## 4. What Phase 2b delivered (flagship features)

| Feature | Behaviour | Key files |
|---|---|---|
| **Operator-smart SIM routing** | SIM network from MCC/MNC (470-01 GP, -02 Robi, -03 BL, -04 TT, -07 Airtel), with the carrier name as fallback. `PlaceCallUseCase.suggest()` order: pin → on-net (`OperatorRouting.simForDestination`, null when both SIMs are on the same network) → last-used. The destination operator uses the cached live carrier (MNP) when known. Keypad hint "via SIM n • on-net (X)" / "pinned for this number"; Smart auto-selects the keypad SIM chip unless the user tapped one. A Shield switch (enabled only for the Smart policy). | `domain/Phase2bRules.kt` (`OperatorRouting`, `RouteReason`), `usecase/PlaceCallUseCase.kt`, `telecom/CallManager.getSimAccounts`, `DialerViewModel.updateKeypadRoute/callContext/pinSim` |
| **Per-number SIM pin** | "Always call this number from: Auto / SIM 1 / SIM 2" in the number history sheet; stored as canonical number → **slot index** (survives SIM re-insert) | `NumberHistorySheet.kt`, `DialerPreferences.simPins/setSimPin` |
| **Needs call back inbox** | `UnreturnedCalls.compute()`: 7-day window, cleared by any later outgoing call or answered incoming call, by "handled" (✓), or if blocked; shows a count and age. Lane at the top of Recents (All / Missed filters). | `domain/Phase2bRules.kt`, `ui/dialer/Phase2bComponents.kt` (`NeedsCallBackLane`), `DialerPreferences.handledMissed` |
| **Favorites carousel** | Starred contacts on the Keypad while nothing is typed; tap = Smart call | `Phase2bComponents.kt` (`FavoritesCarousel`), `KeypadUiState.favorites` |
| **Quiet Hours & VIP** | `QuietHoursPolicy` (an overnight window wraps midnight). VIPs always ring (also bypassing system DND). Repeat caller within 3 min rings through (`RepeatCallerTracker`, in memory). The call still shows but doesn't ring. Card with M3 `TimePicker`. | `domain/Phase2bRules.kt`, `DialerInCallService.startRingingRespectingDnd`, `Phase2bComponents.kt` (`QuietHoursCard`), `DialerPreferences.quietHours` |
| **Spam action** | `SpamAction { OFF, SILENCE, REJECT }` replaces the old auto-reject boolean (migrated). SILENCE → `CallResponse.setSilenceCall(true)` (API 29+) and the app doesn't ring. Contacts are never affected. | `domain/ScreeningDecider.kt`, `IncomingCallScreeningService.kt`, `ShieldSettingsSections.SpamRulesCard` |
| **Bangla phonetic search** | `BanglaPhonetic`: Avro-like transliteration (inherent vowel, hasanta, nukta ড়/ঢ়/য়), loose Latin key (vowel groups → `a`, aspirates merged, **`ng` kept distinct**), consonant-skeleton fallback for silent inherent vowels ("romjan" finds রমজান). Scored in `HybridContactSearch` via `ContactEntry.phoneticKeys`. | `domain/Phase2bRules.kt`, `domain/CallerModels.kt`, `domain/HybridContactSearch.kt` |
| Shared UI | `SegmentedChoice<T>` (48 dp targets, radio semantics) | `Phase2bComponents.kt` |

New preference keys: `operator_routing_enabled`, `sim_pins_json`, `handled_missed_json`, `quiet_hours_enabled/start_min/end_min`, `vip_numbers_json`, `repeat_caller_breakthrough`, `spam_action`.

---

## 5. Phase 2c: Premium UI Redesign (NEXT; exact blueprint)

**Goal:** flagship-grade look and feel on top of the existing state slices / `DialerActions`. **No behaviour changes** to telecom, routing, screening or data layers. Keep every existing test green and add screenshot tests.

### 5.1 Ground rules
- Build only on the tokens in `ui/theme/*` (palette + `onPrimary`, `Typography`, `BdShapes`). Add `ui/theme/Motion.kt` (spring specs, durations) and `ui/theme/Spacing.kt` (4 dp grid: 4, 8, 12, 16, 20, 24, 32).
- English-only strings. Move all new **and** touched UI text into `res/values/strings.xml` (`stringResource`).
- Every interactive element must have ≥48 dp touch targets, a content description, TalkBack custom actions for swipe gestures, and work at 200% font scale.
- Respect "reduce motion" (`Settings.Global.ANIMATOR_DURATION_SCALE == 0`): use instant transitions when it's set.

### 5.2 Visual language
- **Midnight:** bg `#000000`, surface `#0B0F14`, surface-2 `#121821`, primary `#5AC8FA`, on-primary `#00253A`. **Paper:** bg `#F7F5F0`, surface `#FFFFFF`, surface-2 `#EEEBE3`, primary `#0A5C8A`, on-primary white. Semantic: success `#2BB673`, danger `#E5484D`, warning `#F5A524`. Operator accents (GP `#00A0E3`, Robi `#E4002B`, BL `#F37021`, Airtel `#ED1C24`, TT `#0C9D58`) **only as auras and chips, never body text**.
- Separation by **tonal surfaces, not 1 dp borders** (remove most `.border(...)` on cards). Cards 20 dp radius, sheets 28 dp, chips 14 dp.
- Frosted glass only on overlays (in-call screen, sheets, floating dialpad): `RenderEffect` blur on Android 12+, solid surface-2 fallback below.
- Typography hierarchy: display (caller name) / title / body / label. Drop ALL-CAPS section headers; use sentence-case `titleSmall` with a subtle overline at most.

### 5.3 Navigation & layout
- **Floating pill bottom bar** (Keypad / Recents / Contacts / Shield) with an animated sliding indicator; respects the gesture-nav inset.
- **Thumb-zone first:** search fields and filter chips move to the lower half on Recents and Contacts; the top app bar becomes a compact title + avatar of the theme toggle.
- **Sheets over pages:** number history, contact details, tag editor, SIM picker and settings sub-pages become `ModalBottomSheet`s with peek states and predictive back.
- Shared-element transition: avatar in list → avatar in sheet → avatar on the in-call screen (Compose `SharedTransitionLayout`).

### 5.4 Screen-by-screen
1. **Keypad**
   - Dialpad in a frosted bottom sheet that **collapses to a pill** while the suggestion list scrolls, and springs back on tap.
   - Large live-formatted number (`017 1504 9481`), operator chip, and the existing route hint shown as a pill under the number.
   - Suggestions as a horizontal card carousel (avatar, name, matched part highlighted, including Bangla phonetic matches); favorites carousel stays when empty.
   - Call button is a wide pill with an embedded SIM toggle (tap = call, long-press = SIM picker).
   - Speed-dial keys show a mini avatar. Keep 0→+ and the double-fire guard.
2. **Recents**
   - Sticky "Needs call back" lane (existing logic) restyled as swipeable cards.
   - Rows: avatar + direction badge, name + "(n)", operator / SIM chips, relative time ("2 h"), trust dot.
   - **Swipe right = call** (green reveal, haptic detent), **swipe left = message / WhatsApp** (configurable), with TalkBack actions for both.
   - Day separators ("Today", "Yesterday", date). Long-press multi-select (block, tag, mark handled).
   - Search + filter chips docked at the bottom above the nav bar.
3. **Contacts**
   - Favorites carousel at the top; list with the A–Z + অ–হ scroller (themed scrub bubble).
   - Filters (account / group / operator) in one "Filter" sheet instead of the chip wall.
   - Contact sheet: full-bleed blurred photo header, display-size name, number rows with operator chip + **SIM pin** control, notes, actions.
4. **Shield & Settings**
   - Dashboard hero ("Protected • N blocked • N identified today"), then grouped tiles opening sub-pages: Spam Shield, Quiet Hours & VIP, SIM Routing, Backups, Appearance, Phone Setup (Setup Health score), About.
   - Settings search.
5. **Incoming call**
   - Full-bleed backdrop: the caller photo blurred and dimmed; for unknown callers an **operator-coloured animated aura** (slow radial gradient pulsing in time with the ring; static when reduce-motion is on).
   - Display-size name, number, operator and SIM chips, trust badge ("Verified contact" / "Possible spam • 35%"), note preview **only when unlocked**.
   - Glass swipe rail (restyle `SwipeAnswerControl`, **keep its gesture logic and tests**); Quick SMS / Remind / Silence above it.
   - Spam variant: red-tinted aura, "Likely spam" headline, decline visually primary.
6. **In-call**
   - Avatar in the top third with a soft pulse ring (no audio capture; purely decorative, tied to call state).
   - 3×2 grid of 64 dp round controls (Mute, Keypad, Audio route sheet [earpiece / speaker / BT devices], Hold, Add / Merge, Note).
   - End call as a wide red pill with ≥56 dp clearance. Second-call floating card (Swap / Merge). Tabular-figure timer.

### 5.5 Motion
- Springs: damping 0.8, stiffness medium-low for sheets and the dialpad; 250–350 ms shared-element transitions.
- Haptics: `CLOCK_TICK` for detents, `CONFIRM` / `LONG_PRESS` for commits.
- Tab change: crossfade + 8 dp vertical slide.

### 5.6 Phase 2c done =
- All screens above implemented in Midnight, Paper and Dynamic Color.
- **Screenshot tests** (Roborazzi, Robolectric-based) for Keypad / Recents / Contacts / Shield / Incoming / In-call in both themes plus 200% font scale.
- `./gradlew testDebugUnitTest lint assembleRelease` green, with 0 lint errors.
- Release APK smoke-tested on device `10AEBF199300174`.

---

## 5a. Phase 2c status (delivered 2026-11-26)

Gate: `./gradlew testDebugUnitTest lint assembleDebug assembleRelease` green — **135/135 tests**, 0 lint errors. Release APK (debug-keystore signed) installed on `10AEBF199300174`; all four tabs + typing verified on device, no crashes in logcat. Backup before 2c: `G:\Claude\dIALackupndroid-dialer-before-phase2c.tgz`.

| Area | Files |
|---|---|
| Tokens: tabular-figure styles (`dialNumber`, `callTimer`, `numberMedium/Small`, `statValue`, `callerName`), `Spacing`, `BdMotion` + `LocalReduceMotion`, glass (`glass()`, `darkGlass()`, RenderEffect blur API 31+ / solid fallback), `surfaceHigh`, `BdCallGreen`/`BdEndRed` | `ui/theme/*` |
| Shared: floating pill nav, `SwipeActionRow` (TalkBack custom actions), `BlurredPhotoBackdrop`, `OperatorAura`, chips | `ui/components/PremiumComponents.kt` |
| Shell: pill nav, tab crossfade+8dp slide, predictive back → Keypad, IME-aware | `DialerAppScreen.kt` |
| Keypad: collapsible frosted dialpad, live formatting (`PhoneFormat`), route pill, suggestion carousel (digit highlight, Bangla badge), speed-dial mini avatars, Call pill with SIM toggle (long-press = SIM picker) | `KeypadTab.kt` |
| Recents: sticky Needs-call-back cards, day separators (`RecentsSections`), swipe right = call / left = WhatsApp or Message (pref `recents_swipe_left_action`), bottom dock | `RecentsTab.kt`, `Phase2bComponents.kt` |
| Contacts: favourites carousel, Filter sheet, ≥11sp A–Z + অ–হ scroller, blurred contact header + per-number SIM pin | `ContactsTabContent.kt` |
| Shield: hero, "Your phone setup X/6" (`SetupHealth`, pref `setup_autostart_confirmed`), grouped sub-pages (`ShieldPage`), settings search (`SettingsIndex`) | `ShieldTab.kt`, `SettingsIndex.kt` |
| Incoming / in-call: blurred photo or operator aura (red for spam), display name, chips, unlocked-only note preview, glass swipe rail (gesture logic unchanged), 3×2 controls, in-window audio-route sheet, End pill, Swap/Merge card, Add call | `telecom/InCallActivity.kt`, `SwipeAnswerControl.kt` |
| History sheet: day-grouped timeline | `NumberHistorySheet.kt` |

**Screenshot tests (added same day):** Roborazzi 1.59.0 `Phase2cScreenshotTest`, 24 goldens in `app/src/test/screenshots` (Keypad empty / typing, Recents, Contacts, Shield, Incoming, Incoming spam, In-call × Midnight / Paper / 200% font). They caught and fixed 200%-font bugs (in-call End button clipped, keypad number hidden, incoming chips cut off). Gate now: **143/143 tests**. Known 200% cosmetic leftovers: nav labels and Shield stat labels ellipsize.

**Still open for 2c:** shared-element avatar transitions; Recents long-press multi-select; full `strings.xml` migration of older screens (new/shell strings are migrated); live-call check of the new incoming/in-call screen on the phone.

## 5b. Daak polish (2026-11-26)
Rebrand to **Daak** (labels only; package id unchanged, verified as an in-place update that kept the DIALER and CALL_SCREENING roles). UI: Call button with the label centred on the whole pill + compact SIM capsule (`callLabelStartX`), collapsible "N to call back" strip with Mark-all + Undo and a `RecentsFilter.CALL_BACK` chip (`CallBackFilter`), History-first number sheet (History | Details tabs, `historySummary`), floating glass search dock that hides on scroll (`FloatingDockScaffold`, Recents + Contacts). Icon: concept B "Calling D" (a D holding a handset, plus two call waves) as an adaptive icon (`ic_launcher_background/foreground/monochrome`) and a status-bar icon `ic_stat_daak` (replaces the launcher bitmap that rendered as a white blob). Master art: `branding/daak_icon.svg`, Play Store image: `branding/daak_play_512.png` (rendered from the real resources by `DaakIconScreenshotTest`). Gate: 154/154 tests, 32 screenshot goldens.

## 6. Phase 2d: BD Power Tools (after 2c; exact blueprint)

All on-device, all free, English UI.

1. **USSD toolkit:** a per-SIM panel with Balance / Minutes / Internet / Offers.
   - Uses an operator code table keyed by `BdOperator` (from `SimAccountOption.operator`). Store it in `domain/UssdCodes.kt` and keep it editable, since codes change.
   - Runs `TelephonyManager.createForSubscriptionId(subId).sendUssdRequest(...)` (needs `CALL_PHONE`) and shows the reply inline. Falls back to dialing `tel:*xxx%23`.
   - Saved custom codes per SIM.
2. **On-net hints & rate table:** "on-net" / "off-net" chip on the call button and in Recents, from the SIM operator vs the destination (reuse `OperatorRouting`). An optional user-editable rate table (৳/min per SIM per destination network) drives a cost estimate; no defaults are asserted as facts.
3. **On-device analytics** (Room or the existing SQLite plus CallLog queries; **nothing uploaded**):
   - talk time per day / week / month, top contacts, SIM 1 vs SIM 2 split, operator split with on-net share;
   - peak-hours heat map, missed-call response time (built from `UnreturnedCalls` data).
   - Charts drawn with Compose Canvas (no third-party chart library), in a new "Insights" section under Shield.
4. **Contact hygiene centre:**
   - Duplicate finder (same canonical number, or a near-identical name in the same account) with a preview, one-tap merge using `ContactsContract.AggregationExceptions` (never delete without confirmation).
   - "+880 cleaner" that normalises malformed BD numbers (preview + confirm, via `ContentProviderOperation`).
   - Lists of empty, number-less and name-less contacts.
   - Requires `WRITE_CONTACTS` (requested lazily).
5. **Notes timeline:** replace the single note string per number with dated entries (`call_notes` table: id, canonical number, text, createdAt, optional callLogId).
   - Migrate existing `call_notes_json` entries as single entries.
   - Timeline in the number sheet; "show latest note when they call" on the in-call screen **only when unlocked**.
   - Backup codec version 2 includes the timeline. Keep v1 import compatibility.

**Phase 2d done =** unit tests for the USSD code table / parser, rate maths, analytics aggregations, duplicate detection and notes migration; DB migration tests; green build; device smoke test.

---

## 7. Phase 3 (before Play Store)
Self-hosted **backend broker** (moves the upstream signing / decryption and proxy pool server-side, removing `BuildConfig` secrets from the APK). Rotate the exposed Webshare credentials. Privacy policy, Play Data-safety form, sensitive-permission declarations (call log, contacts, default-dialer role), Play App Signing, and a decision on keeping `PACKAGE_USAGE_STATS` (the app already works without it via Popup mode).

---

## 8. Starting the next session
1. Read `CLAUDE.md`, then this file.
2. Run `./gradlew testDebugUnitTest lint assembleRelease` to confirm a green baseline (113 tests, 0 lint errors).
3. Back up or commit before editing (`android-dialer/` is currently untracked in git).
4. Begin with **§5 Phase 2c**: theme `Motion.kt` / `Spacing.kt` + `strings.xml` migration for touched screens, then the floating nav bar, then the screens in the order Incoming → In-call → Keypad → Recents → Contacts → Shield, adding screenshot tests as each lands.
