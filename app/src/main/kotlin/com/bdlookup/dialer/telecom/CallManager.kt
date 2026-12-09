package com.bdlookup.dialer.telecom

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.CallSummaryEvent
import com.bdlookup.dialer.domain.CallerIdentity
import com.bdlookup.dialer.domain.OperatorRouting
import com.bdlookup.dialer.domain.SimAccountOption
import com.bdlookup.dialer.domain.SimLabels
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap

data class ActiveCallUiState(
    val number: String,
    val normalizedNumber: String?,
    val operator: BdOperator,
    val state: Int,
    val connectTimeMillis: Long,
    val isMuted: Boolean,
    val audioRoute: Int,
    val supportedAudioRoutes: Int,
    val isLookingUp: Boolean,
    val identity: CallerIdentity?,
    val simLabel: String? = null,
    val isRingerSilenced: Boolean = false,
    val hasSecondCall: Boolean = false,
    val secondCallLabel: String? = null,
    val canMergeCalls: Boolean = false,
) {
    override fun toString(): String = "ActiveCallUiState(state=$state, lookingUp=$isLookingUp, second=$hasSecondCall)"
}

/**
 * Single source of truth for live calls.
 *
 * Threading: every mutable field below is confined to the main thread. Telecom delivers its
 * callbacks there; anything arriving from a background coroutine is re-posted with [onMain].
 */
object CallManager {
    private val _activeCallState = MutableStateFlow<ActiveCallUiState?>(null)
    val activeCallState: StateFlow<ActiveCallUiState?> = _activeCallState.asStateFlow()

    private val _lastEndedCallSummary = MutableStateFlow<CallSummaryEvent?>(null)
    val lastEndedCallSummary: StateFlow<CallSummaryEvent?> = _lastEndedCallSummary.asStateFlow()

    private val mainHandler = Handler(Looper.getMainLooper())

    // ---- main-thread confined ----
    private val activeCalls = mutableListOf<Call>()
    private val wasIncomingByCall = IdentityHashMap<Call, Boolean>()
    private val wasActiveByCall = IdentityHashMap<Call, Boolean>()
    private val identityByCall = IdentityHashMap<Call, CallerIdentity?>()
    private val lookingUpByCall = IdentityHashMap<Call, Boolean>()
    private var primaryCall: Call? = null
    private var inCallService: DialerInCallService? = null
    private var lastNonSpeakerRoute: Int = CallAudioState.ROUTE_WIRED_OR_EARPIECE
    private var ringerSilenced = false
    private val answerRequested = OncePerKey<Call>()

    // ---- thread-safe ----
    private val simHandleCache = ConcurrentHashMap<String, PhoneAccountHandle>()

    @Volatile
    private var simAccountsCache: List<SimAccountOption> = emptyList()

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    /** Applies a freshly saved tag / contact identity to the post-call summary sheet if it matches. */
    fun updateLastEndedIdentity(canonicalNumber: String, identity: CallerIdentity) {
        val summary = _lastEndedCallSummary.value ?: return
        if (BdOperator.canonicalKey(summary.number) != canonicalNumber) return
        _lastEndedCallSummary.value = summary.copy(
            displayName = identity.name,
            identity = identity,
            operator = identity.operator,
            photoUri = summary.photoUri ?: identity.photoUri,
        )
    }

    fun clearLastEndedCallSummary() {
        _lastEndedCallSummary.value = null
    }

    fun cachedSimAccounts(): List<SimAccountOption> = simAccountsCache

    fun attachService(service: DialerInCallService) = onMain {
        inCallService = service
    }

    fun detachService() = onMain {
        inCallService = null
        activeCalls.clear()
        wasIncomingByCall.clear()
        wasActiveByCall.clear()
        identityByCall.clear()
        lookingUpByCall.clear()
        primaryCall = null
        ringerSilenced = false
        answerRequested.clear()
        _activeCallState.value = null
    }

