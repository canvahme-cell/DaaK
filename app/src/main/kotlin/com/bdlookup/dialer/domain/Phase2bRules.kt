package com.bdlookup.dialer.domain

import java.util.concurrent.TimeUnit

// =====================================================================================
// Operator-smart SIM routing
// =====================================================================================

/** Why a SIM was chosen; shown as a hint on the keypad ("via SIM 1 • GP • on-net"). */
enum class RouteReason { EXPLICIT, PINNED, OPERATOR_MATCH, LAST_USED, POLICY, KEYPAD, ONLY_SIM }

object OperatorRouting {
    /** Bangladeshi MCC/MNC → operator (more reliable than the display name). */
    fun operatorFromMccMnc(mcc: String?, mnc: String?): BdOperator? {
        if (mcc != "470") return null
        return when (mnc?.trimStart('0')) {
            "1" -> BdOperator.GRAMEENPHONE
            "2" -> BdOperator.ROBI
            "3" -> BdOperator.BANGLALINK
            "4" -> BdOperator.TELETALK
            "7" -> BdOperator.AIRTEL
            else -> null
        }
    }

    /**
     * The one SIM on the same network as [destination] (on-net call). Returns null when the
     * destination is unknown, no SIM matches, or BOTH SIMs are on that network (nothing to choose).
     */
    fun simForDestination(destination: BdOperator?, sims: List<SimAccountOption>): SimAccountOption? {
        if (destination == null || destination == BdOperator.UNKNOWN) return null
        val matching = sims.filter { it.operator == destination }
        return matching.singleOrNull()?.takeIf { sims.size > 1 }
    }
}

// =====================================================================================
// Unreturned missed calls inbox
// =====================================================================================

data class UnreturnedCall(
    val key: String,
    val latestMissed: CallLogEntry,
    /** Missed/rejected calls from this number since the last time you talked or called back. */
    val missedCount: Int,
) {
    override fun toString(): String = "UnreturnedCall(key=${Pii.maskNumber(key)}, missed=$missedCount)"
}

object UnreturnedCalls {
    val WINDOW_MS: Long = TimeUnit.DAYS.toMillis(7)

    /**
     * Missed calls you haven't dealt with: no later call to them (any attempt counts as a call-back),
     * no later answered call from them, and not marked "handled" after the latest missed call.
     * Blocked numbers never appear. Newest first.
     */
    fun compute(
        entries: List<CallLogEntry>,
        handledAt: Map<String, Long>,
        now: Long,
        blocked: Set<String> = emptySet(),
    ): List<UnreturnedCall> {
        val byKey = entries
            .filter { now - it.timestampMs <= WINDOW_MS }
            .groupBy { it.normalizedNumber ?: BdOperator.canonicalKey(it.number) }
        val result = mutableListOf<UnreturnedCall>()
        for ((key, calls) in byKey) {
            if (key.isEmpty() || key in blocked) continue
            val sorted = calls.sortedByDescending { it.timestampMs }
            val latestMissed = sorted.firstOrNull {
                it.direction == CallDirection.MISSED || it.direction == CallDirection.REJECTED
            } ?: continue
            val resolvedLater = sorted.any {
                it.timestampMs > latestMissed.timestampMs &&
                    (it.direction == CallDirection.OUTGOING || it.direction == CallDirection.INCOMING)
            }
            if (resolvedLater) continue
            if ((handledAt[key] ?: 0L) >= latestMissed.timestampMs) continue
            val lastContact = sorted.firstOrNull {
                it.direction == CallDirection.OUTGOING || it.direction == CallDirection.INCOMING
            }?.timestampMs ?: Long.MIN_VALUE
            val count = sorted.count {
                (it.direction == CallDirection.MISSED || it.direction == CallDirection.REJECTED) && it.timestampMs > lastContact
            }
            result += UnreturnedCall(key, latestMissed, count)
        }
        return result.sortedByDescending { it.latestMissed.timestampMs }
    }

    /** "just now", "12m", "3h", "2d". */
    fun ageLabel(sinceMs: Long, now: Long): String {
        val minutes = TimeUnit.MILLISECONDS.toMinutes((now - sinceMs).coerceAtLeast(0))
        return when {
            minutes < 1 -> "just now"
            minutes < 60 -> "${minutes}m"
            minutes < 24 * 60 -> "${minutes / 60}h"
            else -> "${minutes / (24 * 60)}d"
        }
    }
}

// =====================================================================================
// Quiet Hours, VIP and repeat-caller breakthrough
// =====================================================================================

/** What to do with calls the spam rules flag (non-contacts only). */
enum class SpamAction(val label: String) {
    OFF("Off"),
    SILENCE("Silence"),
    REJECT("Reject"),
}

