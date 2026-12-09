package com.bdlookup.dialer

import com.bdlookup.dialer.domain.BanglaPhonetic
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.CallDirection
import com.bdlookup.dialer.domain.CallLogEntry
import com.bdlookup.dialer.domain.CallerIdentity
import com.bdlookup.dialer.domain.ContactAccountCategory
import com.bdlookup.dialer.domain.ContactAccountSource
import com.bdlookup.dialer.domain.ContactEntry
import com.bdlookup.dialer.domain.HybridContactSearch
import com.bdlookup.dialer.domain.LookupSource
import com.bdlookup.dialer.domain.OperatorRouting
import com.bdlookup.dialer.domain.OutgoingSimPolicy
import com.bdlookup.dialer.domain.PhoneNumberItem
import com.bdlookup.dialer.domain.QuietHoursConfig
import com.bdlookup.dialer.domain.QuietHoursPolicy
import com.bdlookup.dialer.domain.RepeatCallerTracker
import com.bdlookup.dialer.domain.RingDecision
import com.bdlookup.dialer.domain.RouteReason
import com.bdlookup.dialer.domain.ScreeningDecider
import com.bdlookup.dialer.domain.ScreeningRules
import com.bdlookup.dialer.domain.ScreeningVerdict
import com.bdlookup.dialer.domain.SimAccountOption
import com.bdlookup.dialer.domain.SpamAction
import com.bdlookup.dialer.domain.TrustLevel
import com.bdlookup.dialer.domain.UnreturnedCalls
import com.bdlookup.dialer.usecase.CallContext
import com.bdlookup.dialer.usecase.CallDecision
import com.bdlookup.dialer.usecase.PlaceCallUseCase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase2bFeaturesTest {

    // =================== Operator-smart SIM routing ===================

    private val gpSim = SimAccountOption("h1", "SIM 1 • Grameenphone", 1, operator = BdOperator.GRAMEENPHONE)
    private val robiSim = SimAccountOption("h2", "SIM 2 • Robi", 2, operator = BdOperator.ROBI)
    private val useCase = PlaceCallUseCase()

    private fun ctx(
        sims: List<SimAccountOption> = listOf(gpSim, robiSim),
        policy: OutgoingSimPolicy = OutgoingSimPolicy.SMART_LAST_SIM,
        pins: Map<String, Int> = emptyMap(),
        destination: BdOperator? = null,
        routing: Boolean = true,
        recents: List<CallLogEntry> = emptyList(),
        manual: Boolean = false,
    ) = CallContext(sims, "h1", policy, recents, emptyList(), pins, destination, routing, manual)

    private fun place(number: String, context: CallContext, keypad: Boolean = false) =
        useCase.decide(number, null, null, keypad, context) as CallDecision.Place

    @Test
    fun mccMncMapsToBangladeshiOperators() {
        assertEquals(BdOperator.GRAMEENPHONE, OperatorRouting.operatorFromMccMnc("470", "01"))
        assertEquals(BdOperator.ROBI, OperatorRouting.operatorFromMccMnc("470", "02"))
        assertEquals(BdOperator.BANGLALINK, OperatorRouting.operatorFromMccMnc("470", "03"))
        assertEquals(BdOperator.TELETALK, OperatorRouting.operatorFromMccMnc("470", "04"))
        assertEquals(BdOperator.AIRTEL, OperatorRouting.operatorFromMccMnc("470", "07"))
        assertNull(OperatorRouting.operatorFromMccMnc("416", "03")) // foreign SIM
    }

    @Test
    fun routesToOnNetSim() {
        val toRobi = place("01811223344", ctx())
        assertEquals("h2", toRobi.simId)
        assertEquals(RouteReason.OPERATOR_MATCH, toRobi.reason)
        assertEquals("h1", place("01711223344", ctx()).simId)
    }

    @Test
    fun mnpCarrierBeatsPrefix() {
        // 017 prefix (GP) but the number was ported to Robi (known from the live lookup cache).
        val d = place("01711223344", ctx(destination = BdOperator.ROBI))
        assertEquals("h2", d.simId)
    }

    @Test
    fun pinnedSimBeatsOperatorMatch() {
        val d = place("01811223344", ctx(pins = mapOf("01811223344" to 1)))
        assertEquals("h1", d.simId)
        assertEquals(RouteReason.PINNED, d.reason)
    }

    @Test
    fun sameOperatorOnBothSimsFallsBackToLastUsed() {
        val bothGp = listOf(gpSim, robiSim.copy(operator = BdOperator.GRAMEENPHONE))
        val recents = listOf(
            CallLogEntry(1, "01711223344", "01711223344", null, operator = BdOperator.GRAMEENPHONE,
                direction = CallDirection.OUTGOING, timestampMs = 1, durationSeconds = 5, simAccountId = "h2"),
        )
        val d = place("01711223344", ctx(sims = bothGp, recents = recents))
        assertEquals("h2", d.simId)
        assertEquals(RouteReason.LAST_USED, d.reason)
        // No history either → ask.
        assertTrue(useCase.decide("01711223344", null, null, false, ctx(sims = bothGp)) is CallDecision.AskSim)
    }

    @Test
    fun routingSwitchOffSkipsOperatorMatch() {
        assertTrue(useCase.decide("01811223344", null, null, false, ctx(routing = false)) is CallDecision.AskSim)
    }

    @Test
    fun alwaysSimPoliciesAreNeverOverridden() {
        val d = place("01811223344", ctx(policy = OutgoingSimPolicy.ALWAYS_SIM_1, pins = mapOf("01811223344" to 2)))
        assertEquals("h1", d.simId)
        assertEquals(RouteReason.POLICY, d.reason)
    }

    @Test
    fun keypadManualChipWinsButSmartRoutesOtherwise() {
        assertEquals("h2", place("01811223344", ctx(), keypad = true).simId) // smart on keypad
        assertEquals("h1", place("01811223344", ctx(manual = true), keypad = true).simId) // user tapped SIM 1
        assertEquals("h1", place("01811223344", ctx(policy = OutgoingSimPolicy.ALWAYS_SIM_2), keypad = true).simId)
    }

    @Test
    fun askEveryTimePreselectsSmartSuggestion() {
        val d = useCase.decide("01811223344", null, null, false, ctx(policy = OutgoingSimPolicy.ASK_EVERY_TIME)) as CallDecision.AskSim
        assertEquals("h2", d.request.suggestedSimId)
    }

    // =================== Unreturned calls inbox ===================

    private val now = 1_800_000_000_000L
    private fun call(id: Long, number: String, dir: CallDirection, minutesAgo: Long) = CallLogEntry(
        id, number, BdOperator.normalizeBdNumber(number), null, operator = BdOperator.fromNumber(number),
        direction = dir, timestampMs = now - minutesAgo * 60_000, durationSeconds = if (dir == CallDirection.MISSED) 0 else 30,
    )

    @Test
    fun missedCallWithoutCallBackIsUnreturned() {
        val list = UnreturnedCalls.compute(
            listOf(call(1, "01711223344", CallDirection.MISSED, 30), call(2, "+8801711223344", CallDirection.MISSED, 10)),
            emptyMap(), now,
        )
        assertEquals(1, list.size)
        assertEquals(2, list.single().missedCount)
        assertEquals(2L, list.single().latestMissed.id)
    }

    @Test
    fun callingBackOrAnsweringLaterClearsIt() {
        val calledBack = listOf(call(1, "01711223344", CallDirection.MISSED, 30), call(2, "01711223344", CallDirection.OUTGOING, 5))
        assertTrue(UnreturnedCalls.compute(calledBack, emptyMap(), now).isEmpty())
        val theyCalledAgain = listOf(call(1, "01711223344", CallDirection.MISSED, 30), call(2, "01711223344", CallDirection.INCOMING, 5))
        assertTrue(UnreturnedCalls.compute(theyCalledAgain, emptyMap(), now).isEmpty())
    }

    @Test
    fun handledBlockedAndOldAreExcluded() {
        val missed = listOf(call(1, "01711223344", CallDirection.MISSED, 30))
        assertTrue(UnreturnedCalls.compute(missed, mapOf("01711223344" to now), now).isEmpty())
        assertTrue(UnreturnedCalls.compute(missed, emptyMap(), now, blocked = setOf("01711223344")).isEmpty())
        val old = listOf(call(1, "01711223344", CallDirection.MISSED, 8 * 24 * 60))
        assertTrue(UnreturnedCalls.compute(old, emptyMap(), now).isEmpty())
        // A NEW missed call after "handled" shows again.
        val again = missed + call(2, "01711223344", CallDirection.MISSED, 1)
        assertEquals(1, UnreturnedCalls.compute(again, mapOf("01711223344" to now - 10 * 60_000), now).size)
    }

    @Test
    fun ageLabels() {
        assertEquals("just now", UnreturnedCalls.ageLabel(now, now))
        assertEquals("12m", UnreturnedCalls.ageLabel(now - 12 * 60_000, now))
        assertEquals("3h", UnreturnedCalls.ageLabel(now - 3 * 3_600_000, now))
        assertEquals("2d", UnreturnedCalls.ageLabel(now - 2 * 86_400_000L, now))
    }

    // =================== Quiet Hours / VIP / repeat caller ===================

    private val overnight = QuietHoursConfig(enabled = true, startMinute = 22 * 60, endMinute = 7 * 60, vipNumbers = setOf("01711223344"))

    @Test
    fun overnightWindowWrapsMidnight() {
        assertTrue(QuietHoursPolicy.isWithin(overnight, 23 * 60))
        assertTrue(QuietHoursPolicy.isWithin(overnight, 2 * 60))
        assertTrue(!QuietHoursPolicy.isWithin(overnight, 7 * 60))
        assertTrue(!QuietHoursPolicy.isWithin(overnight, 12 * 60))
        assertTrue(!QuietHoursPolicy.isWithin(overnight.copy(enabled = false), 23 * 60))
        val daytime = overnight.copy(startMinute = 9 * 60, endMinute = 17 * 60)
        assertTrue(QuietHoursPolicy.isWithin(daytime, 12 * 60))
        assertTrue(!QuietHoursPolicy.isWithin(daytime, 18 * 60))
    }

    @Test
    fun vipAndRepeatCallersRingThrough() {
        val night = 23 * 60
        assertEquals(RingDecision.RING, QuietHoursPolicy.decide(overnight, night, "01711223344", null, now)) // VIP
        assertEquals(RingDecision.SILENT_QUIET_HOURS, QuietHoursPolicy.decide(overnight, night, "01811223344", null, now))
        assertEquals(RingDecision.RING, QuietHoursPolicy.decide(overnight, night, "01811223344", now - 2 * 60_000, now))
        assertEquals(RingDecision.SILENT_QUIET_HOURS, QuietHoursPolicy.decide(overnight, night, "01811223344", now - 5 * 60_000, now))
        val noRepeat = overnight.copy(repeatCallerBreakthrough = false)
        assertEquals(RingDecision.SILENT_QUIET_HOURS, QuietHoursPolicy.decide(noRepeat, night, "01811223344", now - 60_000, now))
        assertEquals(RingDecision.RING, QuietHoursPolicy.decide(overnight, 12 * 60, "01811223344", null, now)) // outside
    }

    @Test
    fun repeatTrackerReturnsPreviousRing() {
        RepeatCallerTracker.clear()
        assertNull(RepeatCallerTracker.recordAndGetPrevious("01811223344", 1_000))
        assertEquals(1_000L, RepeatCallerTracker.recordAndGetPrevious("01811223344", 2_000))
    }

    @Test
    fun formatsTimes() {
        assertEquals("10:00 PM", QuietHoursPolicy.formatMinute(22 * 60))
        assertEquals("7:05 AM", QuietHoursPolicy.formatMinute(7 * 60 + 5))
        assertEquals("12:00 AM", QuietHoursPolicy.formatMinute(0))
    }

    // =================== Spam action ===================

    @Test
    fun spamCanBeSilencedInsteadOfRejected() = runBlocking {
        val spam = CallerIdentity("01911223344", "Loan", BdOperator.BANGLALINK, TrustLevel.HIGH_RISK, LookupSource.CUSTOM_TAG, isSpam = true)
        val decision = ScreeningDecider.decide(
            number = "01911223344",
            isHiddenCallerId = false,
            rules = ScreeningRules(false, emptyList(), SpamAction.SILENCE),
            isBlocked = { false },
            isSavedContact = { false },
            instantMatch = { spam },
        )
        assertEquals(ScreeningVerdict.SILENCE, decision.verdict)
    }

    // =================== Bangla phonetic search ===================

    @Test
    fun transliteratesCommonNames() {
        assertEquals("rahim", BanglaPhonetic.transliterate("রহিম"))
        assertEquals("karim", BanglaPhonetic.transliterate("করিম"))
        assertEquals("abdul", BanglaPhonetic.transliterate("আব্দুল"))
        assertEquals("hasan", BanglaPhonetic.transliterate("হাসান"))
    }

    @Test
    fun latinSpellingVariantsMatch() {
        val keys = BanglaPhonetic.nameKeys("রহিম")
        for (q in listOf("rahim", "rohim", "raheem", "rah")) assertTrue(q, BanglaPhonetic.score(q, keys) > 0)
        assertEquals(0, BanglaPhonetic.score("rana", keys))
        assertTrue(BanglaPhonetic.score("sumon", BanglaPhonetic.nameKeys("সুমন")) > 0)
        assertTrue(BanglaPhonetic.score("abdul", BanglaPhonetic.nameKeys("মোঃ আব্দুল করিম")) > 0)
        assertTrue(BanglaPhonetic.score("karim", BanglaPhonetic.nameKeys("মোঃ আব্দুল করিম")) > 0)
        assertTrue(BanglaPhonetic.nameKeys("Rahim Store").isEmpty()) // Latin names don't get phonetic keys
        // Silent inherent vowel (found on the device): রমজান is said "romjan", not "ramajan".
        assertTrue(BanglaPhonetic.score("romjan", BanglaPhonetic.nameKeys("অচেনা লোক রমজান")) > 0)
        assertTrue(BanglaPhonetic.score("ramzan", BanglaPhonetic.nameKeys("রমজান")) > 0)
        assertTrue(BanglaPhonetic.score("shohag", BanglaPhonetic.nameKeys("সোহাগ")) > 0)
        assertEquals(0, BanglaPhonetic.score("rmn", BanglaPhonetic.nameKeys("রহিম")))
        // Found on the device: "rang" must find রাঙ্গাবালী but not রিওয়ান.
        assertTrue(BanglaPhonetic.score("rang", BanglaPhonetic.nameKeys("রাঙ্গাবালী অভিযোগ কেন্দ্র")) > 0)
        assertTrue(BanglaPhonetic.score("rangabali", BanglaPhonetic.nameKeys("রাঙ্গাবালী")) > 0)
        assertEquals(0, BanglaPhonetic.score("rang", BanglaPhonetic.nameKeys("এম ভি রিওয়ান-৫")))
        assertTrue(BanglaPhonetic.score("riwan", BanglaPhonetic.nameKeys("এম ভি রিওয়ান-৫")) > 0)
    }

    @Test
    fun hybridSearchFindsBengaliNameFromLatinQuery() {
        val acc = ContactAccountSource("Phone", "local", ContactAccountCategory.PHONE, "Phone")
        fun contact(id: Long, name: String) = ContactEntry(
            id, null, name, "0171100000$id", "0171100000$id", BdOperator.GRAMEENPHONE,
            listOf(PhoneNumberItem("0171100000$id", "0171100000$id", "Mobile", BdOperator.GRAMEENPHONE, acc)),
            listOf(acc), emptyList(),
        )
        val contacts = listOf(contact(1, "রহিম উদ্দিন"), contact(2, "করিম"), contact(3, "Rana Ahmed"))
        assertEquals(listOf("রহিম উদ্দিন"), HybridContactSearch.searchContacts(contacts, "rahim").map { it.name })
        assertEquals(listOf("করিম"), HybridContactSearch.searchContacts(contacts, "korim").map { it.name })
        assertEquals(listOf("Rana Ahmed"), HybridContactSearch.searchContacts(contacts, "rana").map { it.name })
    }
}