    /** Calls other than [call] that are still alive (used for call-waiting decisions). */
    fun hasOtherLiveCall(call: Call): Boolean = activeCalls.any {
        it !== call && it.stateCompat != Call.STATE_DISCONNECTED && it.stateCompat != Call.STATE_RINGING
    }

    fun liveCallCount(): Int = activeCalls.size

    fun addCall(call: Call, isLookingUp: Boolean = false, identity: CallerIdentity? = null) = onMain {
        if (call !in activeCalls) activeCalls.add(call)
        val initState = call.stateCompat
        wasIncomingByCall[call] = call.isIncomingCompat(initState)
        if (initState == Call.STATE_ACTIVE) wasActiveByCall[call] = true
        if (identity != null) identityByCall[call] = identity
        lookingUpByCall[call] = isLookingUp
        if (initState == Call.STATE_RINGING) ringerSilenced = false
        primaryCall = call
        publishState()
    }

    fun removeCall(call: Call) = onMain {
        val wasIncoming = wasIncomingByCall.remove(call) ?: false
        val wasActive = wasActiveByCall.remove(call) ?: false
        val savedIdentity = identityByCall.remove(call)
        lookingUpByCall.remove(call)
        answerRequested.forget(call)
        val rawNumber = call.rawNumber
        val connectTime = call.details?.connectTimeMillis ?: 0L
        val durationSec = if (wasActive && connectTime > 0L) {
            ((System.currentTimeMillis() - connectTime) / 1000L).coerceAtLeast(1L)
        } else {
            0L
        }
        if (rawNumber.isNotBlank()) {
            _lastEndedCallSummary.value = CallSummaryEvent(
                number = rawNumber,
                normalizedNumber = BdOperator.normalizeBdNumber(rawNumber),
                displayName = savedIdentity?.name ?: rawNumber,
                photoUri = savedIdentity?.photoUri,
                operator = savedIdentity?.operator ?: BdOperator.fromNumber(rawNumber),
                durationSeconds = durationSec,
                wasIncoming = wasIncoming,
                wasMissedOrRejected = !wasActive && wasIncoming,
                simLabel = resolveSimLabelForCall(call),
                identity = savedIdentity,
            )
        }

        activeCalls.remove(call)
        if (primaryCall === call) {
            primaryCall = activeCalls.lastOrNull { it.stateCompat == Call.STATE_ACTIVE } ?: activeCalls.lastOrNull()
        }
        if (primaryCall == null) {
            _activeCallState.value = null
        } else {
            publishState()
        }
    }

    fun updateCallState(call: Call, state: Int) = onMain {
        if (state == Call.STATE_ACTIVE) {
            wasActiveByCall[call] = true
            // The call the user just answered/resumed becomes the one shown on screen.
            if (call !== primaryCall && call in activeCalls) primaryCall = call
        }
        if (state == Call.STATE_RINGING) ringerSilenced = false
        publishState()
    }

    fun updateAudioState(audioState: CallAudioState) = onMain {
        if (audioState.route != CallAudioState.ROUTE_SPEAKER) lastNonSpeakerRoute = audioState.route
        val existing = _activeCallState.value ?: return@onMain
        _activeCallState.value = existing.copy(
            isMuted = audioState.isMuted,
            audioRoute = audioState.route,
            supportedAudioRoutes = audioState.supportedRouteMask,
        )
    }

    fun updateAudioRoute(route: Int) = onMain {
        if (route != CallAudioState.ROUTE_SPEAKER) lastNonSpeakerRoute = route
        val existing = _activeCallState.value ?: return@onMain
        if (existing.audioRoute != route) _activeCallState.value = existing.copy(audioRoute = route)
    }

