package com.bdlookup.dialer.data.local

import androidx.core.database.sqlite.transaction
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.bdlookup.dialer.domain.BackupTagEntry
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.CacheStats
import com.bdlookup.dialer.domain.CallerIdentity
import com.bdlookup.dialer.domain.HybridContactSearch
import com.bdlookup.dialer.domain.LookupSource
import com.bdlookup.dialer.domain.TrustLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

class LocalCacheDataSource(
    private val dbHelper: DialerDatabaseHelper,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Upper bound on non-tag cache rows (injectable for tests). */
    private val maxLiveRows: Int = MAX_LIVE_ROWS,
) {
    private val statsFlow = MutableStateFlow(CacheStats(cachedCount = 0, blockedCount = 0, pendingQueueCount = 0))
    private val blockedFlow = MutableStateFlow<Set<String>>(emptySet())

    @Volatile
    private var blockedLoaded = false

    suspend fun refreshObservables() = withContext(Dispatchers.IO) {
        val db = dbHelper.readableDatabase
        val cachedCount = queryCount(db, "phone_cache")
        val pendingCount = queryCount(db, "pending_lookups", "attemptCount < $MAX_PENDING_ATTEMPTS")
        val blockedSet = queryBlockedNumbers(db)
        statsFlow.value = CacheStats(
            cachedCount = cachedCount,
            blockedCount = blockedSet.size,
            pendingQueueCount = pendingCount,
        )
        blockedFlow.value = blockedSet
        blockedLoaded = true
    }

    /**
     * In-memory blocked check for the screening hot path (no disk I/O once loaded).
     * Returns null until the set has been loaded at least once.
     */
    fun isBlockedFast(normalizedNumber: String): Boolean? =
        if (blockedLoaded) normalizedNumber in blockedFlow.value else null

    fun observeStats(): Flow<CacheStats> = statsFlow.asStateFlow()

    fun observeBlockedNumbers(): Flow<Set<String>> = blockedFlow.asStateFlow()

    suspend fun getCachedIdentity(normalizedNumber: String): CallerIdentity? = withContext(Dispatchers.IO) {
        val db = dbHelper.readableDatabase
        val blocked = isBlockedInternal(db, normalizedNumber)
        db.rawQuery(
            "SELECT number, name, source, cachedAt, isSpam, operator FROM phone_cache WHERE number = ? LIMIT 1",
            arrayOf(normalizedNumber),
        ).use { cursor ->
            if (!cursor.moveToFirst()) return@withContext null
            val source = cursor.getString(2)
            val cachedAt = cursor.getLong(3)
            // Live results expire so stale names get re-verified; the user's own tags never expire.
            if (source != LookupSource.CUSTOM_TAG.name && clock() - cachedAt > LIVE_TTL_MS) {
                return@withContext null
            }
            rowToIdentity(
                number = cursor.getString(0),
                name = cursor.getString(1),
                rawSource = source,
                cachedAt = cachedAt,
                isSpam = cursor.getInt(4) == 1,
                blocked = blocked,
                storedOperator = cursor.getString(5),
            )
        }
    }

    /** The user's CUSTOM_TAG row for this number, if any (tags never expire). */
    suspend fun getCustomTag(normalizedNumber: String): CallerIdentity? =
        getCachedIdentity(normalizedNumber)?.takeIf { it.source == LookupSource.CUSTOM_TAG }

    /**
     * Records a live carrier (MNP) on an existing row without touching the user's tag name/spam flag.
     */
    suspend fun updateOperator(normalizedNumber: String, operatorDisplayName: String) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply { put("operator", operatorDisplayName) }
        dbHelper.writableDatabase.update("phone_cache", values, "number = ?", arrayOf(normalizedNumber))
    }

    suspend fun searchCached(query: String, limit: Int = 10): List<CallerIdentity> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()
        val db = dbHelper.readableDatabase
        val blockedSet = queryBlockedNumbers(db)
        val digitsOnly = BdOperator.stripToDigits(trimmed)
        val pattern = "%${digitsOnly.ifEmpty { trimmed }}%"
        val namePattern = "%$trimmed%"
        val out = LinkedHashMap<String, CallerIdentity>()
        db.rawQuery(
            """
            SELECT number, name, source, cachedAt, isSpam
            FROM phone_cache
            WHERE number LIKE ? OR LOWER(name) LIKE LOWER(?)
            ORDER BY
                CASE WHEN number LIKE ? THEN 0 ELSE 1 END,
                cachedAt DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(pattern, namePattern, "${digitsOnly.ifEmpty { trimmed }}%", limit.toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val num = cursor.getString(0)
                out[num] = rowToIdentity(
                    number = num,
                    name = cursor.getString(1),
                    rawSource = cursor.getString(2),
                    cachedAt = cursor.getLong(3),
                    isSpam = cursor.getInt(4) == 1,
                    blocked = num in blockedSet,
                )
            }
        }
        // Also support T9 digits matching against cached names
        if (out.size < limit && digitsOnly.length >= 2) {
            db.rawQuery(
                "SELECT number, name, source, cachedAt, isSpam FROM phone_cache ORDER BY cachedAt DESC LIMIT 250",
                null,
            ).use { cursor ->
                while (cursor.moveToNext() && out.size < limit) {
                    val num = cursor.getString(0)
                    if (out.containsKey(num)) continue
                    val name = cursor.getString(1)
                    if (HybridContactSearch.matchesNameOrT9(name, digitsOnly)) {
                        out[num] = rowToIdentity(
                            number = num,
                            name = name,
                            rawSource = cursor.getString(2),
                            cachedAt = cursor.getLong(3),
                            isSpam = cursor.getInt(4) == 1,
                            blocked = num in blockedSet,
                        )
                    }
                }
            }
        }
        out.values.toList()
    }

    /**
     * Persists an identity. A LIVE result never overwrites the user's CUSTOM_TAG row (their manual
     * label / spam mark wins); a CUSTOM_TAG always replaces whatever is cached.
     * @return true if the row was written.
     */
    suspend fun saveCachedIdentity(identity: CallerIdentity): Boolean = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val values = ContentValues().apply {
            put("number", identity.number)
            put("name", identity.name)
            put("operator", identity.operator.displayName)
            put("source", identity.source.name)
            put("cachedAt", clock())
            put("isSpam", if (identity.isSpam) 1 else 0)
        }
        var written = false
        db.transaction {
            val isCustomTag = identity.source == LookupSource.CUSTOM_TAG
            val existingSource = db.rawQuery(
                "SELECT source FROM phone_cache WHERE number = ? LIMIT 1",
                arrayOf(identity.number),
            ).use { c -> if (c.moveToFirst()) c.getString(0) else null }
            if (isCustomTag || existingSource != LookupSource.CUSTOM_TAG.name) {
                db.insertWithOnConflict("phone_cache", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                written = true
            }
            db.delete("pending_lookups", "number = ?", arrayOf(identity.number))
            pruneLocked(db)
        }
        refreshObservables()
        written
    }

    /** Keeps the live cache bounded (newest [maxLiveRows]) and drops exhausted queue rows. */
    private fun pruneLocked(db: SQLiteDatabase) {
        db.execSQL(
            """
            DELETE FROM phone_cache WHERE source != ? AND number IN (
                SELECT number FROM phone_cache WHERE source != ?
                ORDER BY cachedAt DESC LIMIT -1 OFFSET $maxLiveRows
            )
            """.trimIndent(),
            arrayOf(LookupSource.CUSTOM_TAG.name, LookupSource.CUSTOM_TAG.name),
        )
        db.delete("pending_lookups", "attemptCount >= ?", arrayOf(MAX_PENDING_ATTEMPTS.toString()))
    }

    suspend fun getRecentCached(limit: Int = 50): List<CallerIdentity> = withContext(Dispatchers.IO) {
        val db = dbHelper.readableDatabase
        val blockedSet = queryBlockedNumbers(db)
        val out = mutableListOf<CallerIdentity>()
        db.rawQuery(
            "SELECT number, name, source, cachedAt, isSpam FROM phone_cache ORDER BY cachedAt DESC LIMIT ?",
            arrayOf(limit.toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val number = cursor.getString(0)
                out.add(
                    rowToIdentity(
                        number = number,
                        name = cursor.getString(1),
                        rawSource = cursor.getString(2),
                        cachedAt = cursor.getLong(3),
                        isSpam = cursor.getInt(4) == 1,
                        blocked = number in blockedSet,
                    )
                )
            }
        }
        out
    }

    suspend fun setBlocked(normalizedNumber: String, blocked: Boolean, reason: String) =
        withContext(Dispatchers.IO) {
            val db = dbHelper.writableDatabase
            if (blocked) {
                val values = ContentValues().apply {
                    put("number", normalizedNumber)
                    put("reason", reason)
                    put("createdAt", System.currentTimeMillis())
                }
                db.insertWithOnConflict("blocked_numbers", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            } else {
                db.delete("blocked_numbers", "number = ?", arrayOf(normalizedNumber))
            }
            refreshObservables()
        }

    suspend fun isBlocked(normalizedNumber: String): Boolean = withContext(Dispatchers.IO) {
        isBlockedInternal(dbHelper.readableDatabase, normalizedNumber)
    }

    suspend fun queuePending(normalizedNumber: String) = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val values = ContentValues().apply {
            put("number", normalizedNumber)
            put("queuedAt", System.currentTimeMillis())
            put("attemptCount", 0)
        }
        db.insertWithOnConflict("pending_lookups", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        refreshObservables()
    }

    suspend fun getPendingNumbers(limit: Int = 10): List<String> = withContext(Dispatchers.IO) {
        val list = mutableListOf<String>()
        dbHelper.readableDatabase.rawQuery(
            "SELECT number FROM pending_lookups WHERE attemptCount < ? ORDER BY queuedAt DESC LIMIT ?",
            arrayOf(MAX_PENDING_ATTEMPTS.toString(), limit.toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(cursor.getString(0))
            }
        }
        list
    }

    suspend fun incrementPendingAttempt(normalizedNumber: String) = withContext(Dispatchers.IO) {
        dbHelper.writableDatabase.execSQL(
            "UPDATE pending_lookups SET attemptCount = attemptCount + 1 WHERE number = ?",
            arrayOf(normalizedNumber),
        )
        refreshObservables()
    }

    suspend fun removePending(normalizedNumber: String) = withContext(Dispatchers.IO) {
        dbHelper.writableDatabase.delete("pending_lookups", "number = ?", arrayOf(normalizedNumber))
        refreshObservables()
    }

    suspend fun clearCache() = withContext(Dispatchers.IO) {
        dbHelper.writableDatabase.delete("phone_cache", null, null)
        refreshObservables()
    }

    suspend fun exportCustomTagsAndBlocked(): Pair<List<BackupTagEntry>, List<String>> = withContext(Dispatchers.IO) {
        val db = dbHelper.readableDatabase
        val tags = mutableListOf<BackupTagEntry>()
        db.rawQuery(
            "SELECT number, name, isSpam FROM phone_cache WHERE source = ? OR isSpam = 1",
            arrayOf(LookupSource.CUSTOM_TAG.name),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                tags.add(
                    BackupTagEntry(
                        number = cursor.getString(0),
                        name = cursor.getString(1),
                        isSpam = cursor.getInt(2) == 1,
                    )
                )
            }
        }
        val blocked = queryBlockedNumbers(db).sorted()
        tags to blocked
    }

    suspend fun importBackupEntries(
        tags: List<BackupTagEntry>,
        blockedNumbers: List<String>,
    ) = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val now = clock()
        db.transaction {
            tags.forEach { tag ->
                val norm = BdOperator.canonicalKey(tag.number)
                if (norm.isEmpty()) return@forEach
                val values = ContentValues().apply {
                    put("number", norm)
                    put("name", tag.name)
                    put("operator", BdOperator.fromNumber(norm).displayName)
                    put("source", LookupSource.CUSTOM_TAG.name)
                    put("cachedAt", now)
                    put("isSpam", if (tag.isSpam) 1 else 0)
                }
                db.insertWithOnConflict("phone_cache", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            blockedNumbers.forEach { raw ->
                val norm = BdOperator.canonicalKey(raw)
                if (norm.isEmpty()) return@forEach
                val values = ContentValues().apply {
                    put("number", norm)
                    put("reason", "Restored from backup")
                    put("createdAt", now)
                }
                db.insertWithOnConflict("blocked_numbers", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
        }
        refreshObservables()
    }

    private fun rowToIdentity(
        number: String,
        name: String,
        rawSource: String,
        cachedAt: Long,
        isSpam: Boolean,
        blocked: Boolean,
        storedOperator: String? = null,
    ): CallerIdentity {
        val source = if (rawSource == LookupSource.CUSTOM_TAG.name) LookupSource.CUSTOM_TAG else LookupSource.LOCAL_CACHE
        return CallerIdentity(
            number = number,
            name = name,
            // The stored operator may come from the live carrier field (MNP-aware); fall back to the prefix.
            operator = BdOperator.fromDisplayName(storedOperator) ?: BdOperator.fromNumber(number),
            trustLevel = TrustLevel.evaluate(name, isBlocked = blocked, source = source, isSpam = isSpam),
            source = source,
            isBlocked = blocked,
            isSpam = isSpam,
            timestampMs = cachedAt,
        )
    }

    private fun isBlockedInternal(db: SQLiteDatabase, normalizedNumber: String): Boolean {
        db.rawQuery(
            "SELECT 1 FROM blocked_numbers WHERE number = ? LIMIT 1",
            arrayOf(normalizedNumber),
        ).use { cursor ->
            return cursor.moveToFirst()
        }
    }

    private fun queryCount(db: SQLiteDatabase, table: String, where: String? = null): Int {
        val sql = if (where == null) "SELECT COUNT(*) FROM $table" else "SELECT COUNT(*) FROM $table WHERE $where"
        db.rawQuery(sql, null).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    private fun queryBlockedNumbers(db: SQLiteDatabase): Set<String> {
        val result = mutableSetOf<String>()
        db.rawQuery("SELECT number FROM blocked_numbers", null).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(cursor.getString(0))
            }
        }
        return result
    }

    companion object {
        /** Live lookups older than this are re-verified on next use. */
        const val LIVE_TTL_MS = 30L * 24 * 60 * 60 * 1000

        /** Upper bound on non-tag cache rows. */
        const val MAX_LIVE_ROWS = 5_000
        const val MAX_PENDING_ATTEMPTS = 5
    }
}
