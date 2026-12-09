package com.bdlookup.dialer.data.backup

import com.bdlookup.dialer.domain.BackupTagEntry
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.ShieldBackupPayload
import com.bdlookup.dialer.domain.SpeedDialEntry
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class BackupPasswordRequiredException : Exception("This backup is encrypted. Enter its password.")
class BackupWrongPasswordException : Exception("Wrong password, or the backup file is damaged.")
class BackupInvalidException(message: String) : Exception(message)

/** Counts of what survived validation, for the "Restored …" banner. */
data class BackupValidationReport(
    val payload: ShieldBackupPayload,
    val droppedEntries: Int,
)

@Serializable
private data class EncryptedEnvelope(
    val format: String = FORMAT_ID,
    val encrypted: Boolean = true,
    val kdf: String = "PBKDF2WithHmacSHA256",
    val iterations: Int,
    val salt: String,
    val iv: String,
    val ciphertext: String,
)

@Serializable
private data class PlainEnvelope(
    val format: String = FORMAT_ID,
    val encrypted: Boolean = false,
    @SerialName("payload") val payload: ShieldBackupPayload,
)

private const val FORMAT_ID = "bd-shield-backup"

/**
 * Shield backup export/import.
 * - Optional password encryption: PBKDF2-HMAC-SHA256 (random 16-byte salt) → AES-256-GCM (random 12-byte IV).
 * - Strict validation & size limits on import; invalid entries are dropped, not trusted.
 * - Still reads the legacy unwrapped JSON payload written by older builds.
 */
object ShieldBackupCodec {
    const val MAX_FILE_BYTES = 2 * 1024 * 1024
    const val MAX_BLOCKED = 5_000
    const val MAX_TAGS = 5_000
    const val MAX_PREFIXES = 200
    const val MAX_TEMPLATES = 20
    const val MAX_TEMPLATE_CHARS = 160
    const val MAX_NOTES = 5_000
    const val MAX_NOTE_CHARS = 1_000
    const val MAX_NAME_CHARS = 100
    const val MIN_PASSWORD_CHARS = 6

    internal const val PBKDF2_ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private val random = SecureRandom()

