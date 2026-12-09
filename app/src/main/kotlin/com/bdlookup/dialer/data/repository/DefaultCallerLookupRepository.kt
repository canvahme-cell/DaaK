package com.bdlookup.dialer.data.repository

import com.bdlookup.dialer.data.local.DeviceContactsAndLogsDataSource
import com.bdlookup.dialer.data.local.LocalCacheDataSource
import com.bdlookup.dialer.data.remote.LiveLookupSource
import com.bdlookup.dialer.data.remote.UpstreamLookupResult
import com.bdlookup.dialer.data.remote.UpstreamNotConfiguredException
import com.bdlookup.dialer.data.remote.UpstreamDefinitiveException
import com.bdlookup.dialer.data.remote.UpstreamNotFoundException
import com.bdlookup.dialer.data.remote.UpstreamUnverifiedException
import com.bdlookup.dialer.domain.LookupOutcome
import com.bdlookup.dialer.domain.BackupTagEntry
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.CacheStats
import com.bdlookup.dialer.domain.CallerIdentity
import com.bdlookup.dialer.domain.CallerLookupRepository
import com.bdlookup.dialer.domain.LookupSource
import com.bdlookup.dialer.domain.TrustLevel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

class DefaultCallerLookupRepository(
    private val localCache: LocalCacheDataSource,
    private val contactsAndLogs: DeviceContactsAndLogsDataSource,
    private val upstream: LiveLookupSource,
    /** Application-lifetime scope: incoming lookups must outlive the Telecom service that asked. */
    private val appScope: CoroutineScope,
) : CallerLookupRepository {

    private val inFlightLookups = ConcurrentHashMap<String, CompletableDeferred<LookupOutcome>>()
    private val inFlightIncoming = ConcurrentHashMap<String, Deferred<CallerIdentity?>>()

    init {
        appScope.launch { localCache.refreshObservables() }
    }

    /**
     * Local-only identity: saved contact first (any country), then the on-device cache / tags.
     * A spam mark the user put on a saved contact's number is kept (contact name, spam flag).
     */
    override suspend fun getInstantMatch(rawNumber: String): CallerIdentity? {
        val key = BdOperator.canonicalKey(rawNumber)
        if (key.isEmpty()) return null
        val normalized = BdOperator.normalizeBdNumber(rawNumber)
        val blocked = isBlocked(key)

        val contactMatch = contactsAndLogs.findContactInfoByNumber(rawNumber)
        if (contactMatch != null) {
            val tag = localCache.getCustomTag(key)
            val spam = tag?.isSpam == true
            return CallerIdentity(
                number = normalized ?: key,
                name = contactMatch.name,
                operator = tag?.operator?.takeIf { it != BdOperator.UNKNOWN } ?: BdOperator.fromNumber(key),
                trustLevel = TrustLevel.evaluate(contactMatch.name, isBlocked = blocked, source = LookupSource.CONTACTS, isSpam = spam),
                source = LookupSource.CONTACTS,
                photoUri = contactMatch.photoUri,
                isBlocked = blocked,
                isSpam = spam,
            )
        }

        return localCache.getCachedIdentity(normalized ?: return null)
    }

    override suspend fun isSavedContact(rawNumber: String): Boolean =
        contactsAndLogs.findContactInfoByNumber(rawNumber) != null

    /**
     * Shared by IncomingCallScreeningService and DialerInCallService: one network lookup per ringing
     * number, run in the application scope so it survives the screening service being unbound.
     */
    override suspend fun lookupForIncomingCall(rawNumber: String): CallerIdentity? {
        val normalized = BdOperator.normalizeBdNumber(rawNumber) ?: return null
        val deferred = inFlightIncoming.computeIfAbsent(normalized) { key ->
            appScope.async {
                try {
                    resolveIncoming(key)
                } finally {
                    inFlightIncoming.remove(key)
                }
            }
        }
        return deferred.await()
    }

    private suspend fun resolveIncoming(normalized: String): CallerIdentity? {
        getInstantMatch(normalized)?.let { return it }
        if (!upstream.isConfigured) return null

        val blocked = isBlocked(normalized)
        return try {
            val live = upstream.lookupIncomingFast(normalized)
            toIdentityAndCache(normalized, live, blocked)
        } catch (e: CancellationException) {
            throw e
        } catch (_: UpstreamDefinitiveException) {
            null // not found / unverified: nothing to show, nothing to retry
        } catch (_: Throwable) {
            // Offline / timed out: resolve automatically once a validated network returns.
            localCache.queuePending(normalized)
            null
        }
    }

    override suspend fun lookup(rawNumber: String, forceRefresh: Boolean): LookupOutcome {
        val normalized = BdOperator.normalizeBdNumber(rawNumber)
            ?: return LookupOutcome.Invalid(rawNumber.trim())

        val blocked = isBlocked(normalized)
        if (!forceRefresh) {
            val contactMatch = contactsAndLogs.findContactInfoByNumber(normalized)
            if (contactMatch != null) {
                return LookupOutcome.Found(
                    CallerIdentity(
                        number = normalized,
                        name = contactMatch.name,
                        operator = BdOperator.fromNumber(normalized),
                        trustLevel = TrustLevel.evaluate(contactMatch.name, isBlocked = blocked, source = LookupSource.CONTACTS),
                        source = LookupSource.CONTACTS,
                        photoUri = contactMatch.photoUri,
                        isBlocked = blocked,
                    )
                )
            }

            localCache.getCachedIdentity(normalized)?.let { cached ->
                return LookupOutcome.Found(cached)
            }
        }
        if (!upstream.isConfigured) {
            // A user tag still wins on a forced refresh even without a live lookup.
            return localCache.getCustomTag(normalized)?.let { LookupOutcome.Found(it) }
                ?: LookupOutcome.Disabled(normalized)
        }

        val newDeferred = CompletableDeferred<LookupOutcome>()
        val existing = inFlightLookups.putIfAbsent(normalized, newDeferred)
        if (existing != null) {
            return existing.await()
        }

        return try {
            val outcome = try {
                LookupOutcome.Found(toIdentityAndCache(normalized, upstream.lookupLive(normalized), blocked))
            } catch (e: CancellationException) {
                throw e
            } catch (_: UpstreamUnverifiedException) {
                LookupOutcome.Unverified(normalized)
            } catch (_: UpstreamNotFoundException) {
                LookupOutcome.NotFound(normalized)
            } catch (_: UpstreamNotConfiguredException) {
                LookupOutcome.Disabled(normalized)
            } catch (_: Throwable) {
                LookupOutcome.Offline(normalized)
            }
            newDeferred.complete(outcome)
            outcome
        } catch (e: CancellationException) {
            newDeferred.completeExceptionally(e)
            throw e
        } finally {
            inFlightLookups.remove(normalized, newDeferred)
        }
    }

    private suspend fun toIdentityAndCache(
        normalized: String,
        live: UpstreamLookupResult,
        blocked: Boolean,
    ): CallerIdentity {
        val identity = CallerIdentity(
            number = normalized,
            name = live.name,
            // MNP: prefer the carrier reported by upstream over the historic prefix.
            operator = BdOperator.resolve(normalized, live.operatorHint),
            trustLevel = TrustLevel.evaluate(live.name, isBlocked = blocked, source = live.source),
            source = live.source,
            isBlocked = blocked,
        )
        if (!live.shouldCache) return identity
        // Never replaces a CUSTOM_TAG row (see LocalCacheDataSource.saveCachedIdentity). When the
        // user has tagged this number, their tag wins everywhere — including the value returned
        // here after a force refresh — and we only learn the live carrier (MNP) for it.
        val written = localCache.saveCachedIdentity(identity)
        if (!written) {
            localCache.getCustomTag(normalized)?.let { tag ->
                if (BdOperator.fromCarrierName(live.operatorHint) != null && tag.operator != identity.operator) {
                    localCache.updateOperator(normalized, identity.operator.displayName)
                }
                return localCache.getCustomTag(normalized) ?: tag
            }
        }
        return identity
    }

    override suspend fun searchCachedIdentities(query: String, limit: Int): List<CallerIdentity> {
        return localCache.searchCached(query, limit)
    }

    override suspend fun saveCustomTag(rawNumber: String, name: String, isSpam: Boolean) {
        val normalized = BdOperator.canonicalKey(rawNumber)
        if (normalized.isBlank() || name.isBlank()) return
        val blocked = isBlocked(normalized)
        // Keep an operator learned from a live lookup (MNP) instead of resetting it to the prefix guess.
        val knownOperator = localCache.getCachedIdentity(normalized)?.operator?.takeIf { it != BdOperator.UNKNOWN }
        val identity = CallerIdentity(
            number = normalized,
            name = name.trim(),
            operator = knownOperator ?: BdOperator.fromNumber(normalized),
            trustLevel = TrustLevel.evaluate(name.trim(), isBlocked = blocked, source = LookupSource.CUSTOM_TAG, isSpam = isSpam),
            source = LookupSource.CUSTOM_TAG,
            isBlocked = blocked,
            isSpam = isSpam,
        )
        localCache.saveCachedIdentity(identity)
    }

    override suspend fun setBlocked(rawNumber: String, blocked: Boolean, reason: String) {
        val normalized = BdOperator.canonicalKey(rawNumber)
        if (normalized.isBlank()) return
        localCache.setBlocked(normalized, blocked, reason)
    }

    override suspend fun isBlocked(rawNumber: String): Boolean {
        val normalized = BdOperator.canonicalKey(rawNumber)
        if (normalized.isBlank()) return false
        return localCache.isBlockedFast(normalized) ?: localCache.isBlocked(normalized)
    }

    override suspend fun queuePendingLookup(rawNumber: String) {
        val normalized = BdOperator.normalizeBdNumber(rawNumber) ?: return
        if (getInstantMatch(normalized) == null) {
            localCache.queuePending(normalized)
        }
    }

    override suspend fun processPendingLookups(): List<CallerIdentity> {
        if (!upstream.isConfigured) return emptyList()
        val pending = localCache.getPendingNumbers(limit = 8)
        if (pending.isEmpty()) return emptyList()
        val newlyResolved = mutableListOf<CallerIdentity>()
        for (number in pending) {
            when (val outcome = lookup(number)) {
                is LookupOutcome.Found -> {
                    newlyResolved.add(outcome.identity)
                    localCache.removePending(number)
                }
                // Definitive answers are not worth retrying.
                is LookupOutcome.NotFound, is LookupOutcome.Unverified,
                is LookupOutcome.Disabled, is LookupOutcome.Invalid -> localCache.removePending(number)
                is LookupOutcome.Offline -> localCache.incrementPendingAttempt(number)
            }
        }
        return newlyResolved
    }

    override suspend fun preWarmRecentNumbers(numbers: List<String>, maxCount: Int) {
        if (!upstream.isConfigured) return
        val uniqueUnknown = numbers
            .mapNotNull { BdOperator.normalizeBdNumber(it) }
            .distinct()
            .filter { getInstantMatch(it) == null }
            .take(maxCount)
        for (number in uniqueUnknown) {
            lookup(number)
        }
    }

    override fun observeStats(): Flow<CacheStats> = localCache.observeStats()

    override fun observeBlockedNumbers(): Flow<Set<String>> = localCache.observeBlockedNumbers()

    override suspend fun getRecentCachedIdentities(limit: Int): List<CallerIdentity> {
        return localCache.getRecentCached(limit)
    }

    override suspend fun clearCache() {
        localCache.clearCache()
    }

    override suspend fun exportCustomTagsAndBlocked(): Pair<List<BackupTagEntry>, List<String>> {
        return localCache.exportCustomTagsAndBlocked()
    }

    override suspend fun importBackupEntries(tags: List<BackupTagEntry>, blockedNumbers: List<String>) {
        localCache.importBackupEntries(tags, blockedNumbers)
    }
}
