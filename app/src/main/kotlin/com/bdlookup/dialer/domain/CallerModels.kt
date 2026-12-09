package com.bdlookup.dialer.domain

import kotlinx.serialization.Serializable

enum class LookupSource {
    CONTACTS,
    LOCAL_CACHE,
    CUSTOM_TAG,
    LIVE_DIRECT,
    LIVE_PROXY,
}

/**
 * A resolved caller. [timestampMs] is metadata only: it is excluded from equals/hashCode so the
 * same identity resolved at two moments still de-duplicates. toString() redacts PII.
 */
data class CallerIdentity(
    val number: String,
    val name: String,
    val operator: BdOperator,
    val trustLevel: TrustLevel,
    val source: LookupSource,
    val photoUri: String? = null,
    val isBlocked: Boolean = false,
    val isSpam: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis(),
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CallerIdentity) return false
        return number == other.number && name == other.name && operator == other.operator &&
            trustLevel == other.trustLevel && source == other.source && photoUri == other.photoUri &&
            isBlocked == other.isBlocked && isSpam == other.isSpam
    }

    override fun hashCode(): Int {
        var result = number.hashCode()
        result = 31 * result + name.hashCode()
        result = 31 * result + operator.hashCode()
        result = 31 * result + trustLevel.hashCode()
        result = 31 * result + source.hashCode()
        result = 31 * result + (photoUri?.hashCode() ?: 0)
        result = 31 * result + isBlocked.hashCode()
        result = 31 * result + isSpam.hashCode()
        return result
    }

    override fun toString(): String =
        "CallerIdentity(number=${Pii.maskNumber(number)}, name=${Pii.maskName(name)}, operator=$operator, " +
            "trust=$trustLevel, source=$source, blocked=$isBlocked, spam=$isSpam)"
}

enum class ContactAccountCategory(val label: String) {
    GOOGLE("Google"),
    PHONE("Phone"),
    SIM("SIM"),
    MESSAGING("Apps"),
    OTHER("Other"),
}

data class ContactAccountSource(
    val accountName: String,
    val accountType: String,
    val category: ContactAccountCategory,
    val displayLabel: String,
) {
    val key: String get() = "$accountType|$accountName"
}

data class ContactGroup(
    val id: Long,
    val title: String,
    val accountName: String?,
    val count: Int,
)

data class PhoneNumberItem(
    val raw: String,
    val normalized: String?,
    val label: String,
    val operator: BdOperator,
    val accountSource: ContactAccountSource,
) {
    override fun toString(): String =
        "PhoneNumberItem(raw=${Pii.maskNumber(raw)}, label=$label, operator=$operator)"
}

data class ContactEntry(
    val id: Long,
    val lookupKey: String?,
    val name: String,
    val primaryNumber: String,
    val normalizedNumber: String?,
    val operator: BdOperator,
    val numbers: List<PhoneNumberItem>,
    val accounts: List<ContactAccountSource>,
    val groups: List<String>,
    val photoUri: String? = null,
    val isStarred: Boolean = false,
) {
    val number: String get() = primaryNumber

    /** Fast-scroll bucket: A–Z, Bengali অ…হ, or '#'. */
    val sortLetter: Char = ContactIndex.bucketFor(name)

    // Precomputed NFC-normalized lowercase & T9 fields for fast hybrid search across thousands of contacts
    val nameLower: String = ContactIndex.normalizeName(name).lowercase()
    val nameWordsLower: List<String> = nameLower.split(' ', '-', '_', '.').filter { it.isNotEmpty() }

    /** Canonical digits per number (national BD form when valid) so +880/0 formats match symmetrically. */
    val digitsList: List<String> = numbers.map { BdOperator.canonicalKey(it.raw) }
    val t9Full: String = HybridContactSearch.toT9(nameLower)
    val t9Words: List<String> = nameWordsLower.map { HybridContactSearch.toT9(it) }
    val initialsLower: String = nameWordsLower.mapNotNull { it.firstOrNull() }.joinToString("")

    /** Avro-style phonetic keys of a Bengali name, so "rahim" finds "রহিম" (empty for Latin names). */
    val phoneticKeys: List<String> = BanglaPhonetic.nameKeys(name)

    override fun toString(): String =
        "ContactEntry(id=$id, name=${Pii.maskName(name)}, numbers=${numbers.size}, starred=$isStarred)"
}

