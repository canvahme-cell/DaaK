package com.bdlookup.dialer.telecom

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Handles the notification's Decline / Hang-up action. "Answer" is NOT routed through here: on
 * Android 12+ an activity started from a notification-triggered receiver is blocked (trampoline
 * restriction), so Answer uses an activity PendingIntent to InCallActivity instead.
 */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_DECLINE -> CallManager.rejectOrDisconnect()
        }
    }

    companion object {
        const val ACTION_DECLINE = "com.bdlookup.dialer.ACTION_DECLINE_CALL"
    }
}