    fun encode(payload: ShieldBackupPayload, password: String?): String {
        if (password.isNullOrEmpty()) {
            return json.encodeToString(PlainEnvelope.serializer(), PlainEnvelope(payload = payload))
        }
        require(password.length >= MIN_PASSWORD_CHARS) { "Password must be at least $MIN_PASSWORD_CHARS characters" }
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt, PBKDF2_ITERATIONS), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(FORMAT_ID.toByteArray(StandardCharsets.UTF_8))
        val plain = json.encodeToString(ShieldBackupPayload.serializer(), payload).toByteArray(StandardCharsets.UTF_8)
        val envelope = EncryptedEnvelope(
            iterations = PBKDF2_ITERATIONS,
            salt = b64(salt),
            iv = b64(iv),
            ciphertext = b64(cipher.doFinal(plain)),
        )
        return json.encodeToString(EncryptedEnvelope.serializer(), envelope)
    }

    fun isEncrypted(raw: String): Boolean = runCatching {
        val root = json.parseToJsonElement(raw).jsonObject
        root["format"]?.toString()?.contains(FORMAT_ID) == true && root["encrypted"]?.toString() == "true"
    }.getOrDefault(false)

    /** Decodes (and decrypts when needed) then validates. Throws the typed exceptions above. */
    fun decode(raw: String, password: String?): BackupValidationReport {
        if (raw.toByteArray(StandardCharsets.UTF_8).size > MAX_FILE_BYTES) {
            throw BackupInvalidException("Backup file is larger than 2 MB")
        }
        val root: JsonObject = runCatching { json.parseToJsonElement(raw).jsonObject }
            .getOrElse { throw BackupInvalidException("Not a valid Shield backup (malformed JSON)") }

        val payload: ShieldBackupPayload = when {
            root["format"] == null -> runCatching { json.decodeFromJsonElement(ShieldBackupPayload.serializer(), root) }
                .getOrElse { throw BackupInvalidException("Unrecognised backup structure") }
            isEncrypted(raw) -> {
                if (password.isNullOrEmpty()) throw BackupPasswordRequiredException()
                val env = runCatching { json.decodeFromJsonElement(EncryptedEnvelope.serializer(), root) }
                    .getOrElse { throw BackupInvalidException("Damaged encrypted backup") }
                if (env.iterations !in 10_000..2_000_000) throw BackupInvalidException("Unsupported key derivation settings")
                val plain = try {
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(
                        Cipher.DECRYPT_MODE,
                        deriveKey(password, unb64(env.salt), env.iterations),
                        GCMParameterSpec(GCM_TAG_BITS, unb64(env.iv)),
                    )
                    cipher.updateAAD(FORMAT_ID.toByteArray(StandardCharsets.UTF_8))
                    cipher.doFinal(unb64(env.ciphertext))
                } catch (_: AEADBadTagException) {
                    throw BackupWrongPasswordException()
                } catch (_: IllegalArgumentException) {
                    throw BackupInvalidException("Damaged encrypted backup")
                }
                runCatching { json.decodeFromString(ShieldBackupPayload.serializer(), String(plain, StandardCharsets.UTF_8)) }
                    .getOrElse { throw BackupInvalidException("Decrypted data is not a Shield backup") }
            }
            else -> runCatching { json.decodeFromJsonElement(PlainEnvelope.serializer(), root).payload }
                .getOrElse { throw BackupInvalidException("Unrecognised backup structure") }
        }
        return validate(payload)
    }

    fun validate(payload: ShieldBackupPayload): BackupValidationReport {
        var dropped = 0
        fun <T> List<T>.capped(max: Int): List<T> {
            if (size > max) dropped += size - max
            return take(max)
        }

        val blocked = payload.blockedNumbers.mapNotNull { raw ->
            cleanNumber(raw).also { if (it == null) dropped++ }
        }.distinct().capped(MAX_BLOCKED)

        val prefixes = payload.blockedPrefixes.mapNotNull { raw ->
            BdOperator.normalizePrefix(raw).also { if (it == null) dropped++ }
        }.distinct().capped(MAX_PREFIXES)

        val tags = payload.customTags.mapNotNull { tag ->
            val num = cleanNumber(tag.number)
            val name = tag.name.trim().take(MAX_NAME_CHARS)
            if (num == null || name.isEmpty()) {
                dropped++
                null
            } else {
                BackupTagEntry(number = num, name = name, isSpam = tag.isSpam)
            }
        }.distinctBy { it.number }.capped(MAX_TAGS)

        val speedDials = payload.speedDials.mapNotNull { sd ->
            val digit = sd.digit.trim()
            val num = sd.number.trim()
            if (digit.length != 1 || digit[0] !in '1'..'9' || !BdOperator.isPlausiblePhoneNumber(num)) {
                dropped++
                null
            } else {
                SpeedDialEntry(digit = digit, number = num, displayName = sd.displayName.trim().take(MAX_NAME_CHARS).ifEmpty { num })
            }
        }.distinctBy { it.digit }

        val templates = payload.rejectSmsTemplates.mapNotNull { t ->
            t.trim().takeIf { it.isNotEmpty() && it.length <= MAX_TEMPLATE_CHARS }.also { if (it == null) dropped++ }
        }.distinct().capped(MAX_TEMPLATES)

        val notes = LinkedHashMap<String, String>()
        for ((key, value) in payload.callNotes) {
            val num = cleanNumber(key)
            val note = value.trim()
            if (num == null || note.isEmpty()) {
                dropped++
                continue
            }
            if (notes.size >= MAX_NOTES) {
                dropped++
                continue
            }
            notes[num] = note.take(MAX_NOTE_CHARS)
        }

        return BackupValidationReport(
            payload = payload.copy(
                blockedNumbers = blocked,
                blockedPrefixes = prefixes,
                customTags = tags,
                speedDials = speedDials,
                rejectSmsTemplates = templates,
                callNotes = notes,
            ),
            droppedEntries = dropped,
        )
    }

    /** Canonical storage key for a number from a backup, or null if it is not a plausible phone number. */
    private fun cleanNumber(raw: String): String? {
        if (!BdOperator.isPlausiblePhoneNumber(raw)) return null
        return BdOperator.canonicalKey(raw).takeIf { it.isNotEmpty() }
    }

    private fun deriveKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS)
        try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    private fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text)
}
