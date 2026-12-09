package com.bdlookup.dialer

import android.telecom.Call
import android.telecom.CallAudioState
import androidx.compose.runtime.Composable
import com.bdlookup.dialer.ui.theme.LocalBdPalette
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.background
import com.bdlookup.dialer.domain.UnreturnedCalls
import com.bdlookup.dialer.ui.dialer.NeedsCallBackLane
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.CacheStats
import com.bdlookup.dialer.domain.CallDirection
import com.bdlookup.dialer.domain.CallLogEntry
import com.bdlookup.dialer.domain.CallerIdentity
import com.bdlookup.dialer.domain.ContactAccountCategory
import com.bdlookup.dialer.domain.ContactAccountSource
import com.bdlookup.dialer.domain.ContactEntry
import com.bdlookup.dialer.domain.DialerSuggestion
import com.bdlookup.dialer.domain.LookupSource
import com.bdlookup.dialer.domain.PhoneNumberItem
import com.bdlookup.dialer.domain.SimAccountOption
import com.bdlookup.dialer.domain.SpeedDialEntry
import com.bdlookup.dialer.domain.SuggestionOrigin
import com.bdlookup.dialer.domain.ThemeMode
import com.bdlookup.dialer.domain.TrustLevel
import com.bdlookup.dialer.telecom.ActiveCallUiState
import com.bdlookup.dialer.telecom.InCallScreen
import com.bdlookup.dialer.ui.components.LocalClock
import com.bdlookup.dialer.ui.dialer.DialerAppScaffold
import com.bdlookup.dialer.ui.dialer.DialerSettingsState
import com.bdlookup.dialer.ui.dialer.DialerTab
import com.bdlookup.dialer.ui.dialer.DialerUiState
import com.bdlookup.dialer.ui.dialer.NoOpDialerActions
import com.bdlookup.dialer.ui.theme.BDDialerProTheme
import com.bdlookup.dialer.ui.theme.LocalReduceMotion
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.bdlookup.dialer.ui.dialer.NumberHistorySheet
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Roborazzi screenshot tests (Phase 2c §5.6): every main screen in Midnight, Paper and Midnight
 * at 200% font size. Goldens: app/src/test/screenshots. Re-record after an intended UI change:
 *   ./gradlew testDebugUnitTest --tests "*Phase2cScreenshotTest*" -Proborazzi.record=true
 *
 * Determinism: fixed clock (26 Nov 2026 15:00, Asia/Dhaka), fixed locale, reduce-motion on
 * (static aura / no pulse), connect time 0 (timer shows 00:00), no contact photos.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xhdpi")
