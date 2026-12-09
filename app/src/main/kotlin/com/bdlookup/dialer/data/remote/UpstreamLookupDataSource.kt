package com.bdlookup.dialer.data.remote

import com.bdlookup.dialer.data.crypto.TargetCrypto
import com.bdlookup.dialer.domain.LookupSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class UpstreamLookupResult(
    val name: String,
    val operatorHint: String?,
    val source: LookupSource,
    val shouldCache: Boolean,
)

/** Upstream gave a definitive answer (no retry): see the two subclasses. */
sealed class UpstreamDefinitiveException(message: String) : IOException(message)

/** Upstream answered but has no identity for this number. Not retried by the offline queue. */
class UpstreamNotFoundException(message: String) : UpstreamDefinitiveException(message)

/** Upstream answered UPSTREAM_ERROR: it could not verify an identity. Not retried. */
class UpstreamUnverifiedException : UpstreamDefinitiveException("Identity could not be verified")

/** Live lookup is not configured in this build (see local.properties keys in app/build.gradle.kts). */
class UpstreamNotConfiguredException : IOException("Live lookup is not configured in this build")

data class ProxyNode(
    val host: String,
    val port: Int,
    val username: String,
    val password: String,
) {
    val key: String get() = "$host:$port"

    override fun toString(): String = "ProxyNode($host:$port)"
}

/**
 * Runtime configuration for the live lookup. Built from BuildConfig fields that are sourced from
 * `local.properties` (never committed). Swap this data source for a self-hosted backend broker
 * before any public / Play Store release.
 */
