package com.bdlookup.dialer.data.crypto

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class TargetDecryptedPayload(
    val name: String? = null,
    val carrier: String? = null,
    val number: String? = null,
)

/**
 * Kotlin port of the upstream token decoding, SHA-256 request signing,
 * and PBKDF2 + AES-256-GCM decryption logic from `src/lib/hybrid-engine.ts`.
 *
 * The salt/password are injected (from BuildConfig, sourced from local.properties) instead of
 * being hardcoded. They still ship inside the APK, so this is NOT a secret boundary: moving the
 * signing/decryption to a self-hosted backend broker is the only real fix before a public release.
 */
class TargetCrypto(
    private val signSalt: String,
    aesPassword: String,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val cachedAesKey: SecretKeySpec? by lazy {
        if (aesPassword.isEmpty()) return@lazy null
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(
            aesPassword.toCharArray(),
            PBKDF2_SALT.toByteArray(StandardCharsets.UTF_8),
            PBKDF2_ITERATIONS,
            KEY_LENGTH_BITS,
        )
        SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    val isConfigured: Boolean get() = signSalt.isNotEmpty()

    fun generateTargetSignature(
        number: String,
        token: String,
        timestampMs: Long,
        fingerprint: String,
    ): String {
        val raw = "$number:$token:$timestampMs:$fingerprint$signSalt"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun decryptTargetResponse(encryptedData: String): TargetDecryptedPayload? {
        val trimmed = encryptedData.trim()
        if (trimmed.startsWith("{")) {
            return runCatching { json.decodeFromString<TargetDecryptedPayload>(trimmed) }.getOrNull()
        }

        val parts = trimmed.split(":")
        if (parts.size != 3) return null
        val key = cachedAesKey ?: return null

        return runCatching {
            val iv = hexToBytes(parts[0])
            val authTag = hexToBytes(parts[1])
            val ciphertext = hexToBytes(parts[2])
            val combined = ByteArray(ciphertext.size + authTag.size)
            System.arraycopy(ciphertext, 0, combined, 0, ciphertext.size)
            System.arraycopy(authTag, 0, combined, ciphertext.size, authTag.size)

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            val jsonText = String(cipher.doFinal(combined), StandardCharsets.UTF_8)
            json.decodeFromString<TargetDecryptedPayload>(jsonText)
        }.getOrNull()
    }

    companion object {
        private const val PBKDF2_SALT = "salt"
        private const val PBKDF2_ITERATIONS = 100_000
        private const val KEY_LENGTH_BITS = 256
        private const val GCM_TAG_BITS = 128

        /**
         * Reverses the encoded string, converts 2-char hex pairs to ASCII, and Base64-decodes to UTF-8.
         */
        fun decodeTokenInternal(encoded: String): String? {
            return try {
                val reversed = encoded.reversed()
                if (reversed.length < 2) return null
                val asciiBytes = ByteArray(reversed.length / 2)
                for (i in asciiBytes.indices) {
                    asciiBytes[i] = reversed.substring(i * 2, i * 2 + 2).toInt(16).toByte()
                }
                val base64Str = String(asciiBytes, StandardCharsets.ISO_8859_1)
                String(Base64.getDecoder().decode(base64Str.trim()), StandardCharsets.UTF_8)
            } catch (_: Throwable) {
                null
            }
        }

        internal fun hexToBytes(hex: String): ByteArray {
            require(hex.length % 2 == 0) { "Odd hex length" }
            val out = ByteArray(hex.length / 2)
            for (i in out.indices) {
                out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
            return out
        }
    }
}
