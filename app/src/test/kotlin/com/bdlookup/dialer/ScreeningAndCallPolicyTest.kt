package com.bdlookup.dialer

import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.CallDirection
import com.bdlookup.dialer.domain.CallLogEntry
import com.bdlookup.dialer.domain.CallerIdentity
import com.bdlookup.dialer.domain.LookupSource
import com.bdlookup.dialer.domain.OutgoingSimPolicy
import com.bdlookup.dialer.domain.RouteReason
import com.bdlookup.dialer.domain.ScreeningDecider
import com.bdlookup.dialer.domain.ScreeningReason
import com.bdlookup.dialer.domain.ScreeningRules
import com.bdlookup.dialer.domain.ScreeningVerdict
import com.bdlookup.dialer.domain.SimAccountOption
import com.bdlookup.dialer.domain.SpamAction
import com.bdlookup.dialer.domain.TrustLevel
import com.bdlookup.dialer.telecom.OncePerKey
import com.bdlookup.dialer.usecase.CallContext
import com.bdlookup.dialer.usecase.CallDecision
import com.bdlookup.dialer.usecase.PlaceCallUseCase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreeningAndCallPolicyTest {

    // ---------------- ScreeningDecider (table-driven) ----------------

    private val spamIdentity = CallerIdentity("01911223344", "Loan Agent", BdOperator.BANGLALINK, TrustLevel.HIGH_RISK, LookupSource.CUSTOM_TAG, isSpam = true)
    private val contactSpam = spamIdentity.copy(source = LookupSource.CONTACTS)

    private data class Row(
        val name: String,
        val hidden: Boolean = false,
        val blockHidden: Boolean = false,
        val prefixes: List<String> = emptyList(),
        val autoReject: Boolean = false,
        val blocked: Boolean = false,
        val contact: Boolean = false,
        val instant: CallerIdentity? = null,
        val expect: ScreeningVerdict,
        val reason: ScreeningReason,
    )

    private val table = listOf(
        Row("hidden allowed by default", hidden = true, expect = ScreeningVerdict.ALLOW, reason = ScreeningReason.HIDDEN_CALLER_ID),
        Row("hidden rejected when rule on", hidden = true, blockHidden = true, expect = ScreeningVerdict.REJECT, reason = ScreeningReason.HIDDEN_CALLER_ID),
        Row("explicitly blocked contact is rejected", blocked = true, contact = true, expect = ScreeningVerdict.REJECT, reason = ScreeningReason.EXPLICITLY_BLOCKED),
        Row("contact beats prefix rule", contact = true, prefixes = listOf("0191"), expect = ScreeningVerdict.ALLOW, reason = ScreeningReason.SAVED_CONTACT),
        Row("contact beats auto-spam", contact = true, autoReject = true, instant = contactSpam, expect = ScreeningVerdict.ALLOW, reason = ScreeningReason.SAVED_CONTACT),
        Row("prefix rule rejects stranger", prefixes = listOf("+8801911"), expect = ScreeningVerdict.REJECT, reason = ScreeningReason.PREFIX_RULE),
        Row("short legacy prefix ignored", prefixes = listOf("019"), expect = ScreeningVerdict.ALLOW, reason = ScreeningReason.DEFAULT_ALLOW),
        Row("spam tag rejected when auto-reject on", autoReject = true, instant = spamIdentity, expect = ScreeningVerdict.REJECT, reason = ScreeningReason.SPAM),
        Row("spam tag allowed when auto-reject off", instant = spamIdentity, expect = ScreeningVerdict.ALLOW, reason = ScreeningReason.DEFAULT_ALLOW),
        Row("unknown stranger allowed", autoReject = true, expect = ScreeningVerdict.ALLOW, reason = ScreeningReason.DEFAULT_ALLOW),
    )

    @Test
    fun screeningDecisionTable() = runBlocking {
        for (row in table) {
            val decision = ScreeningDecider.decide(
                number = "01911223344",
                isHiddenCallerId = row.hidden,
                rules = ScreeningRules(row.blockHidden, row.prefixes, if (row.autoReject) SpamAction.REJECT else SpamAction.OFF),
                isBlocked = { row.blocked },
                isSavedContact = { row.contact },
                instantMatch = { row.instant },
            )
            assertEquals(row.name, row.expect, decision.verdict)
            assertEquals(row.name, row.reason, decision.reason)
        }
    }

    @Test
    fun screeningIsLazy_contactLookupSkippedWhenBlocked() = runBlocking {
        var contactChecked = false
        ScreeningDecider.decide(
            number = "01911223344",
            isHiddenCallerId = false,
            rules = ScreeningRules(false, emptyList(), SpamAction.OFF),
            isBlocked = { true },
            isSavedContact = { contactChecked = true; false },
            instantMatch = { null },
        )
        assertFalse(contactChecked)
    }

    // ---------------- PlaceCallUseCase ----------------

    private val sim1 = SimAccountOption("h1", "SIM 1 • GP", 1, aliases = setOf("h1", "7"))
    private val sim2 = SimAccountOption("h2", "SIM 2 • Robi", 2, aliases = setOf("h2", "8"))
    private val useCase = PlaceCallUseCase()

    private fun ctx(policy: OutgoingSimPolicy, recents: List<CallLogEntry> = emptyList(), selected: String? = "h1") =
        CallContext(listOf(sim1, sim2), selected, policy, recents, emptyList())

    private fun log(number: String, simAccountId: String?) = CallLogEntry(
        1, number, BdOperator.normalizeBdNumber(number), null, operator = BdOperator.fromNumber(number),
        direction = CallDirection.OUTGOING, timestampMs = 1, durationSeconds = 10, simAccountId = simAccountId,
    )

    @Test
    fun singleSimPlacesImmediately() {
        val d = useCase.decide("01711", null, null, false, CallContext(listOf(sim1), null, OutgoingSimPolicy.ASK_EVERY_TIME, emptyList(), emptyList()))
        assertEquals(CallDecision.Place("01711", "h1", RouteReason.ONLY_SIM), d)
    }

    @Test
    fun explicitAndKeypadSimWin() {
        assertEquals(CallDecision.Place("017", "h2", RouteReason.EXPLICIT), useCase.decide("017", null, "h2", false, ctx(OutgoingSimPolicy.ALWAYS_SIM_1)))
        assertEquals(CallDecision.Place("017", "h1", RouteReason.KEYPAD), useCase.decide("017", null, null, true, ctx(OutgoingSimPolicy.ALWAYS_SIM_2)))
    }

    @Test
    fun alwaysPoliciesAreRespected() {
        assertEquals("h1", (useCase.decide("01711223344", null, null, false, ctx(OutgoingSimPolicy.ALWAYS_SIM_1)) as CallDecision.Place).simId)
        assertEquals("h2", (useCase.decide("01711223344", null, null, false, ctx(OutgoingSimPolicy.ALWAYS_SIM_2)) as CallDecision.Place).simId)
    }

    @Test
    fun smartPolicyUsesLastSimAcrossFormatsAndAliases() {
        // Call log stored the subscription id "8" (alias of SIM 2) for this number in +880 form.
        val recents = listOf(log("+8801711223344", "8"))
        val d = useCase.decide("01711223344", null, null, false, ctx(OutgoingSimPolicy.SMART_LAST_SIM, recents))
        assertEquals(CallDecision.Place("01711223344", "h2", RouteReason.LAST_USED), d)
    }

    @Test
    fun smartPolicyAsksWhenNoHistory() {
        val d = useCase.decide("01711223344", "Rahim", null, false, ctx(OutgoingSimPolicy.SMART_LAST_SIM))
        assertTrue(d is CallDecision.AskSim)
        assertEquals("Rahim", (d as CallDecision.AskSim).request.displayName)
    }

    @Test
    fun askEveryTimeSuggestsLastSim() {
        val recents = listOf(log("01711223344", "h2"))
        val d = useCase.decide("01711223344", null, null, false, ctx(OutgoingSimPolicy.ASK_EVERY_TIME, recents)) as CallDecision.AskSim
        assertEquals("h2", d.request.suggestedSimId)
    }

    @Test
    fun noSubstringSimMatching() {
        // "1" must not match SIM id "h1"/"11" style ids by substring.
        assertEquals(null, useCase.lastUsedSimId("01711223344", listOf(sim1, sim2), listOf(log("01711223344", "1"))))
    }

    @Test
    fun blankNumberIgnored() {
        assertEquals(CallDecision.Ignore, useCase.decide("  ", null, null, false, ctx(OutgoingSimPolicy.SMART_LAST_SIM)))
    }

    // ---------------- Answer guard (M-2) ----------------

    @Test
    fun answerGuardFiresOncePerCall() {
        val guard = OncePerKey<Any>()
        val callA = Any()
        val callB = Any()
        assertTrue(guard.tryMark(callA))
        assertFalse(guard.tryMark(callA)) // swipe + notification Answer at the same time
        assertTrue(guard.tryMark(callB)) // a different call is independent
        guard.forget(callA)
        assertTrue(guard.tryMark(callA)) // after the call is removed the key can be reused
    }
}