    /** May be called from any thread (lookups finish on IO); applied on the main thread. */
    fun updateLookupResult(number: String, isLookingUp: Boolean, identity: CallerIdentity?) = onMain {
        val incomingKey = BdOperator.canonicalKey(number)
        if (incomingKey.isEmpty()) return@onMain
        var touched = false
        activeCalls.forEach { call ->
            if (BdOperator.canonicalKey(call.rawNumber) == incomingKey) {
                if (identity != null) identityByCall[call] = identity
                lookingUpByCall[call] = isLookingUp
                touched = true
            }
        }
        if (touched) publishState()
    }

    fun identityFor(call: Call): CallerIdentity? = identityByCall[call]

    private fun publishState() {
        val call = primaryCall ?: return
        val rawNumber = call.rawNumber
        val audio = inCallService?.callAudioState
        val secondCall = activeCalls.firstOrNull { it !== call }
        val identity = identityByCall[call]
        _activeCallState.value = ActiveCallUiState(
            number = rawNumber.ifBlank { "Private Number" },
            normalizedNumber = BdOperator.normalizeBdNumber(rawNumber),
            operator = identity?.operator ?: BdOperator.fromNumber(rawNumber),
            state = call.stateCompat,
            connectTimeMillis = call.details?.connectTimeMillis ?: 0L,
            isMuted = audio?.isMuted ?: false,
            audioRoute = audio?.route ?: CallAudioState.ROUTE_EARPIECE,
            supportedAudioRoutes = audio?.supportedRouteMask ?: (CallAudioState.ROUTE_EARPIECE or CallAudioState.ROUTE_SPEAKER),
            isLookingUp = lookingUpByCall[call] == true && identity == null,
            identity = identity,
            simLabel = resolveSimLabelForCall(call),
            isRingerSilenced = ringerSilenced,
            hasSecondCall = secondCall != null,
            secondCallLabel = secondCall?.let { identityByCall[it]?.name ?: it.rawNumber.ifBlank { "Private Number" } },
            canMergeCalls = secondCall != null && (
                call.details?.can(Call.Details.CAPABILITY_MERGE_CONFERENCE) == true ||
                    secondCall.details?.can(Call.Details.CAPABILITY_MERGE_CONFERENCE) == true
                ),
        )
    }

    private fun resolveSimLabelForCall(call: Call): String? {
        val handleId = call.details?.accountHandle?.id ?: return null
        if (simAccountsCache.isEmpty()) inCallService?.let { getSimAccounts(it) }
        return SimLabels.resolve(handleId, simAccountsCache)?.label
    }

    private fun ringingCall(): Call? = activeCalls.lastOrNull { it.stateCompat == Call.STATE_RINGING }

    fun answer() = onMain {
        inCallService?.stopRinger()
        val target = ringingCall() ?: return@onMain
        // One answer request per call: swipe + notification "Answer" (or a double tap) must not race.
        if (answerRequested.tryMark(target)) target.answer(VideoProfile.STATE_AUDIO_ONLY)
    }

    /** Declines the ringing call if there is one, otherwise hangs up the call on screen. */
    fun rejectOrDisconnect() = onMain {
        inCallService?.stopRinger()
        val ringing = ringingCall()
        if (ringing != null) {
            ringing.reject(false, null)
        } else {
            primaryCall?.disconnect()
        }
    }

    fun rejectWithSms(message: String) = onMain {
        inCallService?.stopRinger()
        ringingCall()?.reject(true, message)
    }

    fun silenceRinger() = onMain {
        inCallService?.stopRinger()
        ringerSilenced = true
        _activeCallState.value = _activeCallState.value?.copy(isRingerSilenced = true)
    }

    fun refreshSilentNotificationIfVisible() = onMain {
        inCallService?.refreshCallNotification()
    }

    fun toggleMute() = onMain {
        val service = inCallService ?: return@onMain
        service.setMuted(!(service.callAudioState?.isMuted ?: false))
    }

    fun setAudioRoute(route: Int) = onMain {
        inCallService?.setAudioRoute(route)
    }

