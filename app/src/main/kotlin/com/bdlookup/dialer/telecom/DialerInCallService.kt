package com.bdlookup.dialer.telecom

import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.telecom.CallEndpoint
import androidx.annotation.RequiresApi
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.util.Log
import com.bdlookup.dialer.BDDialerApp
import java.util.Calendar
import com.bdlookup.dialer.domain.SpamAction
import com.bdlookup.dialer.domain.ScreeningDecider
import com.bdlookup.dialer.domain.RingDecision
import com.bdlookup.dialer.domain.RepeatCallerTracker
import com.bdlookup.dialer.domain.QuietHoursPolicy
import com.bdlookup.dialer.domain.QuietHoursConfig
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.IncomingCallStyle
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.IdentityHashMap

class DialerInCallService : InCallService() {
    // A failing lookup must never take the process (and the live call UI) down.
    private val crashGuard = CoroutineExceptionHandler { _, error ->
        Log.w(TAG, "In-call background task failed: ${error.javaClass.simpleName}")
    }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + crashGuard)
    private lateinit var ringtoneController: InCallRingtoneController
    private lateinit var proximity: ProximityScreenController

    // All maps are touched on the main thread only (Telecom callbacks + Main dispatcher).
    private val lastStateByCall = IdentityHashMap<Call, Int>()

    /** Calls whose ringing notification already peeked once (M-3: alert once per call). */
    private val alertedCalls = OncePerKey<Call>()

    private val app: BDDialerApp? get() = application as? BDDialerApp

    private val callCallback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            val prevState = lastStateByCall[call] ?: Call.STATE_NEW
            lastStateByCall[call] = state

            CallManager.updateCallState(call, state)
            if (prevState == Call.STATE_RINGING && state != Call.STATE_RINGING) {
                ringtoneController.stopRinging()
            }

            val hapticsEnabled = app?.container?.preferences?.callStateHapticsEnabled?.value ?: true
            if (hapticsEnabled) {
                val movedToActive = state == Call.STATE_ACTIVE && prevState in CONNECTING_STATES
                if (movedToActive) {
                    ringtoneController.vibrateOnCallAnswered()
                } else if (state == Call.STATE_DISCONNECTED && prevState != Call.STATE_DISCONNECTED) {
                    ringtoneController.vibrateOnCallEnded()
                }
            }
            refreshCallNotification()
        }
    }

    override fun onCreate() {
        super.onCreate()
        ringtoneController = InCallRingtoneController(this)
        proximity = ProximityScreenController(this)
        CallManager.attachService(this)
        CallNotificationHelper.ensureChannels(this)
        // Proximity follows the call state + audio route for the whole life of the call.
        serviceScope.launch {
            CallManager.activeCallState.collect { proximity.update(it) }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        ringtoneController.stopRinging()
        proximity.release()
        CallManager.detachService()
        serviceScope.cancel()
    }

    fun stopRinger() {
        ringtoneController.stopRinging()
    }

    /**
     * Telecom calls this when the user presses power / volume while ringing. Because we declare
     * IN_CALL_SERVICE_RINGING, silencing is our job.
     */
    override fun onSilenceRinger() {
        super.onSilenceRinger()
        CallManager.silenceRinger()
    }

    @Deprecated("Deprecated in Java")
    override fun onCallAudioStateChanged(audioState: CallAudioState) {
        @Suppress("DEPRECATION")
        super.onCallAudioStateChanged(audioState)
        CallManager.updateAudioState(audioState)
    }

    /**
     * Android 14+ reports audio routing through call endpoints; mirror it so the proximity sensor
     * and the speaker/Bluetooth buttons always see the real route.
     */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun onCallEndpointChanged(callEndpoint: CallEndpoint) {
        super.onCallEndpointChanged(callEndpoint)
        val route = when (callEndpoint.endpointType) {
            CallEndpoint.TYPE_SPEAKER -> CallAudioState.ROUTE_SPEAKER
            CallEndpoint.TYPE_BLUETOOTH -> CallAudioState.ROUTE_BLUETOOTH
            CallEndpoint.TYPE_WIRED_HEADSET -> CallAudioState.ROUTE_WIRED_HEADSET
            else -> CallAudioState.ROUTE_EARPIECE
        }
        CallManager.updateAudioRoute(route)
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        call.registerCallback(callCallback)
        val rawNumber = call.rawNumber
        val initialState = call.stateCompat
        val isIncoming = call.isIncomingCompat(initialState)
        lastStateByCall[call] = initialState
        val app = app

        val isCallWaiting = initialState == Call.STATE_RINGING && CallManager.hasOtherLiveCall(call)

        // Name resolution for EVERY call: contacts + on-device cache, no network. The online lookup
        // stays strictly incoming-only, so numbers the user dials are never sent upstream.
        val canResolve = rawNumber.isNotBlank() && app != null
        CallManager.addCall(call, isLookingUp = canResolve && isIncoming)

        if (initialState == Call.STATE_RINGING) {
            if (isCallWaiting) {
                ringtoneController.startCallWaitingTone()
            } else {
                startRingingRespectingDnd(call, rawNumber)
            }
        }

        // Heads-up / full-screen-intent notification goes out immediately; it is the fallback if
        // the OEM blocks the direct activity launch below.
        refreshCallNotification()

        if (!isCallWaiting) {
            serviceScope.launch {
                // Usage-stats query runs off the main thread.
                val openFullScreen = withContext(Dispatchers.IO) { shouldPresentFullScreen(initialState, app) }
                if (openFullScreen && (initialState != Call.STATE_RINGING || call.stateCompat == Call.STATE_RINGING)) {
                    launchInCallUi()
                }
            }
        }

        if (canResolve) {
            val repository = app!!.container.lookupRepository
            serviceScope.launch {
                val local = runCatching { repository.getInstantMatch(rawNumber) }.getOrNull()
                if (local != null || !isIncoming) {
                    CallManager.updateLookupResult(rawNumber, isLookingUp = false, identity = local)
                    refreshCallNotification()
                }
                if (local == null && isIncoming) {
                    val resolved = runCatching {
                        // Shared in-flight request with the screening service; runs in the app scope.
                        repository.lookupForIncomingCall(rawNumber)
                    }.getOrNull()
                    CallManager.updateLookupResult(rawNumber, isLookingUp = false, identity = resolved)
                    refreshCallNotification()
                }
            }
        }
    }

    private fun launchInCallUi() {
        val intent = Intent(this, InCallActivity::class.java).apply {
            action = InCallActivity.ACTION_SHOW
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        }
        runCatching { startActivity(intent) }
            .onFailure { Log.w(TAG, "Direct call-screen launch blocked: ${it.javaClass.simpleName}") }
    }

    /**
     * Decides whether this incoming call actually rings:
     * 1. Spam the user chose to *silence* never rings (still shown, still logged).
     * 2. Quiet Hours silence everyone except VIPs and repeat callers (same number within 3 min).
     * 3. Otherwise the system Do Not Disturb rules apply; VIPs ring through those too.
     */
    private fun startRingingRespectingDnd(call: Call, rawNumber: String) {
        val container = app?.container
        val prefs = container?.preferences
        val customRingtone = prefs?.customRingtoneUri?.value
        val key = BdOperator.canonicalKey(rawNumber)
        val now = System.currentTimeMillis()
        val previousRing = RepeatCallerTracker.recordAndGetPrevious(key, now)
        serviceScope.launch {
            val (isContact, isStarred) = withContext(Dispatchers.IO) { ringtoneController.contactStatus(rawNumber) }
            // The call may have been answered/rejected while we checked.
            if (call.stateCompat != Call.STATE_RINGING) return@launch

            if (prefs?.spamAction?.value == SpamAction.SILENCE && !isContact && container != null) {
                val instant = withContext(Dispatchers.IO) {
                    runCatching { container.lookupRepository.getInstantMatch(rawNumber) }.getOrNull()
                }
                if (ScreeningDecider.isSpam(instant)) {
                    CallManager.silenceRinger()
                    return@launch
                }
            }

            val quiet = prefs?.quietHours?.value ?: QuietHoursConfig()
            val isVip = key.isNotEmpty() && key in quiet.vipNumbers
            val calendar = Calendar.getInstance()
            val minuteOfDay = calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)
            if (QuietHoursPolicy.decide(quiet, minuteOfDay, key, previousRing, now) == RingDecision.SILENT_QUIET_HOURS) {
                CallManager.silenceRinger() // the call still shows; it just doesn't ring
                return@launch
            }
            if (isVip || ringtoneController.shouldRing(call.details?.handle, isContact, isStarred)) {
                ringtoneController.startRinging(customRingtone)
            }
        }
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        call.unregisterCallback(callCallback)
        val lastState = lastStateByCall.remove(call)
        alertedCalls.forget(call)
        if (lastState == Call.STATE_RINGING || CallManager.liveCallCount() <= 1) {
            ringtoneController.stopRinging()
        }
        if (lastState != null && lastState != Call.STATE_DISCONNECTED) {
            val hapticsEnabled = app?.container?.preferences?.callStateHapticsEnabled?.value ?: true
            if (hapticsEnabled) ringtoneController.vibrateOnCallEnded()
        }
        CallManager.removeCall(call)
        refreshCallNotification()
    }

    /**
     * Re-posts the single call notification for whichever call is on screen, or cancels it when no
     * call is left. One call ending no longer removes the notification of a call that is still live.
     */
    fun refreshCallNotification() {
        val current = CallManager.activeCallState.value
        val liveCalls = calls.filter { it.stateCompat != Call.STATE_DISCONNECTED }
        if (current == null || liveCalls.isEmpty()) {
            CallNotificationHelper.cancelCallNotification(this)
            return
        }
        val ringing = liveCalls.lastOrNull { it.stateCompat == Call.STATE_RINGING }
        val isUiVisible = app?.isInCallUiVisible == true
        val highPriority = ringing != null && !isUiVisible
        // tryMark returns true only on the first high-priority post for this ringing call.
        val alreadyAlerted = ringing != null && !(highPriority && alertedCalls.tryMark(ringing))
        CallNotificationHelper.showIncomingOrOngoingCallNotification(
            context = this,
            callState = ringing?.stateCompat ?: current.state,
            number = ringing?.rawNumber ?: current.number,
            identity = ringing?.let { CallManager.identityFor(it) } ?: current.identity,
            isLookingUp = current.isLookingUp,
            // A ringing call the user isn't looking at gets the high-importance popup / full-screen intent.
            showHeadsUpPopup = highPriority,
            alreadyAlerted = alreadyAlerted,
        )
    }

    private fun shouldPresentFullScreen(callState: Int, app: BDDialerApp?): Boolean {
        if (callState != Call.STATE_RINGING) return true
        val style = app?.container?.preferences?.incomingCallStyle?.value ?: IncomingCallStyle.SMART
        if (style == IncomingCallStyle.ALWAYS_FULLSCREEN) return true

        val keyguard = getSystemService(KeyguardManager::class.java)
        val power = getSystemService(PowerManager::class.java)
        val isLockedOrScreenOff = keyguard?.isKeyguardLocked == true || power?.isInteractive == false
        if (isLockedOrScreenOff || app?.isAppInForeground == true) return true
        // Play-safe choice that needs no Usage access: always the popup while unlocked.
        if (style == IncomingCallStyle.POPUP_WHEN_UNLOCKED) return false

        // Unlocked: full screen on the Home screen, heads-up popup only inside another app.
        // Without "Usage access" we can't tell Home from other apps, so we keep the popup.
        return ForegroundAppDetector.isHomeScreenInForeground(this) == true
    }

    private companion object {
        const val TAG = "DialerInCallService"
        val CONNECTING_STATES = setOf(Call.STATE_DIALING, Call.STATE_CONNECTING, Call.STATE_RINGING, Call.STATE_NEW)
    }
}
