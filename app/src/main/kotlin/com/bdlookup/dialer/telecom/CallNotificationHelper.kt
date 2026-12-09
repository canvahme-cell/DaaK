package com.bdlookup.dialer.telecom

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telecom.Call
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import com.bdlookup.dialer.MainActivity
import com.bdlookup.dialer.R
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.CallerIdentity

object CallNotificationHelper {
    private const val CALL_POPUP_CHANNEL_ID = "bd_dialer_calls_popup_v3"
    private const val CALL_SILENT_CHANNEL_ID = "bd_dialer_calls_silent_v3"
    private const val IDENTIFIED_CHANNEL_ID = "bd_dialer_identified_v2"
    private const val REMINDER_CHANNEL_ID = "bd_dialer_reminders_v1"
    const val CALL_NOTIFICATION_ID = 4091

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        // High importance: heads-up banner in other apps + full-screen intent on the lock screen.
        val popupChannel = NotificationChannel(
            CALL_POPUP_CHANNEL_ID,
            "Incoming Calls",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Incoming call screen and heads-up popup"
            setSound(null, null) // the app rings itself (IN_CALL_SERVICE_RINGING)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        // Low importance: quiet status-bar chip while the full-screen call UI is showing.
        val silentChannel = NotificationChannel(
            CALL_SILENT_CHANNEL_ID,
            "Active Call Status",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Quiet status bar indicator for ongoing calls"
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }

        val identifiedChannel = NotificationChannel(
            IDENTIFIED_CHANNEL_ID,
            "Caller ID Alerts",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Shows identified caller info when offline numbers resolve after a call"
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }

        val reminderChannel = NotificationChannel(
            REMINDER_CHANNEL_ID,
            "Call Back Reminders",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Scheduled reminders to call someone back"
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }

        manager.createNotificationChannel(popupChannel)
        manager.createNotificationChannel(silentChannel)
        manager.createNotificationChannel(identifiedChannel)
        manager.createNotificationChannel(reminderChannel)
    }

    /** True when the OS lets us show the full-screen incoming-call UI (Android 14+ can revoke it). */
    fun canUseFullScreenIntent(context: Context): Boolean =
        NotificationManagerCompat.from(context).canUseFullScreenIntent()

