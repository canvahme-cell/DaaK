package com.bdlookup.dialer.telecom

import androidx.core.content.edit
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

@Serializable
data class ScheduledReminder(
    val id: Int,
    val number: String,
    val displayName: String,
    val triggerAtMs: Long,
) {
    override fun toString(): String = "ScheduledReminder(id=$id, at=$triggerAtMs)"
}

/** Persists pending reminders so they survive a reboot (AlarmManager forgets alarms on boot). */
object ReminderStore {
    private const val PREFS = "bd_dialer_reminders"
    private const val KEY = "reminders_json"
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(ScheduledReminder.serializer())

    @Synchronized
    fun all(context: Context): List<ScheduledReminder> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        return runCatching { json.decodeFromString(serializer, raw) }.getOrDefault(emptyList())
    }

    @Synchronized
    fun put(context: Context, reminder: ScheduledReminder) {
        save(context, all(context).filterNot { it.id == reminder.id } + reminder)
    }

    @Synchronized
    fun remove(context: Context, id: Int) {
        save(context, all(context).filterNot { it.id == id })
    }

    private fun save(context: Context, list: List<ScheduledReminder>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString(KEY, json.encodeToString(serializer, list)) }
    }
}

/**
 * Fires a high-priority callback reminder notification at the scheduled time, and re-arms
 * stored reminders after a reboot (BOOT_COMPLETED).
 */
class CallReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            rescheduleAll(context)
            return
        }
        // The receiver is exported for BOOT_COMPLETED, so never trust extras from the intent:
        // only reminders this app stored itself are shown (prevents spoofed reminder notifications).
        val id = intent.getIntExtra(EXTRA_ID, 0)
        val reminder = ReminderStore.all(context).firstOrNull { it.id == id } ?: return
        ReminderStore.remove(context, id)
        CallNotificationHelper.showCallReminderNotification(context, reminder.number, reminder.displayName)
    }

    companion object {
        const val EXTRA_NUMBER = "extra_reminder_number"
        const val EXTRA_NAME = "extra_reminder_name"
        const val EXTRA_ID = "extra_reminder_id"

        fun scheduleReminder(
            context: Context,
            number: String,
            displayName: String,
            delayMinutes: Int,
        ) {
            val reminder = ScheduledReminder(
                id = ("$number|${System.nanoTime()}").hashCode(),
                number = number,
                displayName = displayName,
                triggerAtMs = System.currentTimeMillis() + delayMinutes * 60_000L,
            )
            ReminderStore.put(context, reminder)
            arm(context, reminder)
        }

        private fun arm(context: Context, reminder: ScheduledReminder) {
            val intent = Intent(context, CallReminderReceiver::class.java).apply {
                putExtra(EXTRA_NUMBER, reminder.number)
                putExtra(EXTRA_NAME, reminder.displayName)
                putExtra(EXTRA_ID, reminder.id)
            }
            val pending = PendingIntent.getBroadcast(
                context,
                reminder.id,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
            // Inexact while-idle alarm: needs no SCHEDULE_EXACT_ALARM permission on Android 12+.
            runCatching { alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.triggerAtMs, pending) }
        }

        fun rescheduleAll(context: Context) {
            val now = System.currentTimeMillis()
            ReminderStore.all(context).forEach { reminder ->
                if (reminder.triggerAtMs <= now) {
                    // Missed while the phone was off: show it now.
                    ReminderStore.remove(context, reminder.id)
                    CallNotificationHelper.showCallReminderNotification(context, reminder.number, reminder.displayName)
                } else {
                    arm(context, reminder)
                }
            }
        }
    }
}
