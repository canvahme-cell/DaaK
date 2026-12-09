package com.bdlookup.dialer.domain

enum class BdOperator(
    val displayName: String,
    val code: String,
    val prefixes: List<String>,
    val accentHex: Long,
) {
    GRAMEENPHONE("Grameenphone", "GP", listOf("017", "013"), 0xFF38BDF8),
    ROBI("Robi", "Robi", listOf("018"), 0xFFF43F5E),
    BANGLALINK("Banglalink", "BL", listOf("019", "014"), 0xFFF97316),
    AIRTEL("Airtel", "Airtel", listOf("016"), 0xFFEF4444),
    TELETALK("Teletalk", "TT", listOf("015"), 0xFF10B981),
    UNKNOWN("Unknown", "UNK", emptyList(), 0xFF94A3B8);

    companion object {
        /**
         * Operator derived from the number's historic prefix.
         *
         * NOTE: Bangladesh has had Mobile Number Portability since Oct 2018, so a ported number
         * keeps its old prefix. Prefer [fromCarrierName] when an authoritative carrier string is
         * available (live lookup / SIM), and fall back to this prefix guess otherwise.
         */
        fun fromNumber(rawNumber: String): BdOperator {
            val normalized = normalizeBdNumber(rawNumber) ?: return UNKNOWN
            val prefix = normalized.take(3)
            return entries.firstOrNull { prefix in it.prefixes } ?: UNKNOWN
        }

        /** Maps a free-form carrier string (e.g. "Grameenphone", "GP", "Robi Axiata") to an operator. */
        fun fromCarrierName(carrier: String?): BdOperator? {
            val c = carrier?.trim()?.lowercase().orEmpty()
            if (c.isEmpty()) return null
            return when {
                c.contains("grameen") || c == "gp" -> GRAMEENPHONE
                c.contains("robi") -> ROBI
                c.contains("banglalink") || c == "bl" -> BANGLALINK
                c.contains("airtel") -> AIRTEL
                c.contains("teletalk") || c == "tt" -> TELETALK
                else -> null
            }
        }

        /** Reverse of [displayName] for values persisted in the local cache. */
        fun fromDisplayName(name: String?): BdOperator? =
            entries.firstOrNull { it != UNKNOWN && it.displayName.equals(name?.trim(), ignoreCase = true) }

        /** Operator to show: an explicit carrier (MNP-aware) wins over the prefix guess. */
        fun resolve(rawNumber: String, carrierHint: String? = null): BdOperator =
            fromCarrierName(carrierHint) ?: fromNumber(rawNumber)

        fun stripToDigits(rawNumber: String): String {
            return rawNumber.filter { it in '0'..'9' }
        }

        /**
         * Normalizes Bangladeshi mobile numbers into standard 11-digit `01[3-9]XXXXXXXX` format.
         * Accepts `01715049481`, `+8801715049481`, `8801715049481`, `008801715049481`,
         * formatted spaces/dashes, and the common copy-paste form without the leading zero
         * (`1715049481`). Returns null for anything that is not a valid BD mobile number
         * (including the unassigned `010`–`012` prefixes).
         */
        fun normalizeBdNumber(rawNumber: String): String? {
            val digits = stripToDigits(rawNumber)
            val national = when {
                digits.length == 11 && digits.startsWith("01") -> digits
                digits.length == 13 && digits.startsWith("8801") -> digits.drop(2)
                digits.length == 15 && digits.startsWith("008801") -> digits.drop(4)
                digits.length == 10 && digits.startsWith("1") && !rawNumber.trimStart().startsWith("+") -> "0$digits"
                else -> return null
            }
            return national.takeIf { it[2] in '3'..'9' }
        }

        /** Stable comparison key: national BD form when valid, otherwise the raw digits. */
        fun canonicalKey(rawNumber: String): String = normalizeBdNumber(rawNumber) ?: stripToDigits(rawNumber)

        /**
         * Canonicalizes a *partial* digit query so international-form typing (`+88017…`, `0088017…`)
         * matches contacts stored in national form (`017…`) and vice versa.
         */
        fun canonicalQueryDigits(rawQuery: String): String {
            val digits = stripToDigits(rawQuery)
            return when {
                digits.startsWith("00880") -> "0" + digits.drop(5)
                digits.startsWith("880") -> "0" + digits.drop(3)
                else -> digits
            }
        }

        /**
         * Normalizes a user-entered block prefix to national format (`+88016…` → `016…`).
         * Returns null when fewer than [MIN_PREFIX_DIGITS] digits remain.
         */
        fun normalizePrefix(rawPrefix: String): String? {
            val trimmed = rawPrefix.trim()
            if (trimmed.isEmpty() || trimmed.any { !(it.isDigit() || it in " -+") }) return null
            val canonical = canonicalQueryDigits(trimmed)
            return canonical.takeIf { it.length >= MIN_PREFIX_DIGITS }
        }

        /**
         * Digits suitable for `wa.me/` or international dialing: BD numbers become `8801…`,
         * numbers already written internationally (`+`/`00`) keep their own country code.
         */
        fun toInternationalDigits(rawNumber: String): String {
            normalizeBdNumber(rawNumber)?.let { return "88$it" }
            val trimmed = rawNumber.trim()
            val digits = stripToDigits(trimmed)
            return if (trimmed.startsWith("00")) digits.drop(2) else digits
        }

        /** A plausible dialable phone number (BD mobile, or 3–15 digits optionally led by '+'). */
        fun isPlausiblePhoneNumber(rawNumber: String): Boolean {
            val trimmed = rawNumber.trim()
            if (trimmed.isEmpty()) return false
            if (trimmed.any { !(it.isDigit() || it in " -()+") }) return false
            if (trimmed.indexOf('+') > 0) return false
            if (normalizeBdNumber(trimmed) != null) return true
            return stripToDigits(trimmed).length in 3..15
        }

        const val MIN_PREFIX_DIGITS = 4
    }
}

