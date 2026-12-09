package com.bdlookup.dialer.domain

import java.text.Normalizer

/**
 * Fast-scroll section buckets for the Contacts list: Latin A–Z first, then Bengali
 * vowels/consonants (অ … ঔ, ক … হ), then '#' for everything else.
 */
object ContactIndex {
    const val OTHER: Char = '#'

    val LATIN: List<Char> = ('A'..'Z').toList()

    /** Independent vowels and consonants in Bengali alphabetical order. */
    val BENGALI: List<Char> = listOf(
        'অ', 'আ', 'ই', 'ঈ', 'উ', 'ঊ', 'ঋ', 'এ', 'ঐ', 'ও', 'ঔ',
        'ক', 'খ', 'গ', 'ঘ', 'ঙ', 'চ', 'ছ', 'জ', 'ঝ', 'ঞ',
        'ট', 'ঠ', 'ড', 'ঢ', 'ণ', 'ত', 'থ', 'দ', 'ধ', 'ন',
        'প', 'ফ', 'ব', 'ভ', 'ম', 'য', 'র', 'ল', 'শ', 'ষ', 'স', 'হ',
    )

    /** Full ordered index used by the scroller (A–Z, Bengali, then '#'). */
    val FULL_INDEX: List<Char> = LATIN + BENGALI + OTHER

    private val ORDER: Map<Char, Int> = FULL_INDEX.withIndex().associate { it.value to it.index }

    // Letters with nukta / variants folded into their base bucket.
    private val BENGALI_FOLD: Map<Char, Char> = mapOf(
        'ড়' to 'ড', // ড় → ড
        'ঢ়' to 'ঢ', // ঢ় → ঢ
        'য়' to 'য', // য় → য
        'ৎ' to 'ত', // ৎ → ত
        'ৠ' to 'ঋ', // ৠ → ঋ
        'ঌ' to 'ই', // ঌ → ই
        'ৡ' to 'ই', // ৡ → ই
    )

    fun normalizeName(name: String): String = Normalizer.normalize(name.trim(), Normalizer.Form.NFC)

    fun bucketFor(name: String): Char {
        val first = normalizeName(name).firstOrNull() ?: return OTHER
        val upper = first.uppercaseChar()
        if (upper in 'A'..'Z') return upper
        val folded = BENGALI_FOLD[first] ?: first
        return if (folded in ORDER && folded != OTHER) folded else OTHER
    }

    fun orderOf(bucket: Char): Int = ORDER[bucket] ?: ORDER.getValue(OTHER)

    fun isBengali(bucket: Char): Boolean = bucket in BENGALI
}
