package com.bdlookup.dialer.domain

import kotlinx.coroutines.flow.Flow

/**
 * Abstraction boundary for caller resolution and caching. Today it is backed by the device
 * contacts, an on-device cache and a direct live lookup; a self-hosted backend broker can replace
 * the live data source behind this interface without touching UI, ViewModels or Telecom services.
 *
 * Privacy contract (which calls may send a number off the device):
 * - [getInstantMatch], [isSavedContact], [isBlocked], [searchCachedIdentities]: local only.
 * - [lookup], [lookupForIncomingCall], [processPendingLookups], [preWarmRecentNumbers]:
 *   may call the live lookup for numbers that are not saved contacts.
 */
interface CallerLookupRepository {
    /** Local + live lookup for a number the user asked about. Never throws (except cancellation). */
    suspend fun lookup(rawNumber: String, forceRefresh: Boolean = false): LookupOutcome

    /**
     * Lookup while an INCOMING call rings. Concurrent callers for the same number share one request,
     * which keeps running even if the caller is cancelled. Null = unknown, offline (queued) or not found.
     */
    suspend fun lookupForIncomingCall(rawNumber: String): CallerIdentity?

    /** Contacts, then the on-device cache / your tags. Never touches the network. */
    suspend fun getInstantMatch(rawNumber: String): CallerIdentity?

    /** True if the number belongs to one of the user's saved contacts. Never touches the network. */
    suspend fun isSavedContact(rawNumber: String): Boolean

    suspend fun searchCachedIdentities(query: String, limit: Int = 10): List<CallerIdentity>
    suspend fun saveCustomTag(rawNumber: String, name: String, isSpam: Boolean)
    suspend fun setBlocked(rawNumber: String, blocked: Boolean, reason: String = "User blocked")
    suspend fun isBlocked(rawNumber: String): Boolean
    suspend fun queuePendingLookup(rawNumber: String)
    suspend fun processPendingLookups(): List<CallerIdentity>
    suspend fun preWarmRecentNumbers(numbers: List<String>, maxCount: Int = 8)
    fun observeStats(): Flow<CacheStats>
    fun observeBlockedNumbers(): Flow<Set<String>>
    suspend fun getRecentCachedIdentities(limit: Int = 50): List<CallerIdentity>
    suspend fun clearCache()
    suspend fun exportCustomTagsAndBlocked(): Pair<List<BackupTagEntry>, List<String>>
    suspend fun importBackupEntries(tags: List<BackupTagEntry>, blockedNumbers: List<String>)
}
