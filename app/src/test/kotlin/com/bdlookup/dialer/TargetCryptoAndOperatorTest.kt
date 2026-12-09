package com.bdlookup.dialer

import com.bdlookup.dialer.data.crypto.TargetCrypto
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.ContactAccountCategory
import com.bdlookup.dialer.domain.ContactAccountSource
import com.bdlookup.dialer.domain.ContactEntry
import com.bdlookup.dialer.domain.HybridContactSearch
import com.bdlookup.dialer.domain.PhoneNumberItem
import com.bdlookup.dialer.domain.TrustLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class TargetCryptoAndOperatorTest {

    @Test
    fun normalizeBdNumber_handlesAllFormats() {
        assertEquals("01715049481", BdOperator.normalizeBdNumber("01715049481"))
        assertEquals("01715049481", BdOperator.normalizeBdNumber("+8801715049481"))
        assertEquals("01715049481", BdOperator.normalizeBdNumber("88017-1504-9481"))
        assertEquals("01812345678", BdOperator.normalizeBdNumber("00880 1812 345678"))
        assertNull(BdOperator.normalizeBdNumber("017150"))
        assertNull(BdOperator.normalizeBdNumber("02123456789"))
    }

    @Test
    fun operatorDetection_mapsAllBangladeshiCarriers() {
        assertEquals(BdOperator.GRAMEENPHONE, BdOperator.fromNumber("01715049481"))
        assertEquals(BdOperator.GRAMEENPHONE, BdOperator.fromNumber("01312345678"))
        assertEquals(BdOperator.ROBI, BdOperator.fromNumber("01812345678"))
        assertEquals(BdOperator.BANGLALINK, BdOperator.fromNumber("01911223344"))
        assertEquals(BdOperator.BANGLALINK, BdOperator.fromNumber("01411223344"))
        assertEquals(BdOperator.AIRTEL, BdOperator.fromNumber("01611223344"))
        assertEquals(BdOperator.TELETALK, BdOperator.fromNumber("01511223344"))
    }

    @Test
    fun trustLevel_evaluatesCorrectly() {
        assertEquals(TrustLevel.TRUSTWORTHY, TrustLevel.evaluate("Abdur Rahman"))
        assertEquals(TrustLevel.TRUSTWORTHY, TrustLevel.evaluate("Ali"))
        assertEquals(TrustLevel.SUSPICIOUS, TrustLevel.evaluate("Al"))
        assertEquals(TrustLevel.HIGH_RISK, TrustLevel.evaluate("Identity Unverified"))
        assertEquals(TrustLevel.BLOCKED, TrustLevel.evaluate("Abdur Rahman", isBlocked = true))
    }

    @Test
    fun decodeTokenInternal_reversesHexAndBase64() {
        val original = "jwt-token-123"
        val b64 = Base64.getEncoder().encodeToString(original.toByteArray(StandardCharsets.UTF_8))
        val hex = b64.toByteArray(StandardCharsets.ISO_8859_1).joinToString("") { "%02x".format(it) }
        val encoded = hex.reversed()

        assertEquals(original, TargetCrypto.decodeTokenInternal(encoded))
        assertNull(TargetCrypto.decodeTokenInternal("zz"))
    }

    @Test
    fun generateTargetSignature_producesSha256Hex() {
        val sig = TargetCrypto(signSalt = "test-salt", aesPassword = "").generateTargetSignature(
            number = "01715049481",
            token = "tok",
            timestampMs = 1700000000000L,
            fingerprint = "fp",
        )
        assertEquals(64, sig.length)
        assertTrue(sig.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun decryptTargetResponse_decryptsAesGcmAndJsonFallback() {
        // Test-only password: the real one lives in local.properties, never in source.
        val password = "unit-test-password-not-a-secret"
        val crypto = TargetCrypto(signSalt = "test-salt", aesPassword = password)
        val plain = crypto.decryptTargetResponse("""{"name":"Its Me","carrier":"Grameenphone"}""")
        assertEquals("Its Me", plain?.name)
        assertEquals("Grameenphone", plain?.carrier)

        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val keyBytes = factory.generateSecret(
            PBEKeySpec(password.toCharArray(), "salt".toByteArray(), 100_000, 256)
        ).encoded
        val key = SecretKeySpec(keyBytes, "AES")
        val iv = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val out = cipher.doFinal("""{"name":"Encrypted User","carrier":"Robi"}""".toByteArray(StandardCharsets.UTF_8))
        val ct = out.copyOfRange(0, out.size - 16)
        val tag = out.copyOfRange(out.size - 16, out.size)
        val formatted = "${iv.toHex()}:${tag.toHex()}:${ct.toHex()}"

        val decrypted = crypto.decryptTargetResponse(formatted)
        assertEquals("Encrypted User", decrypted?.name)
        assertEquals("Robi", decrypted?.carrier)
    }

    @Test
    fun hybridContactSearch_matchesMiddleLastTokensInitialsDigitsAndT9() {
        val googleAcc = ContactAccountSource("work@gmail.com", "com.google", ContactAccountCategory.GOOGLE, "work@gmail.com")
        val phoneAcc = ContactAccountSource("Phone", "local", ContactAccountCategory.PHONE, "Phone")
        val contacts = listOf(
            ContactEntry(
                id = 1L,
                lookupKey = null,
                name = "Md Abdur Rahman",
                primaryNumber = "01715049481",
                normalizedNumber = "01715049481",
                operator = BdOperator.GRAMEENPHONE,
                numbers = listOf(PhoneNumberItem("01715049481", "01715049481", "Mobile", BdOperator.GRAMEENPHONE, googleAcc)),
                accounts = listOf(googleAcc),
                groups = listOf("Family"),
            ),
            ContactEntry(
                id = 2L,
                lookupKey = null,
                name = "Karim Hossain",
                primaryNumber = "01812345678",
                normalizedNumber = "01812345678",
                operator = BdOperator.ROBI,
                numbers = listOf(PhoneNumberItem("01812345678", "01812345678", "Mobile", BdOperator.ROBI, phoneAcc)),
                accounts = listOf(phoneAcc),
                groups = listOf("Office"),
            ),
        )

        // Middle word & last word matching
        assertEquals(listOf("Md Abdur Rahman"), HybridContactSearch.searchContacts(contacts, "abdur").map { it.name })
        assertEquals(listOf("Md Abdur Rahman"), HybridContactSearch.searchContacts(contacts, "hman").map { it.name })
        // Out-of-order multi-token matching
        assertEquals(listOf("Md Abdur Rahman"), HybridContactSearch.searchContacts(contacts, "rahman md").map { it.name })
        // Initials matching
        assertEquals(listOf("Md Abdur Rahman"), HybridContactSearch.searchContacts(contacts, "mar").map { it.name })
        // Any-position digits matching
        assertEquals(listOf("Md Abdur Rahman"), HybridContactSearch.searchContacts(contacts, "9481").map { it.name })
        // Group & account matching
        assertEquals(listOf("Karim Hossain"), HybridContactSearch.searchContacts(contacts, "office").map { it.name })
        assertEquals(listOf("Md Abdur Rahman"), HybridContactSearch.searchContacts(contacts, "work@gmail").map { it.name })
        // T9 dialpad matching across middle/last words ("7246" = RAHM)
        assertTrue(HybridContactSearch.scoreDialpadDigits(contacts[0], "7246") > 0)
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
