package com.bdlookup.dialer.domain

/**
 * Super-fast hybrid contact search engine supporting:
 * - Any-word / middle-word / end-of-word substring matching
 * - Multi-token out-of-order matching (e.g. "rahman md" -> "Md Abdur Rahman")
 * - Word initials matching (e.g. "mar" -> "Md Abdur Rahman")
 * - Any-position digit matching across all phone numbers of a contact
 * - T9 keypad matching across full name, individual words, and word-boundary T9
 * - Account email / source & Group matching
 */
object HybridContactSearch {

    private val T9_MAP = mapOf(
        'a' to '2', 'b' to '2', 'c' to '2',
        'd' to '3', 'e' to '3', 'f' to '3',
        'g' to '4', 'h' to '4', 'i' to '4',
        'j' to '5', 'k' to '5', 'l' to '5',
        'm' to '6', 'n' to '6', 'o' to '6',
        'p' to '7', 'q' to '7', 'r' to '7', 's' to '7',
        't' to '8', 'u' to '8', 'v' to '8',
        'w' to '9', 'x' to '9', 'y' to '9', 'z' to '9',
    )

    fun toT9(text: String): String = buildString(text.length) {
        for (ch in text.lowercase()) {
            T9_MAP[ch]?.let { append(it) }
        }
    }

    fun scoreContact(contact: ContactEntry, rawQuery: String): Int {
        val q = ContactIndex.normalizeName(rawQuery).lowercase()
        if (q.isEmpty()) return 1

        val tokens = q.split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return 1

        var totalScore = 0
        for (token in tokens) {
            val tokenScore = scoreSingleToken(contact, token)
            if (tokenScore <= 0) return 0
            totalScore += tokenScore
        }
        return totalScore
    }

    fun searchContacts(contacts: List<ContactEntry>, rawQuery: String): List<ContactEntry> {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return contacts

        return contacts
            .mapNotNull { contact ->
                val score = scoreContact(contact, trimmed)
                if (score > 0) contact to score else null
            }
            .sortedWith(compareByDescending<Pair<ContactEntry, Int>> { it.second }.thenBy { it.first.nameLower })
            .map { it.first }
    }

    /** Minimum query length before non-prefix (endsWith / contains) digit matching kicks in. */
    const val MIN_SUBSTRING_DIGITS = 3

    fun scoreDialpadDigits(contact: ContactEntry, rawDigitsQuery: String): Int {
        val digitsQuery = BdOperator.canonicalQueryDigits(rawDigitsQuery)
        if (digitsQuery.isEmpty()) return 0
        var best = 0

        for (digits in contact.digitsList) {
            when {
                digits.startsWith(digitsQuery) -> best = maxOf(best, 100)
                digitsQuery.length < MIN_SUBSTRING_DIGITS -> Unit
                digits.endsWith(digitsQuery) -> best = maxOf(best, 85)
                digits.contains(digitsQuery) -> best = maxOf(best, 75)
            }
        }

        for (wordT9 in contact.t9Words) {
            when {
                wordT9.startsWith(digitsQuery) -> best = maxOf(best, 70)
                wordT9.contains(digitsQuery) -> best = maxOf(best, 55)
            }
        }

        if (contact.t9Full.contains(digitsQuery)) {
            best = maxOf(best, 45)
        }

        return best
    }

    fun matchesNameOrT9(name: String, digitsQuery: String): Boolean {
        if (digitsQuery.isEmpty()) return false
        val lower = name.lowercase()
        if (lower.contains(digitsQuery)) return true
        val words = lower.split(' ', '-', '_', '.').filter { it.isNotEmpty() }
        if (words.any { toT9(it).contains(digitsQuery) }) return true
        return toT9(lower).contains(digitsQuery)
    }

    private fun scoreSingleToken(contact: ContactEntry, token: String): Int {
        var best = 0

        // 1. Name prefix / middle-word / end-of-word / substring match
        if (contact.nameLower.startsWith(token)) {
            best = maxOf(best, 120)
        }
        for (word in contact.nameWordsLower) {
            if (word.startsWith(token)) {
                best = maxOf(best, 95)
            } else if (word.contains(token)) {
                best = maxOf(best, 75)
            }
        }
        if (best == 0 && contact.nameLower.contains(token)) {
            best = maxOf(best, 65)
        }

        // 1b. Bangla phonetic: Latin typing finds Bengali-script names ("rahim" -> "রহিম")
        best = maxOf(best, BanglaPhonetic.score(token, contact.phoneticKeys))

        // 2. Initials match (e.g. "mar" -> "Md Abdur Rahman")
        if (token.length >= 2 && contact.initialsLower.contains(token)) {
            best = maxOf(best, 55)
        }

        // 3. Number digits match (anywhere in any phone number)
        val digitsToken = BdOperator.canonicalQueryDigits(token)
        if (digitsToken.isNotEmpty()) {
            for (digits in contact.digitsList) {
                when {
                    digits.startsWith(digitsToken) -> best = maxOf(best, 85)
                    digitsToken.length < MIN_SUBSTRING_DIGITS -> Unit
                    digits.endsWith(digitsToken) -> best = maxOf(best, 75)
                    digits.contains(digitsToken) -> best = maxOf(best, 65)
                }
            }
            // Also T9 match if user typed digits into the contacts search box
            if (digitsToken.length >= 2) {
                for (wordT9 in contact.t9Words) {
                    if (wordT9.startsWith(digitsToken)) best = maxOf(best, 50)
                    else if (wordT9.contains(digitsToken)) best = maxOf(best, 40)
                }
                if (contact.t9Full.contains(digitsToken)) best = maxOf(best, 35)
            }
        }

        // 4. Account label / email & Group match
        for (account in contact.accounts) {
            if (account.displayLabel.lowercase().contains(token) ||
                account.accountName.lowercase().contains(token)
            ) {
                best = maxOf(best, 30)
            }
        }
        for (group in contact.groups) {
            if (group.lowercase().contains(token)) {
                best = maxOf(best, 30)
            }
        }

        return best
    }
}
