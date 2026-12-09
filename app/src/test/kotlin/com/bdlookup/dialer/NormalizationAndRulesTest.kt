package com.bdlookup.dialer

import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.LookupSource
import com.bdlookup.dialer.domain.PrefixRules
import com.bdlookup.dialer.domain.TrustLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NormalizationAndRulesTest {

    // ---- normalization ----

    @Test
    fun normalize_acceptsDroppedLeadingZero() {
        assertEquals("01715049481", BdOperator.normalizeBdNumber("1715049481"))
        assertEquals("01715049481", BdOperator.normalizeBdNumber("171-504-9481"))
    }

    @Test
    fun normalize_rejectsUnassignedMobilePrefixes() {
        assertNull(BdOperator.normalizeBdNumber("01012345678"))
        assertNull(BdOperator.normalizeBdNumber("01112345678"))
        assertNull(BdOperator.normalizeBdNumber("01212345678"))
        assertNull(BdOperator.normalizeBdNumber("+8801212345678"))
    }

    @Test
    fun normalize_leavesForeignNumbersAlone() {
        assertNull(BdOperator.normalizeBdNumber("+12025550123"))
        assertNull(BdOperator.normalizeBdNumber("+1715049481")) // '+' + 10 digits is not a BD national number
        assertEquals(BdOperator.UNKNOWN, BdOperator.fromNumber("+12025550123"))
    }

    @Test
    fun canonicalQueryDigits_bridgesInternationalAndNational() {
        assertEquals("01715", BdOperator.canonicalQueryDigits("+88 01715"))
        assertEquals("01715", BdOperator.canonicalQueryDigits("0088 01715"))
        assertEquals("01715", BdOperator.canonicalQueryDigits("01715"))
        assertEquals("9481", BdOperator.canonicalQueryDigits("9481"))
    }

    @Test
    fun toInternationalDigits_keepsForeignCountryCodes() {
        assertEquals("8801715049481", BdOperator.toInternationalDigits("01715049481"))
        assertEquals("8801715049481", BdOperator.toInternationalDigits("+8801715049481"))
        assertEquals("447700900123", BdOperator.toInternationalDigits("+44 7700 900123"))
        assertEquals("447700900123", BdOperator.toInternationalDigits("0044 7700 900123"))
    }

    @Test
    fun plausiblePhoneNumber_rejectsText() {
        assertTrue(BdOperator.isPlausiblePhoneNumber("01715049481"))
        assertTrue(BdOperator.isPlausiblePhoneNumber("+44 7700 900123"))
        assertTrue(BdOperator.isPlausiblePhoneNumber("999"))
        assertFalse(BdOperator.isPlausiblePhoneNumber("hello"))
        assertFalse(BdOperator.isPlausiblePhoneNumber("12"))
        assertFalse(BdOperator.isPlausiblePhoneNumber("017+15"))
        assertFalse(BdOperator.isPlausiblePhoneNumber(""))
    }

    @Test
    fun mnp_carrierHintOverridesPrefix() {
        // 019… is historically Banglalink, but the number was ported to Grameenphone.
        assertEquals(BdOperator.GRAMEENPHONE, BdOperator.resolve("01911223344", "Grameenphone"))
        assertEquals(BdOperator.ROBI, BdOperator.resolve("01711223344", "Robi Axiata"))
        assertEquals(BdOperator.BANGLALINK, BdOperator.resolve("01911223344", null))
        assertEquals(BdOperator.BANGLALINK, BdOperator.resolve("01911223344", "some unknown carrier"))
        assertEquals(BdOperator.AIRTEL, BdOperator.fromDisplayName("airtel"))
    }

    // ---- prefix rules ----

    @Test
    fun normalizePrefix_requiresFourDigitsInNationalForm() {
        assertEquals("0161", BdOperator.normalizePrefix("+880161"))
        assertEquals("0161", BdOperator.normalizePrefix("880161"))
        assertEquals("0161", BdOperator.normalizePrefix("0161"))
        assertNull(BdOperator.normalizePrefix("016"))
        assertNull(BdOperator.normalizePrefix("+88016")) // → "016", only 3 digits
        assertNull(BdOperator.normalizePrefix("01a6"))
        assertNull(BdOperator.normalizePrefix(""))
    }

    @Test
    fun prefixRules_matchAcrossFormats() {
        val rules = listOf("+880961")
        assertTrue(PrefixRules.matches("09612345678", rules))
        assertTrue(PrefixRules.matches("+8809612345678", rules))
        assertFalse(PrefixRules.matches("01712345678", rules))

        val national = listOf("01611")
        assertTrue(PrefixRules.matches("+8801611223344", national))
        assertTrue(PrefixRules.matches("01611223344", national))
        assertFalse(PrefixRules.matches("01612223344", national))
    }

    @Test
    fun prefixRules_ignoreInvalidShortPrefixes() {
        // A legacy 3-digit rule like "880" or "016" would have blocked whole operators.
        assertFalse(PrefixRules.matches("01611223344", listOf("016", "880", "01")))
        assertFalse(PrefixRules.matches("01611223344", emptyList()))
    }

    // ---- trust exemptions ----

    @Test
    fun trust_contactsAreAlwaysTrustworthy() {
        assertEquals(TrustLevel.TRUSTWORTHY, TrustLevel.evaluate("Mom", source = LookupSource.CONTACTS))
        assertEquals(TrustLevel.TRUSTWORTHY, TrustLevel.evaluate("Ma", source = LookupSource.CONTACTS))
        assertEquals(TrustLevel.TRUSTWORTHY, TrustLevel.evaluate("Unknown Courier", source = LookupSource.CONTACTS))
        assertEquals(TrustLevel.TRUSTWORTHY, TrustLevel.evaluate("Unknown", source = LookupSource.CONTACTS))
        // ...unless the user explicitly blocked the number.
        assertEquals(TrustLevel.BLOCKED, TrustLevel.evaluate("Mom", isBlocked = true, source = LookupSource.CONTACTS))
    }

    @Test
    fun trust_onlyPlaceholderNamesAreHighRisk() {
        assertEquals(TrustLevel.HIGH_RISK, TrustLevel.evaluate(TrustLevel.UNVERIFIED_NAME, source = LookupSource.LIVE_DIRECT))
        assertEquals(TrustLevel.HIGH_RISK, TrustLevel.evaluate("unknown", source = LookupSource.LIVE_PROXY))
        assertEquals(TrustLevel.HIGH_RISK, TrustLevel.evaluate("  ", source = LookupSource.LOCAL_CACHE))
        assertEquals(TrustLevel.TRUSTWORTHY, TrustLevel.evaluate("Unknown Brand Ltd", source = LookupSource.LIVE_DIRECT))
        assertEquals(TrustLevel.TRUSTWORTHY, TrustLevel.evaluate("Bhai", source = LookupSource.LOCAL_CACHE))
        assertEquals(TrustLevel.SUSPICIOUS, TrustLevel.evaluate("X", source = LookupSource.LIVE_DIRECT))
    }

    @Test
    fun trust_spamAndTags() {
        assertEquals(TrustLevel.HIGH_RISK, TrustLevel.evaluate("Loan Agent", source = LookupSource.CUSTOM_TAG, isSpam = true))
        assertEquals(TrustLevel.TRUSTWORTHY, TrustLevel.evaluate("Dr", source = LookupSource.CUSTOM_TAG))
    }
}
