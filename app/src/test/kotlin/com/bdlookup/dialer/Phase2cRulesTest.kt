package com.bdlookup.dialer

import androidx.compose.ui.graphics.Color
import com.bdlookup.dialer.domain.PhoneFormat
import com.bdlookup.dialer.domain.RecentsSections
import com.bdlookup.dialer.domain.SetupCheck
import com.bdlookup.dialer.domain.SetupHealth
import com.bdlookup.dialer.telecom.formatCallTimer
import com.bdlookup.dialer.ui.components.SwipeRowOutcome
import com.bdlookup.dialer.ui.components.swipeRowOutcome
import com.bdlookup.dialer.ui.dialer.SettingsIndex
import com.bdlookup.dialer.ui.dialer.ShieldPage
import com.bdlookup.dialer.ui.dialer.highlightDigits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** Pure rules behind the Phase 2c UI. */
class Phase2cRulesTest {

    // ---- PhoneFormat ----

    @Test
    fun formatsBdNationalNumbersThreeFourFour() {
        assertEquals("017 1504 9481", PhoneFormat.display("01715049481"))
    }

    @Test
    fun formatsProgressivelyWhileTyping() {
        assertEquals("0", PhoneFormat.display("0"))
        assertEquals("017", PhoneFormat.display("017"))
        assertEquals("017 1", PhoneFormat.display("0171"))
        assertEquals("017 1504", PhoneFormat.display("0171504"))
        assertEquals("017 1504 94", PhoneFormat.display("017150494"))
    }

    @Test
    fun formatsInternationalBdNumbers() {
        assertEquals("+880 17 1504 9481", PhoneFormat.display("+8801715049481"))
        assertEquals("880 17 1504 9481", PhoneFormat.display("8801715049481"))
        assertEquals("+880", PhoneFormat.display("+880"))
        assertEquals("+880 1", PhoneFormat.display("+8801"))
    }

    @Test
    fun leavesUssdShortCodesAndForeignNumbersUntouched() {
        assertEquals("*121#", PhoneFormat.display("*121#"))
        assertEquals("16216", PhoneFormat.display("16216"))
        assertEquals("+14155550100", PhoneFormat.display("+14155550100"))
        assertEquals("017150494811234", PhoneFormat.display("017150494811234"))
        assertEquals("", PhoneFormat.display(""))
    }

    @Test
    fun formattingNeverChangesTheDigits() {
        listOf("01715049481", "+8801915000000", "0130", "880171").forEach { raw ->
            assertEquals(raw.filter { it.isDigit() }, PhoneFormat.display(raw).filter { it.isDigit() })
        }
    }

    // ---- Recents day sections ----

    private val dhaka = TimeZone.getTimeZone("Asia/Dhaka")