class Phase2cScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val zone = TimeZone.getTimeZone("Asia/Dhaka")

    @Before
    fun fixedEnvironment() {
        TimeZone.setDefault(zone)
        Locale.setDefault(Locale.US)
    }

    private fun at(day: Int, hour: Int, minute: Int = 0): Long = Calendar.getInstance(zone).apply {
        clear()
        set(2026, Calendar.NOVEMBER, day, hour, minute, 0)
    }.timeInMillis

    private val now = at(26, 15)

    private enum class Variant(val mode: ThemeMode, val fontScale: Float) {
        MIDNIGHT(ThemeMode.NIGHT, 1f),
        PAPER(ThemeMode.DAY, 1f),
        MIDNIGHT_FONT200(ThemeMode.NIGHT, 2f),
    }

    private val options = RoborazziOptions(
        // Tolerate sub-pixel anti-aliasing differences between machines.
        compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.002f),
    )

    /** Renders [content] once per [Variant] and captures `<name>_<variant>.png`. */
    private fun snapAll(
        name: String,
        wholeScreen: Boolean = false,
        beforeCapture: () -> Unit = {},
        content: @Composable () -> Unit,
    ) {
        var variant by mutableStateOf(Variant.MIDNIGHT)
        compose.setContent {
            BDDialerProTheme(themeMode = variant.mode) {
                val d = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(d.density, variant.fontScale),
                    LocalReduceMotion provides true,
                    LocalClock provides { now },
                    content = content,
                )
            }
        }
        Variant.entries.forEach { v ->
            variant = v
            compose.waitForIdle()
            beforeCapture()
            compose.waitForIdle()
            val path = "src/test/screenshots/${name}_${v.name.lowercase()}.png"
            // Sheets live in their own window, so those shots capture the whole screen.
            if (wholeScreen) captureScreenRoboImage(path, options) else compose.onRoot().captureRoboImage(path, roborazziOptions = options)
        }
    }

    // ---------------------------------------------------------------- fixtures

    private val sims = listOf(
        SimAccountOption(id = "a", label = "SIM 1 • Grameenphone", slotIndex = 1, operator = BdOperator.GRAMEENPHONE),
        SimAccountOption(id = "b", label = "SIM 2 • Robi", slotIndex = 2, operator = BdOperator.ROBI),
    )

    private val phoneAccount = ContactAccountSource("Phone", "local", ContactAccountCategory.PHONE, "Phone")

    private fun contact(id: Long, name: String, number: String, op: BdOperator, starred: Boolean = false) = ContactEntry(
        id = id,
        lookupKey = null,
        name = name,
        primaryNumber = number,
        normalizedNumber = number,
        operator = op,
        numbers = listOf(PhoneNumberItem(number, number, "Mobile", op, phoneAccount)),
        accounts = listOf(phoneAccount),
        groups = emptyList(),
        isStarred = starred,
    )

    private val contacts = listOf(
        contact(1, "Abdur Rahim", "01711223344", BdOperator.GRAMEENPHONE, starred = true),
        contact(2, "Ayesha Siddiqua", "01819556677", BdOperator.ROBI, starred = true),
        contact(3, "Babul Mia", "01915000111", BdOperator.BANGLALINK),
        contact(4, "Karim Electric", "01611002200", BdOperator.AIRTEL, starred = true),
        contact(5, "Nasrin Akter", "01715998877", BdOperator.GRAMEENPHONE),
        contact(6, "রহিম চাচা", "01555123456", BdOperator.TELETALK),
        contact(7, "সালমা আপা", "01712000999", BdOperator.GRAMEENPHONE),
    )

    private val recents = listOf(
        CallLogEntry(1, "01711223344", "01711223344", "Abdur Rahim", null, BdOperator.GRAMEENPHONE, CallDirection.MISSED, at(26, 13, 2), 0, "a", "SIM 1"),
        CallLogEntry(2, "01711223344", "01711223344", "Abdur Rahim", null, BdOperator.GRAMEENPHONE, CallDirection.MISSED, at(26, 12, 40), 0, "a", "SIM 1"),
        CallLogEntry(3, "01819556677", "01819556677", "Ayesha Siddiqua", null, BdOperator.ROBI, CallDirection.OUTGOING, at(26, 11, 15), 312, "b", "SIM 2"),
        CallLogEntry(4, "01977001122", "01977001122", null, null, BdOperator.BANGLALINK, CallDirection.INCOMING, at(26, 9, 5), 48, "a", "SIM 1"),
        CallLogEntry(5, "01915000111", "01915000111", "Babul Mia", null, BdOperator.BANGLALINK, CallDirection.INCOMING, at(25, 20, 30), 95, "a", "SIM 1"),
        CallLogEntry(6, "09611000000", "09611000000", null, null, BdOperator.UNKNOWN, CallDirection.REJECTED, at(25, 18, 10), 0, "b", "SIM 2"),
        CallLogEntry(7, "01611002200", "01611002200", "Karim Electric", null, BdOperator.AIRTEL, CallDirection.OUTGOING, at(23, 10, 0), 60, "b", "SIM 2"),
    )

    private val resolved = mapOf(
        "01977001122" to CallerIdentity("01977001122", "Daraz Delivery", BdOperator.BANGLALINK, TrustLevel.TRUSTWORTHY, LookupSource.LOCAL_CACHE),
        "09611000000" to CallerIdentity("09611000000", "Loan Offer", BdOperator.UNKNOWN, TrustLevel.HIGH_RISK, LookupSource.LOCAL_CACHE, isSpam = true),
    )

    private fun scaffold(state: DialerUiState, settings: DialerSettingsState = DialerSettingsState()): @Composable () -> Unit = {
        DialerAppScaffold(
            state = state,
            settings = settings,
            stats = CacheStats(cachedCount = 128, blockedCount = 7, pendingQueueCount = 2),
            blockedNumbers = setOf("09611000000"),
            actions = NoOpDialerActions(),
        )
    }

    private val base = DialerUiState(
        isDefaultDialer = true,
        isCallScreeningHeld = true,
        hasCallLogPermission = true,
        hasContactsPermission = true,
        simAccounts = sims,
        selectedSimId = "a",
        contacts = contacts,
        filteredContacts = contacts.sortedBy { it.sortLetter },
        favorites = contacts.filter { it.isStarred },
        recents = recents,
        resolvedRecentsMap = resolved,
    )

    // ---------------------------------------------------------------- screens

    @Test
    fun keypadEmptyWithFavorites() = snapAll(
        "keypad_empty",
        content = scaffold(base, DialerSettingsState(speedDials = mapOf("2" to SpeedDialEntry("2", "01819556677", "Ayesha")))),
    )

    @Test
    fun keypadTypingWithSuggestions() = snapAll(
        "keypad_typing",
        content = scaffold(
            base.copy(
                dialedNumber = "01715",
                detectedOperator = BdOperator.GRAMEENPHONE,
                routeHint = "via SIM 1 • on-net (GP)",
                suggestions = listOf(
                    DialerSuggestion("01715998877", "Nasrin Akter", BdOperator.GRAMEENPHONE, SuggestionOrigin.CONTACT),
                    DialerSuggestion("01715049481", "সালমা আপা", BdOperator.GRAMEENPHONE, SuggestionOrigin.CONTACT),
                    DialerSuggestion("01715111222", "Bkash Agent", BdOperator.GRAMEENPHONE, SuggestionOrigin.CACHE, trustScore = 90),
                ),
            ),
        ),
    )

    @Test
    fun recents() = snapAll("recents", content = scaffold(base.copy(activeTab = DialerTab.RECENTS)))

    @Test
    fun recentsCallBackExpanded() = snapAll("recents_callback_expanded") {
        androidx.compose.foundation.layout.Box(
            modifier = androidx.compose.ui.Modifier
                .fillMaxWidth()
                .background(LocalBdPalette.current.background)
                .padding(16.dp),
        ) {
            NeedsCallBackLane(
                items = UnreturnedCalls.compute(recents, emptyMap(), now),
                nameFor = { it.cachedOrContactName ?: it.number },
                expanded = true,
                onToggleExpanded = {},
                onCall = { _, _ -> },
                onDone = {},
                onDoneAll = {},
            )
        }
    }

    @Test
    fun historySheet() = snapAll("history_sheet", wholeScreen = true) {
        NumberHistorySheet(
            number = "01711223344",
            displayName = "Abdur Rahim",
            photoUri = null,
            identity = rahim,
            historyEntries = recents.filter { it.number == "01711223344" } + listOf(
                CallLogEntry(20, "01711223344", "01711223344", "Abdur Rahim", null, BdOperator.GRAMEENPHONE, CallDirection.OUTGOING, at(25, 19, 45), 245, "a", "SIM 1"),
                CallLogEntry(21, "01711223344", "01711223344", "Abdur Rahim", null, BdOperator.GRAMEENPHONE, CallDirection.INCOMING, at(24, 8, 20), 62, "a", "SIM 1"),
            ),
            simAccounts = sims,
            savedNote = "Owes 500 tk for the generator",
            isLoadingHistory = false,
            isResolvingIdentity = false,
            isBlocked = false,
            pinnedSlot = 1,
            onDismiss = {},
            onCall = { _, _ -> },
            onSaveNote = {},
            onIdentify = {},
            onSaveContact = { _, _ -> },
            onToggleBlock = {},
        )
    }

    @Test
    fun contacts() = snapAll("contacts", content = scaffold(base.copy(activeTab = DialerTab.CONTACTS)))

    @Test
    fun shield() = snapAll("shield", content = scaffold(base.copy(activeTab = DialerTab.SHIELD)))

    private fun call(state: Int, identity: CallerIdentity?) = ActiveCallUiState(
        number = identity?.number ?: "01711223344",
        normalizedNumber = identity?.number ?: "01711223344",
        operator = identity?.operator ?: BdOperator.GRAMEENPHONE,
        state = state,
        connectTimeMillis = 0L,
        isMuted = false,
        audioRoute = CallAudioState.ROUTE_EARPIECE,
        supportedAudioRoutes = CallAudioState.ROUTE_EARPIECE or CallAudioState.ROUTE_SPEAKER or CallAudioState.ROUTE_BLUETOOTH,
        isLookingUp = false,
        identity = identity,
        simLabel = "SIM 1",
    )

    @Composable
    private fun InCall(state: ActiveCallUiState, note: String = "") = InCallScreen(
        state = state,
        savedNote = note,
        onAnswer = {}, onEnd = {}, onSilenceRinger = {}, onRejectWithSms = {}, onToggleMute = {},
        onToggleSpeaker = {}, onSelectBluetooth = {}, onToggleHold = {}, onSwapCalls = {}, onMergeCalls = {},
        onDtmfDown = {}, onDtmfUp = {},
    )

    private val rahim = CallerIdentity("01711223344", "Abdur Rahim", BdOperator.GRAMEENPHONE, TrustLevel.TRUSTWORTHY, LookupSource.CONTACTS)

    @Test
    fun incomingContact() = snapAll("incoming") { InCall(call(Call.STATE_RINGING, rahim), note = "Owes 500 tk for the generator") }

    @Test
    fun incomingSpam() = snapAll("incoming_spam") {
        InCall(call(Call.STATE_RINGING, resolved.getValue("09611000000").copy(number = "09611000000")))
    }

    @Test
    fun inCallActiveWithSecondCall() = snapAll("in_call") {
        InCall(call(Call.STATE_ACTIVE, rahim).copy(hasSecondCall = true, secondCallLabel = "Ayesha Siddiqua", canMergeCalls = true))
    }
}
