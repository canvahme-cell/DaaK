package com.bdlookup.dialer

import com.bdlookup.dialer.data.backup.BackupInvalidException
import com.bdlookup.dialer.data.backup.BackupPasswordRequiredException
import com.bdlookup.dialer.data.backup.BackupWrongPasswordException
import com.bdlookup.dialer.data.backup.ShieldBackupCodec
import com.bdlookup.dialer.data.remote.UpstreamConfig
import com.bdlookup.dialer.domain.BackupTagEntry
import com.bdlookup.dialer.domain.ShieldBackupPayload
import com.bdlookup.dialer.domain.SpeedDialEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShieldBackupCodecTest {
    private val payload = ShieldBackupPayload(
        exportedAtMs = 1_700_000_000_000L,
        blockedNumbers = listOf("+8801711223344"),
        blockedPrefixes = listOf("+880961"),
        customTags = listOf(BackupTagEntry("01812345678", "Loan Agent", isSpam = true)),
        speedDials = listOf(SpeedDialEntry("2", "01715049481", "Ammu")),
        rejectSmsTemplates = listOf("Busy, call later"),
        callNotes = mapOf("01715049481" to "Owes 500 taka"),
    )

    @Test
    fun plainRoundTrip() {
        val json = ShieldBackupCodec.encode(payload, password = null)
        assertFalse(ShieldBackupCodec.isEncrypted(json))
        val restored = ShieldBackupCodec.decode(json, password = null).payload
        assertEquals(listOf("01711223344"), restored.blockedNumbers) // normalized on import
        assertEquals(listOf("0961"), restored.blockedPrefixes)
        assertEquals("Owes 500 taka", restored.callNotes["01715049481"])
    }

    @Test
    fun encryptedRoundTripHidesContent() {
        val json = ShieldBackupCodec.encode(payload, password = "correct horse")
        assertTrue(ShieldBackupCodec.isEncrypted(json))
        assertFalse("call notes must not be readable", json.contains("Owes 500 taka"))
        assertFalse(json.contains("01715049481"))
        val restored = ShieldBackupCodec.decode(json, password = "correct horse").payload
        assertEquals(payload.customTags, restored.customTags)
        assertEquals(payload.speedDials, restored.speedDials)
    }

    @Test
    fun encryptionUsesRandomSaltAndIv() {
        val a = ShieldBackupCodec.encode(payload, "correct horse")
        val b = ShieldBackupCodec.encode(payload, "correct horse")
        assertTrue(a != b)
    }

    @Test(expected = BackupWrongPasswordException::class)
    fun wrongPasswordIsDetected() {
        val json = ShieldBackupCodec.encode(payload, password = "correct horse")
        ShieldBackupCodec.decode(json, password = "wrong horse")
    }

    @Test(expected = BackupPasswordRequiredException::class)
    fun encryptedWithoutPasswordAsksForOne() {
        ShieldBackupCodec.decode(ShieldBackupCodec.encode(payload, "correct horse"), password = null)
    }

    @Test(expected = IllegalArgumentException::class)
    fun shortPasswordRejected() {
        ShieldBackupCodec.encode(payload, "abc")
    }

    @Test
    fun legacyUnwrappedPayloadStillImports() {
        val legacy = """{"version":1,"exportedAtMs":1,"blockedNumbers":["01711223344"],"callNotes":{"01711223344":"hi"}}"""
        val restored = ShieldBackupCodec.decode(legacy, null).payload
        assertEquals(listOf("01711223344"), restored.blockedNumbers)
        assertEquals("hi", restored.callNotes["01711223344"])
    }

    @Test(expected = BackupInvalidException::class)
    fun malformedJsonRejectedWithTypedError() {
        ShieldBackupCodec.decode("{not json", null)
    }

    @Test(expected = BackupInvalidException::class)
    fun oversizedFileRejected() {
        ShieldBackupCodec.decode("x".repeat(ShieldBackupCodec.MAX_FILE_BYTES + 1), null)
    }

    @Test
    fun validationDropsInvalidEntriesAndCapsSizes() {
        val dirty = ShieldBackupPayload(
            exportedAtMs = 1,
            blockedNumbers = listOf("hello", "01711223344", "01711223344") + List(ShieldBackupCodec.MAX_BLOCKED + 10) { i -> "0171${(1_000_000 + i)}" },
            blockedPrefixes = listOf("016", "abc", "0961"),
            customTags = listOf(BackupTagEntry("not-a-number", "X"), BackupTagEntry("01812345678", "   "), BackupTagEntry("01812345678", "Ok")),
            speedDials = listOf(SpeedDialEntry("0", "01715049481", "zero"), SpeedDialEntry("12", "017", "x"), SpeedDialEntry("3", "hello", "h"), SpeedDialEntry("4", "01715049481", "")),
            rejectSmsTemplates = listOf("", "x".repeat(ShieldBackupCodec.MAX_TEMPLATE_CHARS + 1), "Fine"),
            callNotes = mapOf("bogus" to "note", "01715049481" to "   ", "01812345678" to "y".repeat(5_000)),
        )
        val report = ShieldBackupCodec.validate(dirty)
        val clean = report.payload
        assertEquals(ShieldBackupCodec.MAX_BLOCKED, clean.blockedNumbers.size)
        assertTrue("hello" !in clean.blockedNumbers)
        assertEquals(listOf("0961"), clean.blockedPrefixes)
        assertEquals(listOf(BackupTagEntry("01812345678", "Ok")), clean.customTags)
        assertEquals(listOf("4"), clean.speedDials.map { it.digit })
        assertEquals("01715049481", clean.speedDials.single().displayName) // blank name falls back to number
        assertEquals(listOf("Fine"), clean.rejectSmsTemplates)
        assertEquals(setOf("01812345678"), clean.callNotes.keys)
        assertEquals(ShieldBackupCodec.MAX_NOTE_CHARS, clean.callNotes.getValue("01812345678").length)
        assertTrue(report.droppedEntries > 0)
    }

    @Test
    fun proxyListParsing() {
        val nodes = UpstreamConfig.parseProxyList("1.2.3.4:8080:user:pass; bad-entry ;5.6.7.8:notaport:u:p;9.9.9.9:1:u:p")
        assertEquals(listOf("1.2.3.4:8080", "9.9.9.9:1"), nodes.map { it.key })
        assertFalse("credentials must not leak via toString", nodes.first().toString().contains("pass"))
        assertFalse(UpstreamConfig("", "", "", emptyList()).isConfigured)
        assertTrue(UpstreamConfig("https://example.test", "salt", "pw", emptyList()).isConfigured)
    }
}