    private fun at(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        Calendar.getInstance(dhaka).apply {
            clear()
            set(year, month - 1, day, hour, 0, 0)
        }.timeInMillis

    @Test
    fun labelsTodayYesterdayWeekdayAndDate() {
        val now = at(2026, 11, 26, 15)
        assertEquals("Today", RecentsSections.label(at(2026, 11, 26, 0), now, dhaka))
        assertEquals("Yesterday", RecentsSections.label(at(2026, 11, 25, 23), now, dhaka))
        assertEquals("Mon, 23 Nov", RecentsSections.label(at(2026, 11, 23), now, dhaka))
        assertEquals("2 Oct", RecentsSections.label(at(2026, 10, 2), now, dhaka))
        assertEquals("30 Dec 2025", RecentsSections.label(at(2025, 12, 30), now, dhaka))
    }

    @Test
    fun sectionizeKeepsOrderAndGroupsByDay() {
        val now = at(2026, 11, 26, 18)
        val items = listOf(at(2026, 11, 26, 17), at(2026, 11, 26, 9), at(2026, 11, 25, 20), at(2026, 11, 20))
        val sections = RecentsSections.sectionize(items, { it }, now, dhaka)
        assertEquals(listOf("Today", "Yesterday", "20 Nov"), sections.map { it.first })
        assertEquals(2, sections[0].second.size)
        assertEquals(items, sections.flatMap { it.second })
    }

    // ---- Setup health ----

    @Test
    fun setupScoreCountsSixChecks() {
        val all = SetupHealth.evaluate(true, true, true, true, true, "Google", autostartConfirmed = false)
        assertEquals(6, all.total)
        assertEquals(6, all.score)
        assertTrue(all.isComplete)
    }

    @Test
    fun vendorPhonesNeedAutostartConfirmation() {
        val vivo = SetupHealth.evaluate(true, true, true, true, true, "vivo", autostartConfirmed = false)
        assertEquals(listOf(SetupCheck.AUTOSTART), vivo.missing)
        val confirmed = SetupHealth.evaluate(true, true, true, true, true, "vivo", autostartConfirmed = true)
        assertTrue(confirmed.isComplete)
    }

    @Test
    fun missingItemsAreReportedInOrder() {
        val h = SetupHealth.evaluate(
            isDefaultDialer = false,
            isCallScreeningHeld = false,
            canUseFullScreenIntent = false,
            notificationsEnabled = true,
            ignoringBatteryOptimizations = false,
            manufacturer = "Xiaomi",
            autostartConfirmed = false,
        )
        assertEquals(1, h.score)
        assertEquals(
            listOf(SetupCheck.DEFAULT_DIALER, SetupCheck.CALLER_ID, SetupCheck.FULL_SCREEN, SetupCheck.BATTERY, SetupCheck.AUTOSTART),
            h.missing,
        )
    }

    @Test
    fun defaultDialerAlsoCountsAsScreening() {
        val h = SetupHealth.evaluate(true, false, true, true, true, "samsung", false)
        assertTrue(SetupCheck.CALLER_ID in h.passed)
    }

    // ---- Settings search ----

    @Test
    fun settingsSearchMatchesTitlesAndKeywords() {
        assertTrue(SettingsIndex.search("vip").any { it.page == ShieldPage.QUIET_HOURS })
        assertTrue(SettingsIndex.search("WhatsApp").any { it.page == ShieldPage.CALLS_SIM })
        assertTrue(SettingsIndex.search("battery").all { it.page == ShieldPage.PHONE_SETUP })
        assertTrue(SettingsIndex.search("dark theme").any { it.page == ShieldPage.APPEARANCE })
        assertTrue(SettingsIndex.search("   ").isEmpty())
        assertTrue(SettingsIndex.search("zzzz").isEmpty())
    }

    @Test
    fun everyShieldPageIsSearchable() {
        ShieldPage.entries.forEach { page -> assertTrue(page.name, SettingsIndex.entries.any { it.page == page }) }
    }

    // ---- Swipe row + timer + highlight ----

    @Test
    fun swipeRowNeedsThirtyPercent() {
        assertEquals(SwipeRowOutcome.START, swipeRowOutcome(120f, 400f))
        assertEquals(SwipeRowOutcome.END, swipeRowOutcome(-130f, 400f))
        assertEquals(SwipeRowOutcome.NONE, swipeRowOutcome(100f, 400f))
        assertEquals(SwipeRowOutcome.NONE, swipeRowOutcome(50f, 0f))
    }

    @Test
    fun callTimerUsesHoursOnlyWhenNeeded() {
        assertEquals("00:07", formatCallTimer(7))
        assertEquals("12:05", formatCallTimer(725))
        assertEquals("1:00:01", formatCallTimer(3601))
        assertEquals("00:00", formatCallTimer(-5))
    }

    @Test
    fun highlightsTypedDigitsInsideFormattedNumber() {
        val text = highlightDigits("017 1504 9481", "1504", Color.Red)
        assertEquals("017 1504 9481", text.text)
        val span = text.spanStyles.map { it.start to it.end }
        assertEquals(listOf(4 to 5, 5 to 6, 6 to 7, 7 to 8), span)
        assertFalse(highlightDigits("017 1504 9481", "999", Color.Red).spanStyles.isNotEmpty())
    }
}
