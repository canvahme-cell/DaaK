package com.bdlookup.dialer

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.CacheStats
import com.bdlookup.dialer.domain.CallBackFilter
import com.bdlookup.dialer.domain.CallDirection
import com.bdlookup.dialer.domain.CallLogEntry
import com.bdlookup.dialer.domain.UnreturnedCalls
import com.bdlookup.dialer.ui.components.LocalClock
import com.bdlookup.dialer.ui.dialer.CALL_BACK_STRIP_TAG
import com.bdlookup.dialer.ui.dialer.DETAILS_TAB_TAG
import com.bdlookup.dialer.ui.dialer.DialerAppScaffold
import com.bdlookup.dialer.ui.dialer.DialerSettingsState
import com.bdlookup.dialer.ui.dialer.DialerTab
import com.bdlookup.dialer.ui.dialer.DialerUiState
import com.bdlookup.dialer.ui.dialer.NoOpDialerActions
import com.bdlookup.dialer.ui.dialer.NumberHistorySheet
import com.bdlookup.dialer.ui.dialer.RecentsFilter
import com.bdlookup.dialer.ui.dialer.SEARCH_DOCK_TAG
import com.bdlookup.dialer.ui.dialer.callLabelStartX
import com.bdlookup.dialer.ui.dialer.historySummary
import com.bdlookup.dialer.ui.theme.BDDialerProTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Daak UI polish: balanced call button, call-back strip + filter, history sheet, floating dock. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xhdpi")
class DaakPolishTest {
    @get:Rule
    val compose = createComposeRule()

    private val now = 1_800_000_000_000L

    private fun entry(id: Long, number: String, dir: CallDirection, agoMin: Long, dur: Long = 0) =
        CallLogEntry(id, number, number, null, null, BdOperator.GRAMEENPHONE, dir, now - agoMin * 60_000, dur)

    // ---- pure rules ----

    @Test
    fun callLabelIsCentredOnWholePillWithOpticalNudge() {
        // 300px pill, 100px label, capsule ends at 80: centred start = 100 - 2 = 98 (clear of the capsule).
        assertEquals(98, callLabelStartX(300, 100, capsuleEnd = 80, gap = 10, opticalShiftPx = 2))
        // No capsule (single SIM): plain centring.
        assertEquals(98, callLabelStartX(300, 100, capsuleEnd = 0, gap = 10, opticalShiftPx = 2))
    }

    @Test
    fun callLabelFallsBackToRemainingSpaceWhenItWouldHitCapsule() {
        // Big font: a 160px label with the capsule ending at 90 would start at 68 (< 100) if centred.
        val x = callLabelStartX(300, 160, capsuleEnd = 90, gap = 10, opticalShiftPx = 2)
        assertTrue("label must start after the capsule + gap", x >= 100)
        assertEquals(100 + (200 - 160) / 2, x)
    }

    @Test
    fun callBackFilterKeepsOnlyNumbersStillOwedACall() {
        val log = listOf(
            entry(1, "01711000001", CallDirection.MISSED, 30),
            entry(2, "01711000001", CallDirection.MISSED, 90),
            entry(3, "01711000002", CallDirection.MISSED, 60),
            entry(4, "01711000002", CallDirection.OUTGOING, 10), // called back
            entry(5, "01711000003", CallDirection.INCOMING, 5),
        )
        val unreturned = UnreturnedCalls.compute(log, emptyMap(), now)
        assertEquals(listOf(1L, 2L), CallBackFilter.apply(log, unreturned).map { it.id })
        assertTrue(CallBackFilter.apply(log, emptyList()).isEmpty())
    }

    @Test
    fun historySummaryIsOneLine() {
        val e = listOf(
            entry(1, "017", CallDirection.MISSED, 1),
            entry(2, "017", CallDirection.OUTGOING, 2, dur = 125),
            entry(3, "017", CallDirection.INCOMING, 3, dur = 60),
        )
        assertEquals("3 calls • 1 missed • 3m 5s talk", historySummary(e))
        assertEquals("1 call", historySummary(listOf(entry(9, "017", CallDirection.OUTGOING, 1))))
    }

