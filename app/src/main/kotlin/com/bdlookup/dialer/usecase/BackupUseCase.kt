package com.bdlookup.dialer.usecase

import com.bdlookup.dialer.data.backup.BackupInvalidException
import com.bdlookup.dialer.data.backup.BackupPasswordRequiredException
import com.bdlookup.dialer.data.backup.BackupWrongPasswordException
import com.bdlookup.dialer.data.backup.ShieldBackupCodec
import com.bdlookup.dialer.data.local.DialerPreferences
import com.bdlookup.dialer.domain.CallerLookupRepository
import com.bdlookup.dialer.domain.ShieldBackupPayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Result of an import attempt, for the ViewModel to render. */
sealed interface ImportResult {
    data class Restored(val tags: Int, val blocked: Int, val skipped: Int) : ImportResult
    data object NeedsPassword : ImportResult
    data object WrongPassword : ImportResult
    data class Invalid(val message: String) : ImportResult
}

/**
 * Shield backup export / import: builds the payload from the repository + preferences, runs the
 * (optionally encrypted) codec off the main thread, and merges a validated import back in.
 */
class BackupUseCase(
    private val repository: CallerLookupRepository,
    private val preferences: DialerPreferences,
) {
    suspend fun export(password: String?): String {
        val (tags, blocked) = repository.exportCustomTagsAndBlocked()
        val payload = ShieldBackupPayload(
            exportedAtMs = System.currentTimeMillis(),
            blockedNumbers = blocked,
            blockedPrefixes = preferences.blockedPrefixes.value,
            customTags = tags,
            speedDials = preferences.speedDials.value.values.toList(),
            rejectSmsTemplates = preferences.rejectSmsTemplates.value,
            callNotes = preferences.callNotes.value,
        )
        return withContext(Dispatchers.Default) { ShieldBackupCodec.encode(payload, password) }
    }

    fun isEncrypted(raw: String): Boolean = ShieldBackupCodec.isEncrypted(raw)

    suspend fun import(raw: String, password: String?): ImportResult {
        val report = try {
            withContext(Dispatchers.Default) { ShieldBackupCodec.decode(raw, password) }
        } catch (_: BackupPasswordRequiredException) {
            return ImportResult.NeedsPassword
        } catch (_: BackupWrongPasswordException) {
            return ImportResult.WrongPassword
        } catch (e: BackupInvalidException) {
            return ImportResult.Invalid(e.message ?: "Not a valid Shield backup")
        } catch (_: Exception) {
            return ImportResult.Invalid("Import failed: not a valid Shield backup")
        }
        apply(report.payload)
        return ImportResult.Restored(report.payload.customTags.size, report.payload.blockedNumbers.size, report.droppedEntries)
    }

    private suspend fun apply(payload: ShieldBackupPayload) {
        repository.importBackupEntries(payload.customTags, payload.blockedNumbers)
        if (payload.blockedPrefixes.isNotEmpty()) {
            preferences.replaceBlockedPrefixes((preferences.blockedPrefixes.value + payload.blockedPrefixes).distinct())
        }
        if (payload.speedDials.isNotEmpty()) {
            val merged = preferences.speedDials.value.toMutableMap()
            payload.speedDials.forEach { merged[it.digit] = it }
            preferences.replaceSpeedDials(merged)
        }
        if (payload.rejectSmsTemplates.isNotEmpty()) {
            preferences.replaceRejectSmsTemplates((preferences.rejectSmsTemplates.value + payload.rejectSmsTemplates).distinct())
        }
        if (payload.callNotes.isNotEmpty()) {
            preferences.replaceCallNotes(preferences.callNotes.value + payload.callNotes)
        }
    }
}