/**
 * Prefix block-list matching. Prefixes and caller numbers are compared in national form, so
 * `+88016…`, `88016…` and `016…` behave identically. Callers must exempt saved contacts.
 */
object PrefixRules {
    fun matches(rawNumber: String, prefixes: Collection<String>): Boolean {
        if (prefixes.isEmpty()) return false
        val candidate = BdOperator.normalizeBdNumber(rawNumber) ?: BdOperator.canonicalQueryDigits(rawNumber)
        if (candidate.isEmpty()) return false
        return prefixes.any { raw ->
            val prefix = BdOperator.normalizePrefix(raw) ?: return@any false
            candidate.startsWith(prefix)
        }
    }
}

enum class TrustLevel(val label: String, val score: Int) {
    TRUSTWORTHY("Secure Identity", 98),
    SUSPICIOUS("Short / Unverified Name", 72),
    HIGH_RISK("Untrusted / Unknown", 35),
    BLOCKED("Blocked / Spam", 10);

    companion object {
        /**
         * Legacy placeholder name older builds stored for unverified numbers. New code uses
         * [LookupOutcome.Unverified] instead; kept so old cached rows still rate as high risk.
         */
        const val UNVERIFIED_NAME = "Identity Unverified"

        private val PLACEHOLDER_NAMES = setOf(
            "unknown", "unverified", "identity unverified", "unknown caller", "private number", "n/a", "null",
        )

        /**
         * Trust rating for a resolved identity.
         * - Explicitly blocked numbers are always [BLOCKED].
         * - The user's own saved contacts are always [TRUSTWORTHY]: short pet names ("Mom") and names
         *   that merely contain "unknown" are deliberate user choices.
         * - Anything marked as spam is [HIGH_RISK].
         * - For third-party names only *placeholder* names are high risk; 1–2 letter names are suspicious.
         */
        fun evaluate(
            name: String,
            isBlocked: Boolean = false,
            source: LookupSource? = null,
            isSpam: Boolean = false,
        ): TrustLevel {
            if (isBlocked) return BLOCKED
            // The user's own explicit spam mark wins, even on a saved contact.
            if (isSpam) return HIGH_RISK
            if (source == LookupSource.CONTACTS) return TRUSTWORTHY
            val clean = name.trim()
            if (clean.isEmpty() || clean.lowercase() in PLACEHOLDER_NAMES) return HIGH_RISK
            if (source == LookupSource.CUSTOM_TAG) return TRUSTWORTHY
            if (clean.length <= 2) return SUSPICIOUS
            return TRUSTWORTHY
        }
    }
}
