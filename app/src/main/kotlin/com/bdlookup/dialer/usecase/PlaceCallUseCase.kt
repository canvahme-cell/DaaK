package com.bdlookup.dialer.usecase

import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.CallLogEntry
import com.bdlookup.dialer.domain.ContactEntry
import com.bdlookup.dialer.domain.OperatorRouting
import com.bdlookup.dialer.domain.OutgoingSimPolicy
import com.bdlookup.dialer.domain.RouteReason
import com.bdlookup.dialer.domain.SimAccountOption
import com.bdlookup.dialer.domain.SimLabels
import com.bdlookup.dialer.domain.SimPickerRequest

/** What to do when the user taps Call. */
sealed interface CallDecision {
    /** Place the call now; [simId] null = let Telecom use the system default. */
    data class Place(val number: String, val simId: String?, val reason: RouteReason? = null) : CallDecision

    /** Show the SIM picker first. */
    data class AskSim(val request: SimPickerRequest) : CallDecision

    /** Nothing to dial. */
    data object Ignore : CallDecision
}

/** The SIM Smart mode would pick for a number, and why (also drives the keypad hint). */
data class RouteSuggestion(val sim: SimAccountOption, val reason: RouteReason)

/** Inputs needed to choose a SIM: a snapshot, so the decision is a pure function. */
data class CallContext(
    val sims: List<SimAccountOption>,
    val keypadSelectedSimId: String?,
    val policy: OutgoingSimPolicy,
    val recents: List<CallLogEntry>,
    val contacts: List<ContactEntry>,
    /** canonical number → pinned SIM slot (1-based). */
    val pinnedSlots: Map<String, Int> = emptyMap(),
    /** Destination network, MNP-aware when known (cached live carrier); null = use the prefix. */
    val destinationOperator: BdOperator? = null,
    val operatorRoutingEnabled: Boolean = true,
    /** True when the user tapped a SIM chip on the keypad for this number. */
    val keypadSimChosenManually: Boolean = false,
)

/**
 * Chooses the SIM for an outgoing call. Pure and unit-tested.
 *
 * Smart policy order: per-number pinned SIM → operator-smart (on-net) SIM → SIM last used with
 * this number → ask. "Always SIM 1 / SIM 2" are never overridden. "Ask every time" still asks,
 * but pre-selects the Smart suggestion.
 */
class PlaceCallUseCase {

    fun decide(
        rawNumber: String,
        displayName: String?,
        explicitSimId: String?,
        preferKeypadSelectedSim: Boolean,
        context: CallContext,
    ): CallDecision {
        val number = rawNumber.trim()
        if (number.isEmpty()) return CallDecision.Ignore
        val sims = context.sims
        if (sims.size <= 1) return CallDecision.Place(number, explicitSimId ?: sims.firstOrNull()?.id, RouteReason.ONLY_SIM)
        if (explicitSimId != null) return CallDecision.Place(number, explicitSimId, RouteReason.EXPLICIT)

        val suggestion = if (context.policy == OutgoingSimPolicy.SMART_LAST_SIM || context.policy == OutgoingSimPolicy.ASK_EVERY_TIME) {
            suggest(number, context)
        } else {
            null
        }
        if (preferKeypadSelectedSim) {
            // Keypad: the user's own chip tap wins; otherwise Smart may route (pin / on-net).
            val smartOnKeypad = context.policy == OutgoingSimPolicy.SMART_LAST_SIM &&
                !context.keypadSimChosenManually &&
                suggestion != null && suggestion.reason != RouteReason.LAST_USED
            return if (smartOnKeypad) {
                CallDecision.Place(number, suggestion!!.sim.id, suggestion.reason)
            } else {
                CallDecision.Place(number, context.keypadSelectedSimId ?: sims.first().id, RouteReason.KEYPAD)
            }
        }

        return when (context.policy) {
            // "Always SIM n" applies to non-keypad calls and is never overridden by Smart routing.
            OutgoingSimPolicy.ALWAYS_SIM_1 -> CallDecision.Place(number, sims.getOrNull(0)?.id, RouteReason.POLICY)
            OutgoingSimPolicy.ALWAYS_SIM_2 -> CallDecision.Place(number, sims.getOrNull(1)?.id ?: sims.first().id, RouteReason.POLICY)
            OutgoingSimPolicy.SMART_LAST_SIM ->
                if (suggestion != null) {
                    CallDecision.Place(number, suggestion.sim.id, suggestion.reason)
                } else {
                    CallDecision.AskSim(
                        SimPickerRequest(
                            number = number,
                            displayName = labelFor(number, displayName, context.contacts),
                            suggestedSimId = context.keypadSelectedSimId,
                        )
                    )
                }
            OutgoingSimPolicy.ASK_EVERY_TIME -> CallDecision.AskSim(
                SimPickerRequest(
                    number = number,
                    displayName = displayName?.takeIf { it.isNotBlank() } ?: number,
                    suggestedSimId = suggestion?.sim?.id ?: context.keypadSelectedSimId,
                )
            )
        }
    }

    /** Smart-mode suggestion (pinned → on-net operator → last used), or null if none applies. */
    fun suggest(rawNumber: String, context: CallContext): RouteSuggestion? {
        val sims = context.sims
        if (sims.size <= 1) return null
        val key = BdOperator.canonicalKey(rawNumber)
        context.pinnedSlots[key]?.let { slot ->
            sims.firstOrNull { it.slotIndex == slot }?.let { return RouteSuggestion(it, RouteReason.PINNED) }
        }
        if (context.operatorRoutingEnabled) {
            val destination = context.destinationOperator ?: BdOperator.fromNumber(rawNumber)
            OperatorRouting.simForDestination(destination, sims)?.let { return RouteSuggestion(it, RouteReason.OPERATOR_MATCH) }
        }
        lastUsedSimId(rawNumber, sims, context.recents)?.let { id ->
            sims.firstOrNull { it.id == id }?.let { return RouteSuggestion(it, RouteReason.LAST_USED) }
        }
        return null
    }

    /** The SIM last used with this number (exact SIM alias match; never substring guessing). */
    fun lastUsedSimId(rawNumber: String, sims: List<SimAccountOption>, recents: List<CallLogEntry>): String? {
        val key = BdOperator.canonicalKey(rawNumber)
        if (key.isEmpty()) return null
        val match = recents.firstOrNull { entry ->
            entry.simAccountId != null && (entry.normalizedNumber ?: BdOperator.canonicalKey(entry.number)) == key
        } ?: return null
        return SimLabels.resolve(match.simAccountId, sims)?.id
    }

    private fun labelFor(number: String, displayName: String?, contacts: List<ContactEntry>): String {
        displayName?.takeIf { it.isNotBlank() }?.let { return it }
        val key = BdOperator.canonicalKey(number)
        return contacts.firstOrNull { c -> c.digitsList.any { it == key } }?.name ?: number
    }
}
