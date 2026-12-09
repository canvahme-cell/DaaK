package com.bdlookup.dialer

import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.CallDirection
import com.bdlookup.dialer.domain.CallLogEntry
import com.bdlookup.dialer.domain.CallerIdentity
import com.bdlookup.dialer.domain.ContactAccountCategory
import com.bdlookup.dialer.domain.ContactAccountSource
import com.bdlookup.dialer.domain.ContactDraft
import com.bdlookup.dialer.domain.ContactEntry
import com.bdlookup.dialer.domain.ContactIndex
import com.bdlookup.dialer.domain.ContactPhoneDraft
import com.bdlookup.dialer.domain.HybridContactSearch
import com.bdlookup.dialer.domain.LookupSource
import com.bdlookup.dialer.domain.PhoneNumberItem
import com.bdlookup.dialer.domain.RecentsGrouping
import com.bdlookup.dialer.domain.SimAccountOption
import com.bdlookup.dialer.domain.SimLabels
import com.bdlookup.dialer.domain.TrustLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchGroupingAndModelsTest {
    private val phoneAcc = ContactAccountSource("Phone", "local", ContactAccountCategory.PHONE, "Phone")

    private fun contact(id: Long, name: String, vararg raw: String) = ContactEntry(
        id = id,
        lookupKey = null,
        name = name,
        primaryNumber = raw.first(),
        normalizedNumber = BdOperator.normalizeBdNumber(raw.first()),
        operator = BdOperator.fromNumber(raw.first()),
        numbers = raw.map { PhoneNumberItem(it, BdOperator.normalizeBdNumber(it), "Mobile", BdOperator.fromNumber(it), phoneAcc) },
        accounts = listOf(phoneAcc),
        groups = emptyList(),
    )

    // ---- hybrid search (H-16) ----

    @Test
    fun search_matchesNationalContactWithInternationalQuery() {
        val national = contact(1, "Rahim", "01715049481")
        assertEquals(listOf("Rahim"), HybridContactSearch.searchContacts(listOf(national), "+8801715049481").map { it.name })
        assertEquals(listOf("Rahim"), HybridContactSearch.searchContacts(listOf(national), "+88017150").map { it.name })
        assertTrue(HybridContactSearch.scoreDialpadDigits(national, "8801715") > 0)
    }

    @Test
    fun search_matchesInternationalContactWithNationalQuery() {
        val intl = contact(2, "Karim", "+880 1812-345678")
        assertEquals(listOf("Karim"), HybridContactSearch.searchContacts(listOf(intl), "01812345678").map { it.name })
        assertEquals(100, HybridContactSearch.scoreDialpadDigits(intl, "0181"))
    }

    @Test
    fun search_shortDigitQueriesOnlyMatchPrefixes() {
        val c = contact(3, "Nila", "01715049481")
        assertEquals(0, HybridContactSearch.scoreDialpadDigits(c, "49")) // would be a noisy 'contains' match
        assertEquals(100, HybridContactSearch.scoreDialpadDigits(c, "01"))
        assertTrue(HybridContactSearch.scoreDialpadDigits(c, "481") > 0)
    }

    @Test
    fun search_bengaliNamesAreNfcNormalised() {
        val c = contact(4, "রহিম", "01715049481")
        assertEquals(listOf("রহিম"), HybridContactSearch.searchContacts(listOf(c), "রহি").map { it.name })
    }

    // ---- Bengali index ----

    @Test
    fun contactIndex_bucketsLatinBengaliAndOther() {
        assertEquals('R', ContactIndex.bucketFor("rahim"))
        assertEquals('ক', ContactIndex.bucketFor("করিম"))
        assertEquals('আ', ContactIndex.bucketFor("আব্দুল"))
        assertEquals('ড', ContactIndex.bucketFor("ড়া")) // ড়া folds into ড
        assertEquals('#', ContactIndex.bucketFor("123 Office"))
        assertEquals('#', ContactIndex.bucketFor(""))
        assertTrue(ContactIndex.orderOf('Z') < ContactIndex.orderOf('অ'))
        assertTrue(ContactIndex.orderOf('ক') < ContactIndex.orderOf('হ'))
        assertTrue(ContactIndex.orderOf('হ') < ContactIndex.orderOf('#'))
    }

    // ---- Recents grouping ----

    private fun log(id: Long, number: String, ts: Long, dir: CallDirection = CallDirection.INCOMING, sim: String? = null) =
        CallLogEntry(
            id = id,
            number = number,
            normalizedNumber = BdOperator.normalizeBdNumber(number),
            cachedOrContactName = null,
            operator = BdOperator.fromNumber(number),
            direction = dir,
            timestampMs = ts,
            durationSeconds = 0,
            simSlotLabel = sim,
        )

    @Test
    fun recentsGrouping_mergesSameNumberAcrossFormats() {
        val groups = RecentsGrouping.group(
            listOf(
                log(1, "01715049481", 100),
                log(2, "+8801715049481", 300, CallDirection.MISSED, "SIM 2"),
                log(3, "01812345678", 200),
                log(4, "01715049481", 50, CallDirection.OUTGOING),
            )
        )
        assertEquals(2, groups.size)
        val first = groups[0]
        assertEquals("01715049481", first.key)
        assertEquals(3, first.count)
        assertEquals(2L, first.latest.id) // newest call drives direction & SIM badge
        assertEquals(CallDirection.MISSED, first.latest.direction)
        assertEquals("SIM 2", first.latest.simSlotLabel)
        assertEquals(listOf(2L, 1L, 4L), first.entries.map { it.id })
        assertEquals(1, groups[1].count)
    }

    @Test
    fun recentsGrouping_handlesEmptyAndHiddenNumbers() {
        assertTrue(RecentsGrouping.group(emptyList()).isEmpty())
        val groups = RecentsGrouping.group(listOf(log(7, "", 10), log(8, "", 20)))
        assertEquals(2, groups.size) // private numbers are never merged together
    }

    // ---- SIM labels (M-1) ----

    @Test
    fun simLabels_stripRedundantOemNames() {
        assertNull(SimLabels.cleanCarrier("SIM1"))
        assertNull(SimLabels.cleanCarrier("SIM 1"))
        assertNull(SimLabels.cleanCarrier("Slot-2"))
        assertEquals("Grameenphone", SimLabels.cleanCarrier("SIM1: Grameenphone"))
        assertEquals("Robi", SimLabels.cleanCarrier("Robi"))
        assertEquals("SIM 1", SimLabels.buildLabel(1, "SIM1"))
        assertEquals("SIM 2 • Banglalink", SimLabels.buildLabel(2, "Banglalink"))
    }

    @Test
    fun simLabels_resolveExactAliasesOnly() {
        val sims = listOf(
            SimAccountOption("1", "SIM 1 • GP", 1, aliases = setOf("1", "8988012345678901234")),
            SimAccountOption("11", "SIM 2 • Robi", 2, aliases = setOf("11")),
        )
        assertEquals("11", SimLabels.resolve("11", sims)?.id)
        assertEquals("1", SimLabels.resolve("8988012345678901234", sims)?.id)
        assertNull(SimLabels.resolve("111", sims)) // substring matching used to pick the wrong SIM
        assertNull(SimLabels.resolve(null, sims))
    }

    // ---- model hygiene (H-17 & equality) ----

    @Test
    fun toString_redactsNumbersAndNames() {
        val identity = CallerIdentity("01715049481", "Abdur Rahman", BdOperator.GRAMEENPHONE, TrustLevel.TRUSTWORTHY, LookupSource.CONTACTS)
        val text = identity.toString()
        assertFalse(text.contains("01715049481"))
        assertFalse(text.contains("Abdur Rahman"))
        assertTrue(text.contains("481"))
        assertFalse(log(1, "01715049481", 1).toString().contains("01715049481"))
        assertFalse(contact(1, "Abdur Rahman", "01715049481").toString().contains("Rahman"))
    }

    @Test
    fun callerIdentity_equalityIgnoresTimestamp() {
        val a = CallerIdentity("01715049481", "A", BdOperator.GRAMEENPHONE, TrustLevel.TRUSTWORTHY, LookupSource.LOCAL_CACHE, timestampMs = 1)
        val b = a.copy(timestampMs = 2)
        assertEquals(a, b)
        assertEquals(1, setOf(a, b).size)
    }

    @Test
    fun contactDraft_comparesPhotoContent() {
        val a = ContactDraft("A", listOf(ContactPhoneDraft("017")), photoBytes = byteArrayOf(1, 2, 3))
        val b = a.copy(photoBytes = byteArrayOf(1, 2, 3))
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertFalse(a == a.copy(photoBytes = null))
    }
}
