package com.bdlookup.dialer

import android.telecom.Call
import android.telecom.CallAudioState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.CacheStats
import com.bdlookup.dialer.domain.CallDirection
import com.bdlookup.dialer.domain.CallLogEntry
import com.bdlookup.dialer.domain.SimAccountOption
import com.bdlookup.dialer.domain.ThemeMode
import com.bdlookup.dialer.telecom.ActiveCallUiState
import com.bdlookup.dialer.telecom.CALL_CONTROLS_TAG
import com.bdlookup.dialer.telecom.END_CALL_TAG
import com.bdlookup.dialer.telecom.InCallScreen
import com.bdlookup.dialer.telecom.SWIPE_TRACK_TAG
import com.bdlookup.dialer.ui.components.FloatingPillNavBar
import com.bdlookup.dialer.ui.components.PillNavItem
import com.bdlookup.dialer.ui.components.SwipeActionRow
import com.bdlookup.dialer.ui.components.SwipeRowAction
import com.bdlookup.dialer.ui.dialer.CALL_PILL_TAG
import com.bdlookup.dialer.ui.dialer.DialerAppScaffold
import com.bdlookup.dialer.ui.dialer.DialerSettingsState
import com.bdlookup.dialer.ui.dialer.DialerTab
import com.bdlookup.dialer.ui.dialer.DialerUiState
import com.bdlookup.dialer.ui.dialer.KEYPAD_SHEET_TAG
import com.bdlookup.dialer.ui.dialer.NoOpDialerActions
import com.bdlookup.dialer.ui.theme.BDDialerProTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Compose UI tests for the Phase 2c shell and components (Robolectric). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xhdpi")
class Phase2cUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val sims = listOf(
        SimAccountOption(id = "a", label = "SIM 1 • GP", slotIndex = 1, operator = BdOperator.GRAMEENPHONE),
        SimAccountOption(id = "b", label = "SIM 2 • Robi", slotIndex = 2, operator = BdOperator.ROBI),
    )

    private class RecordingActions : NoOpDialerActions() {
        val events = mutableListOf<String>()
        override fun selectTab(tab: DialerTab) { events += "tab:$tab" }
        override fun callFromKeypad(number: String) { events += "call:$number" }
        override fun selectSim(simId: String) { events += "sim:$simId" }
        override fun smartCall(number: String, displayName: String?) { events += "smart:$number" }
    }

    @Composable
    private fun Themed(mode: ThemeMode = ThemeMode.NIGHT, fontScale: Float = 1f, content: @Composable () -> Unit) {
        BDDialerProTheme(themeMode = mode) {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale), content = content)
        }
    }

    @Test
    fun pillNavSelectsTab() {
        var selected = -1
        compose.setContent {
            Themed {
                FloatingPillNavBar(
                    items = listOf(
                        PillNavItem("Keypad", Icons.Filled.Dialpad),
                        PillNavItem("Recents", Icons.Filled.History),
                        PillNavItem("Contacts", Icons.Filled.Contacts),
                        PillNavItem("Shield", Icons.Filled.Shield),
                    ),
                    selectedIndex = 0,
                    onSelect = { selected = it },
                )
            }
        }
        compose.onNodeWithText("Recents").performClick()
        assertEquals(1, selected)
    }

    @Test
    fun swipeRowTriggersBothActionsByGestureAndTalkBack() {
        val events = mutableListOf<String>()
        compose.setContent {
            Themed {
                SwipeActionRow(
                    startAction = SwipeRowAction("Call Rahim", Icons.Filled.Call, Color.Green) { events += "call" },
                    endAction = SwipeRowAction("Message Rahim", Icons.Filled.Sms, Color.Blue) { events += "msg" },
                    modifier = Modifier.width(360.dp).testTag("row"),
                ) { Box(Modifier.width(360.dp).height(72.dp)) { Text("Rahim") } }
            }
        }
        compose.onNodeWithTag("row").performTouchInput { swipeRight() }
        compose.waitForIdle()
        compose.onNodeWithTag("row").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(listOf("call", "msg"), events)

        // TalkBack custom actions
        compose.runOnIdle {
            compose.onNodeWithTag("row").fetchSemanticsNode().config[SemanticsActions.CustomActions]
                .first { it.label == "Message Rahim" }.action()
        }
        assertEquals(listOf("call", "msg", "msg"), events)
    }

    @Test
    fun keypadCallPillCallsAndTogglesSim() {
        val actions = RecordingActions()
        compose.setContent {
            Themed {
                DialerAppScaffold(
                    state = DialerUiState(activeTab = DialerTab.KEYPAD, dialedNumber = "01715049481", simAccounts = sims, selectedSimId = "a", isDefaultDialer = true),
                    settings = DialerSettingsState(),
                    stats = CacheStats(0, 0),
                    blockedNumbers = emptySet(),
                    actions = actions,
                )
            }
        }
        compose.onNodeWithTag(KEYPAD_SHEET_TAG).assertIsDisplayed()
        compose.onNodeWithText("017 1504 9481").assertIsDisplayed()
        compose.onNodeWithText("Call").performClick()
        compose.onNodeWithContentDescription("Calling from SIM 1").performClick()
        assertEquals(listOf("call:01715049481", "sim:b"), actions.events)
        compose.onNodeWithTag(CALL_PILL_TAG).assertIsDisplayed()
    }

    @Test
    fun everyTabRendersInBothThemesAndLargeFont() {
        val recents = listOf(
            CallLogEntry(1, "01711000000", "01711000000", "Rahim", null, BdOperator.GRAMEENPHONE, CallDirection.MISSED, System.currentTimeMillis() - 60_000, 0),
            CallLogEntry(2, "01811000000", "01811000000", null, null, BdOperator.ROBI, CallDirection.OUTGOING, System.currentTimeMillis() - 90_000_000, 65),
        )
        var tab by mutableStateOf(DialerTab.KEYPAD)
        var mode by mutableStateOf(ThemeMode.NIGHT)
        compose.setContent {
            Themed(mode = mode, fontScale = 2f) {
                DialerAppScaffold(
                    state = DialerUiState(
                        activeTab = tab,
                        recents = recents,
                        hasCallLogPermission = true,
                        hasContactsPermission = true,
                        simAccounts = sims,
                    ),
                    settings = DialerSettingsState(),
                    stats = CacheStats(cachedCount = 12, blockedCount = 3),
                    blockedNumbers = setOf("01999999999"),
                    actions = NoOpDialerActions(),
                )
            }
        }
        for (m in listOf(ThemeMode.NIGHT, ThemeMode.DAY)) {
            mode = m
            for (t in DialerTab.entries) {
                tab = t
                compose.waitForIdle()
            }
        }
        tab = DialerTab.RECENTS
        compose.waitForIdle()
        compose.onNodeWithText("1 to call back").assertExists()
        compose.onNodeWithText("Today").assertExists()
        tab = DialerTab.SHIELD
        compose.waitForIdle()
        compose.onNodeWithText("Blocked: 3 • Identified: 12").assertExists()
    }

    private fun callState(state: Int) = ActiveCallUiState(
        number = "01715049481",
        normalizedNumber = "01715049481",
        operator = BdOperator.GRAMEENPHONE,
        state = state,
        connectTimeMillis = System.currentTimeMillis() - 5_000,
        isMuted = false,
        audioRoute = CallAudioState.ROUTE_EARPIECE,
        supportedAudioRoutes = CallAudioState.ROUTE_EARPIECE or CallAudioState.ROUTE_SPEAKER,
        isLookingUp = false,
        identity = null,
        simLabel = "SIM 1",
    )

    @Composable
    private fun TestInCall(state: ActiveCallUiState, onEnd: () -> Unit = {}, onSpeaker: () -> Unit = {}) {
        InCallScreen(
            state = state,
            savedNote = "Owes 500 tk",
            onAnswer = {},
            onEnd = onEnd,
            onSilenceRinger = {},
            onRejectWithSms = {},
            onToggleMute = {},
            onToggleSpeaker = onSpeaker,
            onSelectBluetooth = {},
            onToggleHold = {},
            onSwapCalls = {},
            onMergeCalls = {},
            onDtmfDown = {},
            onDtmfUp = {},
        )
    }

    @Test
    fun inCallShowsGridEndPillAndUnlockedNote() {
        var ended = 0
        var speaker = 0
        compose.setContent { Themed { TestInCall(callState(Call.STATE_ACTIVE), onEnd = { ended++ }, onSpeaker = { speaker++ }) } }
        compose.onNodeWithTag(CALL_CONTROLS_TAG).assertIsDisplayed()
        compose.onNodeWithText("Owes 500 tk").assertIsDisplayed()
        compose.onNodeWithText("017 1504 9481").assertIsDisplayed()
        // Earpiece + speaker only: the Audio control toggles the speaker directly.
        compose.onNodeWithText("Speaker").performClick()
        compose.onNodeWithTag(END_CALL_TAG).performClick()
        assertEquals(1, ended)
        assertEquals(1, speaker)
    }

    @Test
    fun incomingCallShowsSwipeRail() {
        compose.setContent { Themed(mode = ThemeMode.DAY) { TestInCall(callState(Call.STATE_RINGING)) } }
        compose.onNodeWithTag(SWIPE_TRACK_TAG).assertIsDisplayed()
        compose.onNodeWithText("Incoming call").assertIsDisplayed()
    }
}
