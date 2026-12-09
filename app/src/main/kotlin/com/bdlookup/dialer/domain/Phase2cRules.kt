package com.bdlookup.dialer.domain

import java.util.Calendar
import java.util.TimeZone

/*
 * Phase 2c (premium UI) helpers. Pure Kotlin so every rule the redesign relies on is unit-tested:
 * number display formatting, Recents day sections, the phone-setup score and the swipe action.
 */

/** Live, display-only number formatting (the dialled string itself is never changed). */
object PhoneFormat {
    private val BD_NATIONAL_GROUPS = intArrayOf(3, 4, 4) // 017 1504 9481
    private val BD_INTL_GROUPS = intArrayOf(2, 4, 4) // (+880) 17 1504 9481

    /**
     * "01715049481" → "017 1504 9481", "+8801715049481" → "+880 17 1504 9481", grouped progressively
     * while typing. Anything that isn't a BD mobile pattern (short codes, USSD, other countries)
     * is returned unchanged so nothing is ever hidden or reordered.
     */
    fun display(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.any { it == '*' || it == '#' || it == ',' || it == ';' }) return trimmed
        val hasPlus = trimmed.startsWith("+")
        val digits = trimmed.filter { it.isDigit() }
        if (digits.length != trimmed.count { it.isDigit() } || digits.isEmpty()) return trimmed
        return when {
            !hasPlus && digits.startsWith("01") && digits.length <= 11 -> group(digits, BD_NATIONAL_GROUPS)
            digits.startsWith("880") && digits.length in 4..13 -> {
                val prefix = if (hasPlus) "+880" else "880"
                "$prefix ${group(digits.substring(3), BD_INTL_GROUPS)}"
            }
            digits.startsWith("880") && digits.length == 3 -> if (hasPlus) "+880" else "880"
            else -> trimmed
        }
    }

    private fun group(digits: String, sizes: IntArray): String {
        val out = StringBuilder()
        var index = 0
        for (size in sizes) {
            if (index >= digits.length) break
            if (out.isNotEmpty()) out.append(' ')
            val end = (index + size).coerceAtMost(digits.length)
            out.append(digits, index, end)
            index = end
        }
        if (index < digits.length) out.append(digits, index, digits.length)
        return out.toString()
    }
}

/** Day separators for Recents ("Today", "Yesterday", "Mon, 24 Nov", "24 Nov 2025"). */
object RecentsSections {
    /** Stable key of the calendar day [timestampMs] falls on (e.g. 20261126). */
    fun dayKey(timestampMs: Long, zone: TimeZone = TimeZone.getDefault()): Int {
        val cal = Calendar.getInstance(zone).apply { timeInMillis = timestampMs }
        return cal.get(Calendar.YEAR) * 10_000 + (cal.get(Calendar.MONTH) + 1) * 100 + cal.get(Calendar.DAY_OF_MONTH)
    }

    fun label(timestampMs: Long, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val day = dayKey(timestampMs, zone)
        if (day == dayKey(nowMs, zone)) return "Today"
        if (day == dayKey(nowMs - DAY_MS, zone)) return "Yesterday"
        val cal = Calendar.getInstance(zone).apply { timeInMillis = timestampMs }
        val now = Calendar.getInstance(zone).apply { timeInMillis = nowMs }
        val dayOfMonth = cal.get(Calendar.DAY_OF_MONTH)
        val month = MONTHS[cal.get(Calendar.MONTH)]
        return when {
            nowMs - timestampMs in 0 until 6 * DAY_MS -> "${WEEKDAYS[cal.get(Calendar.DAY_OF_WEEK) - 1]}, $dayOfMonth $month"
            cal.get(Calendar.YEAR) == now.get(Calendar.YEAR) -> "$dayOfMonth $month"
            else -> "$dayOfMonth $month ${cal.get(Calendar.YEAR)}"
        }
    }

    /** Groups already-sorted (newest first) items under day labels, keeping their order. */
    fun <T> sectionize(items: List<T>, timestampOf: (T) -> Long, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): List<Pair<String, List<T>>> {
        val sections = mutableListOf<Pair<String, MutableList<T>>>()
        var lastKey: Int? = null
        for (item in items) {
            val ts = timestampOf(item)
            val key = dayKey(ts, zone)
            if (key != lastKey) {
                sections += label(ts, nowMs, zone) to mutableListOf()
                lastKey = key
            }
            sections.last().second += item
        }
        return sections
    }

    private const val DAY_MS = 24L * 60 * 60 * 1000
    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private val WEEKDAYS = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
}

/** Recents "Call back" filter: every call-log row of a number that still needs a call back. */
object CallBackFilter {
    fun apply(entries: List<CallLogEntry>, unreturned: List<UnreturnedCall>): List<CallLogEntry> {
        if (unreturned.isEmpty()) return emptyList()
        val keys = unreturned.mapTo(HashSet()) { it.key }
        return entries.filter { (it.normalizedNumber ?: BdOperator.canonicalKey(it.number)) in keys }
    }
}

/** What swiping a Recents row to the left does (swipe right always calls). */
enum class SwipeLeftAction(val label: String) {
    WHATSAPP("WhatsApp"),
    MESSAGE("Message"),
}

/** One item of "Your phone setup X/6". */
enum class SetupCheck(val title: String, val required: Boolean) {
    DEFAULT_DIALER("Default phone app", true),
    CALLER_ID("Caller ID & spam screening", true),
    FULL_SCREEN("Full-screen incoming calls", true),
    NOTIFICATIONS("Call notifications", true),
    BATTERY("Battery: unrestricted", true),
    AUTOSTART("Autostart & pop-ups", true),
}

data class SetupHealth(val passed: Set<SetupCheck>) {
    val total: Int get() = SetupCheck.entries.size
    val score: Int get() = passed.size
    val missing: List<SetupCheck> get() = SetupCheck.entries.filter { it !in passed }
    val isComplete: Boolean get() = missing.isEmpty()

    companion object {
        /**
         * Phones without aggressive OEM task killers don't need the vendor autostart / pop-up
         * switches, so that check passes automatically there; elsewhere the user confirms it.
         */
        fun needsVendorAutostart(manufacturer: String): Boolean {
            val m = manufacturer.lowercase()
            return listOf("xiaomi", "redmi", "poco", "vivo", "iqoo", "oppo", "realme", "oneplus", "huawei", "honor", "tecno", "infinix", "itel")
                .any { m.contains(it) }
        }

        fun evaluate(
            isDefaultDialer: Boolean,
            isCallScreeningHeld: Boolean,
            canUseFullScreenIntent: Boolean,
            notificationsEnabled: Boolean,
            ignoringBatteryOptimizations: Boolean,
            manufacturer: String,
            autostartConfirmed: Boolean,
        ): SetupHealth = SetupHealth(
            buildSet {
                if (isDefaultDialer) add(SetupCheck.DEFAULT_DIALER)
                // The default dialer already screens calls; the separate role only matters otherwise.
                if (isCallScreeningHeld || isDefaultDialer) add(SetupCheck.CALLER_ID)
                if (canUseFullScreenIntent) add(SetupCheck.FULL_SCREEN)
                if (notificationsEnabled) add(SetupCheck.NOTIFICATIONS)
                if (ignoringBatteryOptimizations) add(SetupCheck.BATTERY)
                if (autostartConfirmed || !needsVendorAutostart(manufacturer)) add(SetupCheck.AUTOSTART)
            },
        )
    }
}
