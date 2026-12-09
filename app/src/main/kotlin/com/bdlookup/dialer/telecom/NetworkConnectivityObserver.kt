package com.bdlookup.dialer.telecom

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.bdlookup.dialer.domain.CallerLookupRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Resolves queued offline incoming-call lookups once the network is *validated* (has real
 * internet), e.g. after a CSFB call ends. Firing on bare `onAvailable` used to burn the queue's
 * retry attempts on captive/not-yet-connected networks.
 */
class NetworkConnectivityObserver(
    private val context: Context,
    private val repository: CallerLookupRepository,
    private val scope: CoroutineScope,
) {
    private val isProcessing = AtomicBoolean(false)

    @Volatile
    private var lastRunAtMs = 0L

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            if (networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            ) {
                triggerPendingResolution(force = false)
            }
        }
    }

    fun register() {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching { cm.registerDefaultNetworkCallback(callback) }
    }

    /** @param force true for a user-initiated "sync now" (skips the debounce). */
    fun triggerPendingResolution(force: Boolean = true) {
        val now = System.currentTimeMillis()
        if (!force && now - lastRunAtMs < MIN_INTERVAL_MS) return
        if (!isProcessing.compareAndSet(false, true)) return
        lastRunAtMs = now
        scope.launch {
            try {
                val resolved = repository.processPendingLookups()
                if (resolved.isNotEmpty()) {
                    CallNotificationHelper.showPostOfflineResolvedNotification(context, resolved)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Next validated-network event retries.
            } finally {
                isProcessing.set(false)
            }
        }
    }

    private companion object {
        const val MIN_INTERVAL_MS = 15_000L
    }
}