    /** Speaker off returns to Bluetooth when that was the previous route, else earpiece/wired. */
    fun toggleSpeaker() = onMain {
        val service = inCallService ?: return@onMain
        val audio = service.callAudioState
        val currentRoute = audio?.route ?: CallAudioState.ROUTE_EARPIECE
        val nextRoute = if (currentRoute == CallAudioState.ROUTE_SPEAKER) {
            val btAvailable = (audio?.supportedRouteMask ?: 0) and CallAudioState.ROUTE_BLUETOOTH != 0
            if (lastNonSpeakerRoute == CallAudioState.ROUTE_BLUETOOTH && btAvailable) {
                CallAudioState.ROUTE_BLUETOOTH
            } else {
                CallAudioState.ROUTE_WIRED_OR_EARPIECE
            }
        } else {
            CallAudioState.ROUTE_SPEAKER
        }
        service.setAudioRoute(nextRoute)
    }

    fun toggleHold() = onMain {
        val call = primaryCall ?: return@onMain
        when (call.stateCompat) {
            Call.STATE_HOLDING -> call.unhold()
            Call.STATE_ACTIVE -> call.hold()
        }
    }

    /** Holds the call on screen and resumes the other one, keeping each call's identity. */
    fun swapCalls() = onMain {
        if (activeCalls.size < 2) return@onMain
        val current = primaryCall ?: return@onMain
        val other = activeCalls.firstOrNull { it !== current } ?: return@onMain
        current.hold()
        other.unhold()
        primaryCall = other
        publishState()
    }

    fun mergeCalls() = onMain {
        val call = primaryCall ?: return@onMain
        val other = activeCalls.firstOrNull { it !== call } ?: return@onMain
        if (call.details?.can(Call.Details.CAPABILITY_MERGE_CONFERENCE) == true && call.children.isNotEmpty()) {
            call.mergeConference()
        } else {
            call.conference(other)
        }
    }

    /** DTMF is held for as long as the key is pressed; call [stopDtmf] on release. */
    fun startDtmf(digit: Char) = onMain {
        primaryCall?.playDtmfTone(digit)
    }

    fun stopDtmf() = onMain {
        primaryCall?.stopDtmfTone()
    }

    /**
     * Enumerates call-capable SIMs with their *physical* slot and carrier from SubscriptionManager.
     * Each SIM carries every id it may appear under (handle id, subscription id, ICCID) so call-log
     * rows are matched exactly instead of by substring.
     */
    @SuppressLint("MissingPermission")
    fun getSimAccounts(context: Context): List<SimAccountOption> {
        val hasPhoneState = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPhoneState) return emptyList()

