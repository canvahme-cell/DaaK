package com.bdlookup.dialer.telecom

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process

/**
 * Answers "is the user on the Home screen right now?" so Smart mode can open the full call screen
 * on Home but only show a heads-up popup inside other apps (YouTube, Facebook…).
 *
 * Android has no public API for the foreground app, so this reads the last ACTIVITY_RESUMED event
 * from UsageStatsManager. That needs the user to grant "Usage access" (special app access); without
 * it [isHomeScreenInForeground] returns null and callers fall back to the heads-up popup.
 */
object ForegroundAppDetector {

    fun hasUsageAccess(context: Context): Boolean {
        val appOps = context.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    @Volatile
    private var cachedLaunchers: Pair<Long, Set<String>>? = null

    /** Package names of every installed launcher (Home) app; cached for 10 minutes. */
    fun launcherPackages(context: Context): Set<String> {
        val now = System.currentTimeMillis()
        cachedLaunchers?.takeIf { now - it.first < LAUNCHER_CACHE_MS }?.let { return it.second }
        return queryLaunchers(context).also { cachedLaunchers = now to it }
    }

    private fun queryLaunchers(context: Context): Set<String> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val pm = context.packageManager
        val infos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        return infos.mapNotNull { it.activityInfo?.packageName }.toSet()
    }

    /**
     * Last package that came to the foreground in the recent window, or null if unknown.
     * Narrow window: if the user sat on one screen longer than this, the answer is "unknown" and the
     * caller falls back to the popup (the safe default).
     */
    fun lastForegroundPackage(context: Context, windowMs: Long = QUERY_WINDOW_MS): String? {
        if (!hasUsageAccess(context)) return null
        val usm = context.getSystemService(UsageStatsManager::class.java) ?: return null
        val now = System.currentTimeMillis()
        val events = runCatching { usm.queryEvents(now - windowMs, now) }.getOrNull() ?: return null
        val resumedType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            UsageEvents.Event.ACTIVITY_RESUMED
        } else {
            @Suppress("DEPRECATION")
            UsageEvents.Event.MOVE_TO_FOREGROUND
        }
        val event = UsageEvents.Event()
        var last: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == resumedType) last = event.packageName
        }
        return last
    }

    private const val LAUNCHER_CACHE_MS = 10 * 60 * 1000L
    private const val QUERY_WINDOW_MS = 60 * 60 * 1000L

    /** true = Home screen, false = another app, null = unknown (no usage access). */
    fun isHomeScreenInForeground(context: Context): Boolean? {
        val last = lastForegroundPackage(context) ?: return null
        return last in launcherPackages(context)
    }
}
