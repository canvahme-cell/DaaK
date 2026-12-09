package com.bdlookup.dialer.telecom

import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import android.telecom.TelecomManager
import com.bdlookup.dialer.BDDialerApp
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.ScreeningDecider
import com.bdlookup.dialer.domain.ScreeningRules
import com.bdlookup.dialer.domain.ScreeningVerdict
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs at the earliest signalling moment of an INCOMING call (before CSFB drops mobile data).
 *
 * Decision order (all local, inside a hard time budget):
 * 1. Private / unknown caller-ID → reject if the user enabled that rule.
 * 2. Number explicitly in `blocked_numbers` → reject (even if it is a saved contact).
 * 3. Saved contact → always allow. Prefix rules and auto-spam NEVER block contacts.
 * 4. Prefix rules (≥4 digits, national form) → reject.
 * 5. Auto-reject high-risk spam (user/cached spam marks only) → reject.
 * Otherwise allow, and start the shared pre-ring live lookup in the application scope so it keeps
 * running after Telecom unbinds this service.
 */
class IncomingCallScreeningService : CallScreeningService() {
    private val screeningScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onScreenCall(callDetails: Call.Details) {
        val app = application as? BDDialerApp
        if (app == null) {
            respondToCall(callDetails, allow())
            return
        }

        // Only incoming calls are screened; numbers the user dials are never inspected or sent upstream.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            callDetails.callDirection != Call.Details.DIRECTION_INCOMING
        ) {
            respondToCall(callDetails, allow())
            return
        }

        val prefs = app.container.preferences
        val number = callDetails.handle?.schemeSpecificPart.orEmpty()
        val presentation = callDetails.handlePresentation
        val isHiddenCallerId = number.isBlank() ||
            presentation == TelecomManager.PRESENTATION_RESTRICTED ||
            presentation == TelecomManager.PRESENTATION_UNKNOWN ||
            presentation == TelecomManager.PRESENTATION_PAYPHONE

        val repository = app.container.lookupRepository
        val rules = ScreeningRules(
            blockHiddenCallerId = prefs.blockUnknownPrivate.value,
            blockedPrefixes = prefs.blockedPrefixes.value,
            spamAction = prefs.spamAction.value,
        )
        screeningScope.launch {
            val verdict = runCatching {
                withTimeoutOrNull(DECISION_BUDGET_MS) {
                    ScreeningDecider.decide(
                        number = number,
                        isHiddenCallerId = isHiddenCallerId,
                        rules = rules,
                        isBlocked = { repository.isBlocked(number) },
                        isSavedContact = { repository.isSavedContact(number) },
                        instantMatch = { repository.getInstantMatch(number) },
                    ).verdict
                } ?: ScreeningVerdict.ALLOW // fail open: never block a call because a check was slow
            }.getOrDefault(ScreeningVerdict.ALLOW)
            val shouldReject = verdict == ScreeningVerdict.REJECT

            respondToCall(
                callDetails,
                when (verdict) {
                    ScreeningVerdict.REJECT -> reject()
                    ScreeningVerdict.SILENCE -> silence()
                    ScreeningVerdict.ALLOW -> allow()
                },
            )
            if (shouldReject || isHiddenCallerId || BdOperator.normalizeBdNumber(number) == null) return@launch

            // Pre-ring lookup in the application scope (shared with DialerInCallService).
            app.appScope.launch {
                val resolved = runCatching { repository.lookupForIncomingCall(number) }.getOrNull() ?: return@launch
                CallManager.updateLookupResult(number, isLookingUp = false, identity = resolved)
                if (!CallManager.isDefaultDialer(app)) {
                    CallNotificationHelper.showPreRingCallerBanner(app, number, resolved)
                }
            }
        }
    }

    private fun allow(): CallResponse = CallResponse.Builder().build()

    /** Spam the user chose to silence: it still shows and lands in the call log, but never rings. */
    private fun silence(): CallResponse = CallResponse.Builder().apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) setSilenceCall(true)
    }.build()

    private fun reject(): CallResponse = CallResponse.Builder()
        .setDisallowCall(true)
        .setRejectCall(true)
        .setSkipNotification(true)
        .build()

    override fun onDestroy() {
        super.onDestroy()
        screeningScope.cancel()
    }

    private companion object {
        /** Telecom allows ~5 s; stay well inside it and fail open (allow) on timeout. */
        const val DECISION_BUDGET_MS = 1_500L
    }
}