        val telecom = context.getSystemService(TelecomManager::class.java) ?: return emptyList()
        val result = runCatching {
            val subs: List<SubscriptionInfo> = context.getSystemService(SubscriptionManager::class.java)
                ?.activeSubscriptionInfoList.orEmpty()
            val telephony = context.getSystemService(TelephonyManager::class.java)
            val handles = telecom.callCapablePhoneAccounts
            handles.mapIndexed { idx, handle ->
                val sub = matchSubscription(handle, subs, telephony, handles.size)
                val slot = sub?.simSlotIndex?.takeIf { it >= 0 }?.plus(1) ?: (idx + 1)
                val accountLabel = runCatching { telecom.getPhoneAccount(handle)?.label?.toString() }.getOrNull()
                val carrier = SimLabels.cleanCarrier(sub?.carrierName?.toString())
                    ?: SimLabels.cleanCarrier(sub?.displayName?.toString())
                    ?: SimLabels.cleanCarrier(accountLabel)
                simHandleCache[handle.id] = handle
                val aliases = buildSet {
                    add(handle.id)
                    sub?.subscriptionId?.let { add(it.toString()) }
                    sub?.iccId?.takeIf { it.isNotBlank() }?.let { add(it) }
                }
                SimAccountOption(
                    id = handle.id,
                    label = SimLabels.buildLabel(slot, carrier),
                    slotIndex = slot,
                    carrierName = carrier,
                    aliases = aliases,
                    operator = sub?.let { simOperatorOf(it) } ?: BdOperator.fromCarrierName(carrier),
                )
            }.sortedBy { it.slotIndex }
        }.getOrDefault(emptyList())
        simAccountsCache = result
        return result
    }

    private fun simOperatorOf(sub: SubscriptionInfo): BdOperator? {
        val (mcc, mnc) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            sub.mccString to sub.mncString
        } else {
            @Suppress("DEPRECATION")
            sub.mcc.toString() to sub.mnc.toString()
        }
        return OperatorRouting.operatorFromMccMnc(mcc, mnc) ?: BdOperator.fromCarrierName(sub.carrierName?.toString())
    }

    @SuppressLint("MissingPermission")
    private fun matchSubscription(
        handle: PhoneAccountHandle,
        subs: List<SubscriptionInfo>,
        telephony: TelephonyManager?,
        handleCount: Int,
    ): SubscriptionInfo? {
        if (subs.isEmpty()) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && telephony != null) {
            val subId = runCatching { telephony.getSubscriptionId(handle) }.getOrNull()
            subs.firstOrNull { it.subscriptionId == subId }?.let { return it }
        }
        val id = handle.id
        subs.firstOrNull { it.subscriptionId.toString() == id }?.let { return it }
        subs.firstOrNull { !it.iccId.isNullOrBlank() && it.iccId.equals(id, ignoreCase = true) }?.let { return it }
        // Some OEMs drop the ICCID's trailing check digit / 'F' padding; compare the stable 18-digit body.
        subs.firstOrNull { sub ->
            val icc = sub.iccId.orEmpty()
            icc.length >= 18 && id.length >= 18 && icc.take(18).equals(id.take(18), ignoreCase = true)
        }?.let { return it }
        return if (subs.size == 1 && handleCount == 1) subs.first() else null
    }

    fun placeCall(context: Context, rawNumber: String, simAccountId: String? = null) {
        val cleaned = rawNumber.trim()
        if (cleaned.isEmpty()) return
        val uri = Uri.fromParts("tel", cleaned, null)
        val hasCallPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE,
        ) == PackageManager.PERMISSION_GRANTED

        if (hasCallPermission) {
            val telecom = context.getSystemService(TelecomManager::class.java)
            if (telecom != null) {
                val extras = Bundle().apply {
                    simAccountId?.let { simHandleCache[it] }?.let { handle ->
                        putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, handle)
                    }
                }
                val placed = runCatching { telecom.placeCall(uri, extras) }.isSuccess
                if (placed) return
            }
        }

        val dialIntent = Intent(Intent.ACTION_DIAL, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(dialIntent) }
    }

    fun isDefaultDialer(context: Context): Boolean {
        val telecom = context.getSystemService(TelecomManager::class.java) ?: return false
        return telecom.defaultDialerPackage == context.packageName
    }

    fun isCallScreeningHeld(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true
        val roleManager = context.getSystemService(RoleManager::class.java) ?: return false
        return roleManager.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
    }

    fun buildDefaultDialerIntent(activity: Activity): Intent? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = activity.getSystemService(RoleManager::class.java) ?: return null
            if (roleManager.isRoleAvailable(RoleManager.ROLE_DIALER) &&
                !roleManager.isRoleHeld(RoleManager.ROLE_DIALER)
            ) {
                return roleManager.createRequestRoleIntent(RoleManager.ROLE_DIALER)
            }
            return null
        }
        return Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).apply {
            putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, activity.packageName)
        }
    }

    fun buildCallScreeningIntent(activity: Activity): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val roleManager = activity.getSystemService(RoleManager::class.java) ?: return null
        if (roleManager.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) &&
            !roleManager.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
        ) {
            return roleManager.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING)
        }
        return null
    }
}
