package com.bdlookup.dialer.telecom

import android.content.Context
import android.os.PowerManager
import android.telecom.Call
import android.telecom.CallAudioState
import android.util.Log

/**
 * Turns the screen off while the phone is held to the ear.
 *
 * Owned by [DialerInCallService] (which lives exactly as long as there are calls) instead of
 * InCallActivity. The activity-owned lock was intermittent: when the proximity sensor blanked the
 * screen the activity was stopped, its lifecycle-aware state collection paused, and later state /
 * route changes were never applied; answering from the notification also skipped the activity.
 */
class ProximityScreenController(context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val supported = power?.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK) == true
    private var wakeLock: PowerManager.WakeLock? = null

    /** Apply the latest call state. Safe to call often; it only acts on changes. */
    fun update(state: ActiveCallUiState?) {
        if (shouldHold(state?.state, state?.audioRoute)) acquire() else release()
    }

    fun release() {
        val lock = wakeLock ?: return
        // Wait for the phone to leave the ear before turning the screen back on.
        if (lock.isHeld) runCatching { lock.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY) }
        wakeLock = null
    }

    private fun acquire() {
        if (!supported || wakeLock?.isHeld == true) return
        wakeLock = runCatching {
            power!!.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "BDDialer:InCallProximity").apply {
                setReferenceCounted(false)
                acquire(MAX_HOLD_MS)
            }
        }.onFailure { Log.w(TAG, "Proximity lock unavailable: ${it.javaClass.simpleName}") }.getOrNull()
    }

    companion object {
        private const val TAG = "ProximityScreen"
        private const val MAX_HOLD_MS = 4 * 60 * 60 * 1000L

        private val EAR_STATES = setOf(Call.STATE_DIALING, Call.STATE_CONNECTING, Call.STATE_ACTIVE, Call.STATE_HOLDING)

        /**
         * Hold while a call is connecting/active/held and audio is NOT on speaker, Bluetooth or a
         * wired headset. An unknown/zero route counts as earpiece (some OEMs report it late).
         */
        fun shouldHold(callState: Int?, audioRoute: Int?): Boolean {
            if (callState == null || callState !in EAR_STATES) return false
            val route = audioRoute ?: CallAudioState.ROUTE_EARPIECE
            val externalRoutes = CallAudioState.ROUTE_SPEAKER or CallAudioState.ROUTE_BLUETOOTH or CallAudioState.ROUTE_WIRED_HEADSET
            return route and externalRoutes == 0
        }
    }
}