enum class CallDirection {
    INCOMING,
    OUTGOING,
    MISSED,
    REJECTED,
    BLOCKED,
}

data class CallLogEntry(
    val id: Long,
    val number: String,
    val normalizedNumber: String?,
    val cachedOrContactName: String?,
    val photoUri: String? = null,
    val operator: BdOperator,
    val direction: CallDirection,
    val timestampMs: Long,
    val durationSeconds: Long,
    val simAccountId: String? = null,
    val simSlotLabel: String? = null,
) {
    override fun toString(): String =
        "CallLogEntry(id=$id, number=${Pii.maskNumber(number)}, direction=$direction, ts=$timestampMs, sim=$simSlotLabel)"
}

/** One Recents row: all calls with the same canonical number inside the active filter. */
data class RecentCallGroup(
    val key: String,
    val latest: CallLogEntry,
    val entries: List<CallLogEntry>,
) {
    val count: Int get() = entries.size

    override fun toString(): String = "RecentCallGroup(key=${Pii.maskNumber(key)}, count=$count)"
}

object RecentsGrouping {
    /**
     * Merges calls to/from the same canonical number into one row, newest group first.
     * [entries] may be in any order; each group's entries are returned newest first.
     */
    fun group(entries: List<CallLogEntry>): List<RecentCallGroup> {
        if (entries.isEmpty()) return emptyList()
        val byKey = LinkedHashMap<String, MutableList<CallLogEntry>>()
        for (entry in entries.sortedByDescending { it.timestampMs }) {
            val key = entry.normalizedNumber ?: BdOperator.canonicalKey(entry.number).ifEmpty { "id:${entry.id}" }
            byKey.getOrPut(key) { mutableListOf() }.add(entry)
        }
        return byKey.map { (key, list) -> RecentCallGroup(key = key, latest = list.first(), entries = list) }
    }
}

enum class SuggestionOrigin {
    CONTACT,
    CACHE,
    RECENT,
}

data class DialerSuggestion(
    val number: String,
    val displayName: String,
    val operator: BdOperator,
    val origin: SuggestionOrigin,
    val photoUri: String? = null,
    val accountHint: String? = null,
    val isSpam: Boolean = false,
    val trustScore: Int? = null,
) {
    override fun toString(): String =
        "DialerSuggestion(number=${Pii.maskNumber(number)}, name=${Pii.maskName(displayName)}, origin=$origin)"
}

data class CacheStats(
    val cachedCount: Int,
    val blockedCount: Int,
    val pendingQueueCount: Int = 0,
)

/**
 * A call-capable SIM.
 * @param id the Telecom PhoneAccountHandle id used to place calls.
 * @param slotIndex 1-based physical slot (from SubscriptionManager when available).
 * @param label clean user-facing label, e.g. "SIM 1 • Grameenphone" or "SIM 1".
 * @param aliases every identifier this SIM may appear under in CallLog PHONE_ACCOUNT_ID
 *   (handle id, subscription id, ICCID); matched exactly, never by substring.
 */
data class SimAccountOption(
    val id: String,
    val label: String,
    val slotIndex: Int,
    val carrierName: String? = null,
    val aliases: Set<String> = setOf(id),
    /** Network of this SIM (from MCC/MNC), used for operator-smart routing. */
    val operator: BdOperator? = null,
) {
    val shortLabel: String get() = "SIM $slotIndex"
}

object SimLabels {
    private val REDUNDANT = Regex("""^\s*(sim|slot)\s*[-_ ]?\s*\d*\s*$""", RegexOption.IGNORE_CASE)
    private val LEADING_SIM = Regex("""^\s*(sim|slot)\s*[-_ ]?\s*\d+\s*[:•\-–|]*\s*""", RegexOption.IGNORE_CASE)

    /** Strips OEM noise like "SIM1", "SIM 1:", "Slot-2" from a carrier/display name; null if nothing useful remains. */
    fun cleanCarrier(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || REDUNDANT.matches(text)) return null
        val stripped = text.replace(LEADING_SIM, "").trim()
        return stripped.takeIf { it.isNotEmpty() && !REDUNDANT.matches(it) }
    }

    fun buildLabel(slotIndex: Int, carrier: String?): String {
        val clean = cleanCarrier(carrier)
        return if (clean == null) "SIM $slotIndex" else "SIM $slotIndex • $clean"
    }

    /** Exact alias lookup: CallLog PHONE_ACCOUNT_ID → SIM. No fuzzy substring matching. */
    fun resolve(rawAccountId: String?, sims: List<SimAccountOption>): SimAccountOption? {
        val id = rawAccountId?.trim().orEmpty()
        if (id.isEmpty()) return null
        return sims.firstOrNull { sim -> sim.aliases.any { it.equals(id, ignoreCase = true) } }
    }
}