data class QuietHoursConfig(
    val enabled: Boolean = false,
    /** Minutes after midnight, local time. A start after the end means "overnight" (e.g. 22:00–07:00). */
    val startMinute: Int = 22 * 60,
    val endMinute: Int = 7 * 60,
    val vipNumbers: Set<String> = emptySet(),
    val repeatCallerBreakthrough: Boolean = true,
)

enum class RingDecision { RING, SILENT_QUIET_HOURS }

object QuietHoursPolicy {
    /** Same number calling again within this window rings through Quiet Hours. */
    val REPEAT_WINDOW_MS: Long = TimeUnit.MINUTES.toMillis(3)

    fun isWithin(config: QuietHoursConfig, minuteOfDay: Int): Boolean {
        if (!config.enabled || config.startMinute == config.endMinute) return false
        return if (config.startMinute < config.endMinute) {
            minuteOfDay >= config.startMinute && minuteOfDay < config.endMinute
        } else {
            minuteOfDay >= config.startMinute || minuteOfDay < config.endMinute
        }
    }

    /**
     * VIPs always ring; a repeat caller (same number within [REPEAT_WINDOW_MS]) rings through when
     * enabled; everyone else is silenced (the call still shows, it just doesn't ring) during Quiet Hours.
     */
    fun decide(
        config: QuietHoursConfig,
        minuteOfDay: Int,
        callerKey: String,
        previousRingAtMs: Long?,
        now: Long,
    ): RingDecision {
        if (!isWithin(config, minuteOfDay)) return RingDecision.RING
        if (callerKey.isNotEmpty() && callerKey in config.vipNumbers) return RingDecision.RING
        if (config.repeatCallerBreakthrough && previousRingAtMs != null && now - previousRingAtMs <= REPEAT_WINDOW_MS) {
            return RingDecision.RING
        }
        return RingDecision.SILENT_QUIET_HOURS
    }

    fun formatMinute(minute: Int): String {
        val h = (minute / 60) % 24
        val m = minute % 60
        val suffix = if (h < 12) "AM" else "PM"
        val h12 = if (h % 12 == 0) 12 else h % 12
        return "%d:%02d %s".format(h12, m, suffix)
    }
}

/** Remembers when each number last rang (in memory), for repeat-caller breakthrough. */
object RepeatCallerTracker {
    private val lastRing = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Records a ring and returns the PREVIOUS ring time for this caller, if any. */
    fun recordAndGetPrevious(key: String, now: Long): Long? {
        if (key.isEmpty()) return null
        val previous = lastRing.put(key, now)
        // Keep the map small.
        if (lastRing.size > 200) lastRing.entries.removeIf { now - it.value > TimeUnit.HOURS.toMillis(1) }
        return previous
    }

    fun clear() = lastRing.clear()
}

// =====================================================================================
// Bangla phonetic (Avro-style) name matching
// =====================================================================================

/**
 * Lets a Latin query ("rahim") find a Bengali name ("রহিম").
 *
 * Both sides are reduced to a loose phonetic key: Bengali is transliterated (Avro-like) and then
 * every vowel group becomes `a`, aspirated / sibilant / v-b variants are merged and doubled letters
 * collapse. So "rahim", "rohim", "raheem" and "রহিম" all become "raham".
 */
object BanglaPhonetic {
    private const val HASANTA = '্'

    private val CONSONANTS: Map<Char, String> = mapOf(
        'ক' to "k", 'খ' to "kh", 'গ' to "g", 'ঘ' to "gh", 'ঙ' to "ng",
        'চ' to "c", 'ছ' to "ch", 'জ' to "j", 'ঝ' to "jh", 'ঞ' to "n",
        'ট' to "t", 'ঠ' to "th", 'ড' to "d", 'ঢ' to "dh", 'ণ' to "n",
        'ত' to "t", 'থ' to "th", 'দ' to "d", 'ধ' to "dh", 'ন' to "n",
        'প' to "p", 'ফ' to "f", 'ব' to "b", 'ভ' to "bh", 'ম' to "m",
        'য' to "j", 'র' to "r", 'ল' to "l", 'শ' to "sh", 'ষ' to "sh", 'স' to "s", 'হ' to "h",
        'ড়' to "r", 'ঢ়' to "rh", 'য়' to "y", 'ৎ' to "t",
    )
    private val INDEPENDENT_VOWELS: Map<Char, String> = mapOf(
        'অ' to "o", 'আ' to "a", 'ই' to "i", 'ঈ' to "i", 'উ' to "u", 'ঊ' to "u",
        'ঋ' to "ri", 'এ' to "e", 'ঐ' to "oi", 'ও' to "o", 'ঔ' to "ou",
    )
    private val VOWEL_SIGNS: Map<Char, String> = mapOf(
        'া' to "a", 'ি' to "i", 'ী' to "i", 'ু' to "u", 'ূ' to "u", 'ৃ' to "ri",
        'ে' to "e", 'ৈ' to "oi", 'ো' to "o", 'ৌ' to "ou",
    )
    private val MARKS: Map<Char, String> = mapOf('ং' to "ng", 'ঃ' to "", 'ঁ' to "", '়' to "")