    private fun inCallActivityIntent(context: Context, action: String? = null): PendingIntent {
        val intent = Intent(context, InCallActivity::class.java).apply {
            this.action = action ?: InCallActivity.ACTION_SHOW
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        }
        val requestCode = if (action == InCallActivity.ACTION_ANSWER) 1002 else 1001
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * Builds the call notification.
     * - Ringing: CallStyle.forIncomingCall on the high-importance channel with a full-screen intent
     *   (launches the call screen when locked, heads-up when unlocked). "Answer" is an *activity*
     *   PendingIntent, so Android 12+ notification-trampoline rules don't block the call screen.
     * - Ongoing / UI already visible: low-importance CallStyle.forOngoingCall. It still carries the
     *   full-screen intent because Android 12+ rejects CallStyle without FGS or FSI (the FSI does not
     *   fire on a low-importance channel).
     * If the platform still rejects CallStyle (e.g. FSI permission revoked on Android 14+), a plain
     * ongoing notification with the same actions is posted instead.
     */
    fun buildCallNotification(
        context: Context,
        callState: Int,
        number: String,
        identity: CallerIdentity?,
        isLookingUp: Boolean,
        highPriority: Boolean,
        alreadyAlerted: Boolean = false,
    ): Pair<Notification, Notification> {
        ensureChannels(context)
        val contentPending = inCallActivityIntent(context)
        val operator = identity?.operator ?: BdOperator.fromNumber(number)
        val displayTitle = when {
            identity != null -> identity.name
            isLookingUp && number.isNotBlank() -> "Identifying $number..."
            else -> number.ifBlank { "Private Number" }
        }
        val subText = if (identity != null) {
            "${operator.displayName} • ${identity.trustLevel.label} (${identity.trustLevel.score}%)"
        } else {
            "${operator.displayName} • ${number.ifBlank { "Hidden caller ID" }}"
        }

        val callerPerson = Person.Builder().setName(displayTitle).setImportant(true).build()
        val declineIntent = PendingIntent.getBroadcast(
            context,
            2001,
            Intent(context, CallActionReceiver::class.java).setAction(CallActionReceiver.ACTION_DECLINE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val answerIntent = inCallActivityIntent(context, InCallActivity.ACTION_ANSWER)
        val ringing = callState == Call.STATE_RINGING
        val channelId = if (highPriority) CALL_POPUP_CHANNEL_ID else CALL_SILENT_CHANNEL_ID

        fun base(): NotificationCompat.Builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_daak)
            .setContentTitle(displayTitle)
            .setContentText(subText)
            .setPriority(if (highPriority) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(contentPending)
            .setOngoing(true)
            // IMPORTANT: never setSilent(true) on the ringing popup. NotificationCompat implements
            // "silent" via group-alert suppression, which stops the heads-up from peeking at all
            // (seen on Vivo / Android 16). The channel itself has no sound: we ring ourselves.
            .setSilent(!highPriority)
            // First ringing post peeks; later updates for the SAME call (lookup result, state)
            // update the banner silently instead of popping it again.
            .setOnlyAlertOnce(!highPriority || alreadyAlerted)

        val callStyle = base()
            .setFullScreenIntent(contentPending, highPriority && ringing)
            .setStyle(
                if (ringing) {
                    NotificationCompat.CallStyle.forIncomingCall(callerPerson, declineIntent, answerIntent)
                } else {
                    NotificationCompat.CallStyle.forOngoingCall(callerPerson, declineIntent)
                }
            )
            .build()

        val plain = base().apply {
            if (ringing) {
                setFullScreenIntent(contentPending, highPriority)
                addAction(0, "Decline", declineIntent)
                addAction(0, "Answer", answerIntent)
            } else {
                addAction(0, "Hang up", declineIntent)
            }
        }.build()
        return callStyle to plain
    }

    fun showIncomingOrOngoingCallNotification(
        context: Context,
        callState: Int,
        number: String,
        identity: CallerIdentity?,
        isLookingUp: Boolean,
        showHeadsUpPopup: Boolean,
        alreadyAlerted: Boolean = false,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val (callStyle, plain) = buildCallNotification(
            context, callState, number, identity, isLookingUp, showHeadsUpPopup, alreadyAlerted,
        )
        val posted = runCatching { manager.notify(CALL_NOTIFICATION_ID, callStyle) }.isSuccess
        if (!posted) runCatching { manager.notify(CALL_NOTIFICATION_ID, plain) }
    }

    private fun publicVersion(context: Context, channelId: String, title: String): Notification =
        NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_daak)
            .setContentTitle(title)
            .build()

    fun showPreRingCallerBanner(context: Context, number: String, identity: CallerIdentity) {
        ensureChannels(context)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pending = PendingIntent.getActivity(
            context,
            3001,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, IDENTIFIED_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_daak)
            .setContentTitle("${identity.name} (${identity.operator.code})")
            .setContentText("$number • ${identity.trustLevel.label} (${identity.trustLevel.score}%)")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(context, IDENTIFIED_CHANNEL_ID, "Incoming caller identified"))
            .setAutoCancel(true)
            .setTimeoutAfter(18_000L)
            .setContentIntent(pending)
            .build()
        runCatching { manager.notify(number.hashCode(), notification) }
    }

    fun showPostOfflineResolvedNotification(context: Context, resolved: List<CallerIdentity>) {
        if (resolved.isEmpty()) return
        ensureChannels(context)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pending = PendingIntent.getActivity(
            context,
            3002,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val first = resolved.first()
        val title = if (resolved.size == 1) "Caller Identified: ${first.name}" else "${resolved.size} Offline Callers Identified"
        val body = if (resolved.size == 1) {
            "${first.number} • ${first.operator.displayName}"
        } else {
            resolved.joinToString(", ") { "${it.name} (${it.number})" }
        }
        val notification = NotificationCompat.Builder(context, IDENTIFIED_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_daak)
            .setContentTitle(title)
            .setContentText(body)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(context, IDENTIFIED_CHANNEL_ID, "${resolved.size} caller(s) identified"))
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        runCatching { manager.notify(4990, notification) }
    }

    fun showCallReminderNotification(
        context: Context,
        number: String,
        displayName: String,
    ) {
        ensureChannels(context)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val dialIntent = Intent(Intent.ACTION_DIAL, android.net.Uri.fromParts("tel", number, null)).apply {
            setPackage(context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pending = PendingIntent.getActivity(
            context,
            number.hashCode() + 700,
            dialIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, REMINDER_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_daak)
            .setContentTitle("Call Back Reminder: $displayName")
            .setContentText("Tap to call $number (${BdOperator.fromNumber(number).displayName})")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(context, REMINDER_CHANNEL_ID, "Call back reminder"))
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        runCatching { manager.notify(number.hashCode() + 800, notification) }
    }

    fun cancelCallNotification(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.cancel(CALL_NOTIFICATION_ID)
    }
}