enum class ThemeMode {
    SYSTEM,
    DAY,
    NIGHT,
}

enum class IncomingCallStyle(val label: String, val description: String) {
    SMART(
        "Smart (Popup in Other Apps)",
        "Full screen when locked, on the Home screen or inside the Dialer; popup inside other apps. " +
            "Telling Home from other apps needs optional Usage access; without it this behaves like Popup When Unlocked.",
    ),
    POPUP_WHEN_UNLOCKED(
        "Popup When Unlocked",
        "Full screen only on the lock screen; a heads-up popup whenever the phone is unlocked (no Usage access needed)",
    ),
    ALWAYS_FULLSCREEN(
        "Always Full-Screen",
        "Always open full-screen caller UI with no top heads-up popup",
    ),
}

enum class PhoneFieldType(val label: String, val androidType: Int) {
    MOBILE("Mobile", 2),
    WORK("Work", 3),
    HOME("Home", 1),
    OTHER("Other", 7),
}

data class ContactPhoneDraft(
    val number: String,
    val type: PhoneFieldType = PhoneFieldType.MOBILE,
)

data class ContactDraft(
    val name: String,
    val phones: List<ContactPhoneDraft>,
    val email: String = "",
    val note: String = "",
    val account: ContactAccountSource? = null,
    val groupId: Long? = null,
    val photoBytes: ByteArray? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ContactDraft) return false
        return name == other.name && phones == other.phones && email == other.email && note == other.note &&
            account == other.account && groupId == other.groupId &&
            photoBytes.contentEquals(other.photoBytes)
    }

    override fun hashCode(): Int {
        var result = name.hashCode()
        result = 31 * result + phones.hashCode()
        result = 31 * result + email.hashCode()
        result = 31 * result + note.hashCode()
        result = 31 * result + (account?.hashCode() ?: 0)
        result = 31 * result + (groupId?.hashCode() ?: 0)
        result = 31 * result + (photoBytes?.contentHashCode() ?: 0)
        return result
    }

    override fun toString(): String =
        "ContactDraft(name=${Pii.maskName(name)}, phones=${phones.size}, hasPhoto=${photoBytes != null})"
}

enum class OutgoingSimPolicy(val label: String, val description: String) {
    SMART_LAST_SIM("Smart (Last SIM)", "Uses the same SIM as the last call with each number"),
    ASK_EVERY_TIME("Ask Every Time", "Show a quick SIM picker from Recents or Contacts"),
    ALWAYS_SIM_1("Always SIM 1", "Always place non-keypad calls using SIM 1"),
    ALWAYS_SIM_2("Always SIM 2", "Always place non-keypad calls using SIM 2"),
}

@Serializable
data class SpeedDialEntry(
    val digit: String,
    val number: String,
    val displayName: String,
)

@Serializable
data class BackupTagEntry(
    val number: String,
    val name: String,
    val isSpam: Boolean = false,
)

@Serializable
data class ShieldBackupPayload(
    val version: Int = 1,
    val exportedAtMs: Long,
    val blockedNumbers: List<String> = emptyList(),
    val blockedPrefixes: List<String> = emptyList(),
    val customTags: List<BackupTagEntry> = emptyList(),
    val speedDials: List<SpeedDialEntry> = emptyList(),
    val rejectSmsTemplates: List<String> = emptyList(),
    val callNotes: Map<String, String> = emptyMap(),
)

data class SimPickerRequest(
    val number: String,
    val displayName: String,
    val suggestedSimId: String?,
)

data class CallSummaryEvent(
    val number: String,
    val normalizedNumber: String?,
    val displayName: String,
    val photoUri: String?,
    val operator: BdOperator,
    val durationSeconds: Long,
    val wasIncoming: Boolean,
    val wasMissedOrRejected: Boolean,
    val simLabel: String?,
    val identity: CallerIdentity?,
    val endedAtMs: Long = System.currentTimeMillis(),
) {
    override fun toString(): String =
        "CallSummaryEvent(number=${Pii.maskNumber(number)}, durationSec=$durationSeconds, incoming=$wasIncoming)"
}