    fun containsBengali(text: String): Boolean = text.any { it in 'ঀ'..'৿' }

    /** Avro-like romanisation of one Bengali word (inherent vowel kept inside, dropped at the end). */
    fun transliterate(word: String): String {
        val sb = StringBuilder()
        val chars = ContactIndex.normalizeName(word)
        var i = 0
        while (i < chars.length) {
            val c = chars[i]
            val next = chars.getOrNull(i + 1)
            when {
                c in CONSONANTS -> {
                    // NFC splits ড়/ঢ়/য় into base + nukta (়): treat them like Avro does (r / rh / y).
                    val withNukta = next == '়'
                    sb.append(
                        when {
                            withNukta && c == 'ড' -> "r"
                            withNukta && c == 'ঢ' -> "rh"
                            withNukta && c == 'য' -> "y"
                            else -> CONSONANTS.getValue(c)
                        }
                    )
                    val explicitVowel = next != null && (next in VOWEL_SIGNS || next == HASANTA || next == '়')
                    val wordEnd = next == null || !(next in CONSONANTS || next in VOWEL_SIGNS || next in MARKS || next == HASANTA)
                    if (!explicitVowel && !wordEnd) sb.append('a') // inherent vowel between consonants
                }
                c in VOWEL_SIGNS -> sb.append(VOWEL_SIGNS.getValue(c))
                c in INDEPENDENT_VOWELS -> sb.append(INDEPENDENT_VOWELS.getValue(c))
                c in MARKS -> sb.append(MARKS.getValue(c))
                c == HASANTA -> Unit
                c.isLetterOrDigit() && c.code < 128 -> sb.append(c.lowercaseChar())
            }
            i++
        }
        return sb.toString()
    }

    /** Loose phonetic key for Latin text (a query, or a transliterated name). */
    fun latinKey(latin: String): String {
        var s = latin.lowercase().filter { it in 'a'..'z' }
        if (s.isEmpty()) return ""
        val replacements = listOf(
            "sh" to "s", "ch" to "c", "kh" to "k", "gh" to "g", "jh" to "j", "th" to "t",
            // "ng" is kept: merging it into "n" made "rang" equal "ran" (রিওয়ান), a false match.
            "dh" to "d", "ph" to "f", "bh" to "b", "rh" to "r",
            "z" to "j", "q" to "k", "v" to "b", "w" to "o", "x" to "ks", "y" to "i",
        )
        for ((from, to) in replacements) s = s.replace(from, to)
        // Every vowel group → 'a'; then collapse doubled letters ("raheem" → "raham", "hasaan" → "hasan").
        s = s.replace(Regex("[aeiou]+"), "a")
        val out = StringBuilder()
        for (ch in s) if (out.isEmpty() || out.last() != ch) out.append(ch)
        return out.toString()
    }

    /** Keys for each word of a name, empty if the name has no Bengali script. */
    fun nameKeys(name: String): List<String> {
        if (!containsBengali(name)) return emptyList()
        return name.split(' ', '-', '_', '.')
            .filter { it.isNotBlank() }
            .map { latinKey(transliterate(it)) }
            .filter { it.isNotEmpty() }
    }

    /** Consonant skeleton: tolerates Bengali's silent inherent vowels ("romjan" ~ রমজান = r-m-j-n). */
    fun skeleton(key: String): String = key.filter { it != 'a' }

    /** Score (0 = no match) for a Latin query token against a Bengali name's word keys. */
    fun score(queryToken: String, wordKeys: List<String>): Int {
        if (wordKeys.isEmpty()) return 0
        if (queryToken.length < 2 || queryToken.any { it !in 'a'..'z' }) return 0
        val q = latinKey(queryToken)
        if (q.length < 2) return 0
        val qSkeleton = skeleton(q)
        var best = 0
        wordKeys.forEachIndexed { index, key ->
            val keySkeleton = skeleton(key)
            when {
                key == q -> best = maxOf(best, if (index == 0) 90 else 80)
                key.startsWith(q) -> best = maxOf(best, if (index == 0) 70 else 60)
                // Vowels differ (inherent vowel silent in speech): match on consonants, needs ≥3 of them.
                qSkeleton.length >= 3 && keySkeleton == qSkeleton -> best = maxOf(best, if (index == 0) 65 else 58)
                qSkeleton.length >= 3 && keySkeleton.startsWith(qSkeleton) -> best = maxOf(best, 50)
                q.length >= 3 && key.contains(q) -> best = maxOf(best, 40)
            }
        }
        return best
    }
}