data class UpstreamConfig(
    val baseUrl: String,
    val signSalt: String,
    val aesPassword: String,
    val proxies: List<ProxyNode>,
) {
    /** HTTPS only. Plain http is accepted for the loopback address so tests can use MockWebServer. */
    val isConfigured: Boolean
        get() = signSalt.isNotEmpty() && (
            baseUrl.startsWith("https://") ||
                baseUrl.startsWith("http://127.0.0.1") || baseUrl.startsWith("http://localhost")
            )

    override fun toString(): String = "UpstreamConfig(configured=$isConfigured, proxies=${proxies.size})"

    companion object {
        /** Parses `host:port:user:pass;host:port:user:pass`. Malformed entries are ignored. */
        fun parseProxyList(raw: String): List<ProxyNode> = raw.split(';', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { entry ->
                val parts = entry.split(':')
                if (parts.size != 4) return@mapNotNull null
                val port = parts[1].toIntOrNull() ?: return@mapNotNull null
                ProxyNode(parts[0], port, parts[2], parts[3])
            }
    }
}

private data class ProxyHealth(
    val cooldownUntilMs: Long = 0L,
    val avgLatencyMs: Long = 1_500L,
)

private data class CachedToken(val token: String, val expiresAtMs: Long)

private class UpstreamHttpException(
    val statusCode: Int,
    val errorCode: String?,
    message: String,
) : IOException(message)

@Serializable
private data class ClientTokenResponse(
    val success: Boolean = false,
    val token: String? = null,
)

/**
 * The live (network) lookup behind the repository. Today: [UpstreamLookupDataSource].
 * Later: a self-hosted backend broker. Tests use a fake.
 */
interface LiveLookupSource {
    val isConfigured: Boolean
    suspend fun lookupIncomingFast(normalizedNumber: String): UpstreamLookupResult
    suspend fun lookupLive(normalizedNumber: String): UpstreamLookupResult
}

/**
 * On-device Kotlin port of `src/lib/hybrid-engine.ts`:
 * - Direct-first using a pooled keep-alive OkHttpClient
 * - Failover to a raced proxy pool on rate-limit/block
 * - Every HTTP call is cancellable: losing racers are aborted via [Call.cancel]
 * - Client tokens are cached per route for [TOKEN_TTL_MS] to save a round trip
 * - Recognizes UPSTREAM_ERROR (HTTP 400 or 503) as "Identity Unverified"
 */
class UpstreamLookupDataSource(
    private val config: UpstreamConfig,
) : LiveLookupSource {
    private val json = Json { ignoreUnknownKeys = true }
    private val crypto = TargetCrypto(config.signSalt, config.aesPassword)
    private val sharedConnectionPool = ConnectionPool(8, 5, TimeUnit.MINUTES)

    private val directClient: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(sharedConnectionPool)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(7, TimeUnit.SECONDS)
        .build()

    private val proxyClients = ConcurrentHashMap<String, OkHttpClient>()
    private val proxyHealth = ConcurrentHashMap<String, ProxyHealth>()
    private val tokenCache = ConcurrentHashMap<String, CachedToken>()

    @Volatile
    private var directCooldownUntilMs: Long = 0L

    override val isConfigured: Boolean get() = config.isConfigured

    /** Tight-budget race used while the phone is ringing (before CSFB drops mobile data). */
    override suspend fun lookupIncomingFast(normalizedNumber: String): UpstreamLookupResult {
        ensureConfigured()
        val racers = buildList<suspend () -> UpstreamLookupResult> {
            add { executeTargetLookup(DIRECT_KEY, directClient, normalizedNumber, LookupSource.LIVE_DIRECT) }
            getRankedProxies().take(2).forEach { node -> add { executeWithProxyTracked(node, normalizedNumber) } }
        }
        return withTimeoutOrNull(INCOMING_BUDGET_MS) { race(racers) }
            ?: throw IOException("Incoming fast lookup timed out or offline")
    }

    override suspend fun lookupLive(normalizedNumber: String): UpstreamLookupResult {
        ensureConfigured()
        if (System.currentTimeMillis() >= directCooldownUntilMs) {
            try {
                return mapUnverified(LookupSource.LIVE_DIRECT) {
                    executeTargetLookup(DIRECT_KEY, directClient, normalizedNumber, LookupSource.LIVE_DIRECT)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: UpstreamDefinitiveException) {
                throw e
            } catch (directErr: Throwable) {
                // Only real HTTP refusals put the direct route on cooldown. A plain IOException just
                // means we are offline / flaky, so we should retry direct as soon as the network returns.
                if (directErr is UpstreamHttpException) {
                    val rateLimited = directErr.statusCode in setOf(401, 403, 429)
                    directCooldownUntilMs = System.currentTimeMillis() + if (rateLimited) 10 * 60_000L else 60_000L
                } else if (config.proxies.isEmpty()) {
                    throw directErr
                }
                return fetchViaProxyPool(normalizedNumber)
            }
        }

        return try {
            fetchViaProxyPool(normalizedNumber)
        } catch (e: CancellationException) {
            throw e
        } catch (proxyErr: Throwable) {
            // Last-resort direct retry if the proxy pool failed completely
            try {
                mapUnverified(LookupSource.LIVE_DIRECT) {
                    executeTargetLookup(DIRECT_KEY, directClient, normalizedNumber, LookupSource.LIVE_DIRECT)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                throw proxyErr
            }
        }
    }

    private suspend fun fetchViaProxyPool(normalizedNumber: String): UpstreamLookupResult {
        val ranked = getRankedProxies()
        if (ranked.isEmpty()) throw IOException("No proxy route available")
        val raceBatch = ranked.take(3)
        race(raceBatch.map { node -> suspend { executeWithProxyTracked(node, normalizedNumber) } })?.let { return it }
        val fallback = ranked.drop(3).firstOrNull() ?: throw IOException("Proxy pool exhausted")
        return executeWithProxyTracked(fallback, normalizedNumber)
    }

    /**
     * Runs all racers concurrently; first success wins and the rest are cancelled (which aborts
     * their in-flight OkHttp calls). A definitive "not found" also wins. Returns null if all fail.
     */
    private suspend fun race(racers: List<suspend () -> UpstreamLookupResult>): UpstreamLookupResult? = coroutineScope {
        if (racers.isEmpty()) return@coroutineScope null
        val winner = CompletableDeferred<Result<UpstreamLookupResult>?>()
        val remaining = AtomicInteger(racers.size)
        val jobs = racers.map { racer ->
            launch {
                try {
                    winner.complete(Result.success(racer()))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: UpstreamDefinitiveException) {
                    winner.complete(Result.failure(e))
                } catch (_: Throwable) {
                    if (remaining.decrementAndGet() == 0) winner.complete(null)
                }
            }
        }
        try {
            winner.await()?.getOrThrow()
        } finally {
            jobs.forEach { it.cancel() }
        }
    }

    private suspend fun executeWithProxyTracked(node: ProxyNode, normalizedNumber: String): UpstreamLookupResult {
        val startedAt = System.currentTimeMillis()
        return try {
            val res = mapUnverified(LookupSource.LIVE_PROXY) {
                executeTargetLookup(node.key, getOrCreateProxyClient(node), normalizedNumber, LookupSource.LIVE_PROXY)
            }
            recordProxySuccess(node, System.currentTimeMillis() - startedAt)
            res
        } catch (e: CancellationException) {
            throw e
        } catch (e: UpstreamDefinitiveException) {
            recordProxySuccess(node, System.currentTimeMillis() - startedAt)
            throw e
        } catch (e: Throwable) {
            recordProxyFailure(node, isProxyAuthError(e))
            throw e
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private inline fun mapUnverified(source: LookupSource, block: () -> UpstreamLookupResult): UpstreamLookupResult {
        return try {
            block()
        } catch (e: UpstreamHttpException) {
            if (e.errorCode == "UPSTREAM_ERROR") throw UpstreamUnverifiedException() else throw e
        }
    }

    private suspend fun executeTargetLookup(
        routeKey: String,
        client: OkHttpClient,
        normalizedNumber: String,
        source: LookupSource,
    ): UpstreamLookupResult {
        val token = obtainToken(routeKey, client)
        val ts = System.currentTimeMillis()
        val sig = crypto.generateTargetSignature(normalizedNumber, token, ts, FINGERPRINT)

        val lookupUrl = "${config.baseUrl}/api/lookup".toHttpUrl().newBuilder()
            .addQueryParameter("number", normalizedNumber)
            .addQueryParameter("token", token)
            .addQueryParameter("ts", ts.toString())
            .addQueryParameter("fp", FINGERPRINT)
            .addQueryParameter("sig", sig)
            .addQueryParameter("ref", "REQUEST_FORM_REACT_APP")
            .addQueryParameter("referer", "direct")
            .build()

        val lookupReq = Request.Builder()
            .url(lookupUrl)
            .header("User-Agent", BROWSER_USER_AGENT)
            .header("Referer", "${config.baseUrl}/")
            .header("Authorization", "Bearer $token")
            .get()
            .build()

        client.newCall(lookupReq).await().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                if (res.code == 401 || res.code == 403) tokenCache.remove(routeKey)
                throw UpstreamHttpException(res.code, extractErrorCode(body), "Lookup HTTP ${res.code}")
            }
            val root = runCatching { json.parseToJsonElement(body).jsonObject }
                .getOrElse { throw IOException("Malformed lookup response") }
            val success = root["success"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() == true
            val dataElement = root["data"]
            if (success && dataElement != null) {
                val payload = when (dataElement) {
                    is JsonObject -> crypto.decryptTargetResponse(dataElement.toString())
                    else -> dataElement.jsonPrimitive.contentOrNull?.let { crypto.decryptTargetResponse(it) }
                }
                val resolvedName = payload?.name?.trim()
                if (!resolvedName.isNullOrEmpty()) {
                    return UpstreamLookupResult(
                        name = resolvedName,
                        operatorHint = payload.carrier,
                        source = source,
                        shouldCache = true,
                    )
                }
            }
            throw UpstreamNotFoundException("No identity found for this number")
        }
    }

    private suspend fun obtainToken(routeKey: String, client: OkHttpClient): String {
        val now = System.currentTimeMillis()
        tokenCache[routeKey]?.takeIf { it.expiresAtMs > now }?.let { return it.token }

        val tokenReq = Request.Builder()
            .url("${config.baseUrl}/api/client-token")
            .header("User-Agent", BROWSER_USER_AGENT)
            .get()
            .build()

        val encodedToken = client.newCall(tokenReq).await().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                throw UpstreamHttpException(res.code, extractErrorCode(body), "Token HTTP ${res.code}")
            }
            val parsed = runCatching { json.decodeFromString<ClientTokenResponse>(body) }
                .getOrElse { throw IOException("Malformed token response") }
            if (!parsed.success || parsed.token.isNullOrBlank()) throw IOException("TOKEN_DENIED")
            parsed.token
        }
        val decoded = TargetCrypto.decodeTokenInternal(encodedToken) ?: throw IOException("TOKEN_DECODE_FAILED")
        tokenCache[routeKey] = CachedToken(decoded, now + TOKEN_TTL_MS)
        return decoded
    }

    private fun extractErrorCode(body: String): String? {
        return runCatching {
            json.parseToJsonElement(body).jsonObject["error_code"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()
    }

    private fun getOrCreateProxyClient(node: ProxyNode): OkHttpClient {
        return proxyClients.computeIfAbsent(node.key) {
            val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(node.host, node.port))
            val credential = Credentials.basic(node.username, node.password)
            OkHttpClient.Builder()
                .connectionPool(sharedConnectionPool)
                .proxy(proxy)
                .proxyAuthenticator { _, response ->
                    if (response.request.header("Proxy-Authorization") != null) {
                        null
                    } else {
                        response.request.newBuilder()
                            .header("Proxy-Authorization", credential)
                            .build()
                    }
                }
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .callTimeout(6, TimeUnit.SECONDS)
                .build()
        }
    }

    private fun getRankedProxies(): List<ProxyNode> {
        val all = config.proxies
        if (all.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        val healthy = all.filter { (proxyHealth[it.key]?.cooldownUntilMs ?: 0L) <= now }
        val pool = healthy.ifEmpty { all }
        return pool.sortedBy { proxyHealth[it.key]?.avgLatencyMs ?: 1_500L }
    }

    private fun recordProxySuccess(node: ProxyNode, latencyMs: Long) {
        val prev = proxyHealth[node.key]
        val avg = if (prev != null) (prev.avgLatencyMs * 6 + latencyMs * 4) / 10 else latencyMs
        proxyHealth[node.key] = ProxyHealth(cooldownUntilMs = 0L, avgLatencyMs = avg)
    }

    private fun recordProxyFailure(node: ProxyNode, isAuthError: Boolean) {
        val prev = proxyHealth[node.key]
        val cooldown = if (isAuthError) 10 * 60_000L else 60_000L
        proxyHealth[node.key] = ProxyHealth(
            cooldownUntilMs = System.currentTimeMillis() + cooldown,
            avgLatencyMs = prev?.avgLatencyMs ?: 5_000L,
        )
    }

    private fun isProxyAuthError(e: Throwable): Boolean =
        (e is UpstreamHttpException && e.statusCode == 407) ||
            e.message?.contains("authenticate with proxy", ignoreCase = true) == true

    private fun ensureConfigured() {
        if (!config.isConfigured) throw UpstreamNotConfiguredException()
    }

    companion object {
        private const val DIRECT_KEY = "direct"
        private const val TOKEN_TTL_MS = 2 * 60_000L
        private const val INCOMING_BUDGET_MS = 3_800L
        private const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        private const val FINGERPRINT = "Mozilla/5.0 (Windows NT 10.0; Wi"
    }
}

/** Cancellable bridge: cancelling the coroutine aborts the HTTP call immediately. */
internal suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) cont.resume(response) else response.close()
        }

        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }
    })
}