    // ---- UI ----

    private class Recorder : NoOpDialerActions() {
        val events = mutableListOf<String>()
        override fun markAllMissedHandled(numbers: List<String>) { events += "all:${numbers.size}" }
        override fun undoMarkAllHandled() { events += "undo" }
        override fun setRecentsFilter(filter: RecentsFilter) { events += "filter:$filter" }
    }

    private fun recents(actions: Recorder) {
        val log = listOf(
            entry(1, "01711000001", CallDirection.MISSED, 30),
            entry(2, "01811000002", CallDirection.MISSED, 50),
            entry(3, "01911000003", CallDirection.OUTGOING, 70, dur = 40),
        )
        compose.setContent {
            BDDialerProTheme {
                CompositionLocalProvider(LocalClock provides { now }) {
                    DialerAppScaffold(
                        state = DialerUiState(activeTab = DialerTab.RECENTS, recents = log, hasCallLogPermission = true),
                        settings = DialerSettingsState(),
                        stats = CacheStats(0, 0),
                        blockedNumbers = emptySet(),
                        actions = actions,
                    )
                }
            }
        }
    }

    @Test
    fun callBackStripCollapsesExpandsMarksAllAndUndoes() {
        val actions = Recorder()
        recents(actions)
        compose.onNodeWithTag(CALL_BACK_STRIP_TAG).assertExists()
        compose.onNodeWithText("2 to call back").assertIsDisplayed()
        compose.onNodeWithText("Mark all handled").assertDoesNotExist()
        compose.onNodeWithText("2 to call back").performClick()
        compose.onNodeWithText("Mark all handled").performClick()
        compose.onNodeWithText("Marked 2 as handled").assertIsDisplayed()
        compose.onNodeWithText("Undo").performClick()
        assertEquals(listOf("all:2", "undo"), actions.events)
    }

    @Test
    fun callBackChipAndDockSearchMode() {
        val actions = Recorder()
        recents(actions)
        compose.onNodeWithTag(SEARCH_DOCK_TAG).assertIsDisplayed()
        compose.onNodeWithText("Call back · 2").performClick()
        assertEquals(listOf("filter:CALL_BACK"), actions.events)
        // Focusing search hides the chips and shows Cancel.
        compose.onNodeWithText("Search calls").performClick()
        compose.onNodeWithText("Cancel").assertIsDisplayed()
        compose.onNodeWithText("Call back · 2").assertDoesNotExist()
    }

    @Test
    fun historySheetOpensOnTimelineAndSwitchesToDetails() {
        compose.setContent {
            BDDialerProTheme {
                CompositionLocalProvider(LocalClock provides { now }) {
                    NumberHistorySheet(
                        number = "01711000001",
                        displayName = "Rahim",
                        photoUri = null,
                        identity = null,
                        historyEntries = listOf(
                            entry(1, "01711000001", CallDirection.MISSED, 30),
                            entry(2, "01711000001", CallDirection.OUTGOING, 90, 61),
                        ),
                        simAccounts = emptyList(),
                        savedNote = "Owes 500 tk",
                        isLoadingHistory = false,
                        isResolvingIdentity = false,
                        isBlocked = false,
                        onDismiss = {},
                        onCall = { _, _ -> },
                        onSaveNote = {},
                        onIdentify = {},
                        onSaveContact = { _, _ -> },
                        onToggleBlock = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Missed").assertExists()
        compose.onNodeWithText("2 calls • 1 missed • 1m 1s talk").assertExists()
        compose.onNodeWithTag(DETAILS_TAB_TAG).performClick()
        compose.onNodeWithText("Look up ID", substring = true).assertExists()
        compose.onNodeWithText("Private note").assertExists()
    }
}
