package com.bdlookup.dialer

import com.bdlookup.dialer.data.remote.UpstreamConfig
import com.bdlookup.dialer.data.remote.UpstreamLookupDataSource
import com.bdlookup.dialer.data.remote.UpstreamNotConfiguredException
import com.bdlookup.dialer.data.remote.UpstreamNotFoundException
import com.bdlookup.dialer.data.remote.UpstreamUnverifiedException
import com.bdlookup.dialer.domain.LookupSource
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

/** Exercises the real OkHttp pipeline against a local MockWebServer (no real network). */
class UpstreamLookupDataSourceTest {
    private lateinit var server: MockWebServer
    private val tokenCalls = AtomicInteger()
    private val lookupCalls = AtomicInteger()

    /** What /api/lookup returns next. */
    @Volatile
    private var lookupResponse: () -> MockResponse = { okLookup("Rahim Store", "Robi") }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path!!.startsWith("/api/client-token") -> {
                    tokenCalls.incrementAndGet()
                    MockResponse().setBody("""{"success":true,"token":"${encodeToken("tok-123")}"}""")
                }
                request.path!!.startsWith("/api/lookup") -> {
                    lookupCalls.incrementAndGet()
                    lookupResponse()
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun source(baseUrl: String = server.url("/").toString().trimEnd('/')) =
        UpstreamLookupDataSource(UpstreamConfig(baseUrl, signSalt = "test-salt", aesPassword = "pw", proxies = emptyList()))

    private fun okLookup(name: String, carrier: String) =
        MockResponse().setBody("""{"success":true,"data":{"name":"$name","carrier":"$carrier"}}""")

    /** Inverse of TargetCrypto.decodeTokenInternal: base64 → hex → reversed. */
    private fun encodeToken(token: String): String {
        val b64 = Base64.getEncoder().encodeToString(token.toByteArray(StandardCharsets.UTF_8))
        return b64.toByteArray(StandardCharsets.ISO_8859_1).joinToString("") { "%02x".format(it) }.reversed()
    }

    @Test
    fun successfulLookupParsesNameAndCarrier() = runBlocking {
        val result = source().lookupLive("01811223344")
        assertEquals("Rahim Store", result.name)
        assertEquals("Robi", result.operatorHint)
        assertEquals(LookupSource.LIVE_DIRECT, result.source)
        assertTrue(result.shouldCache)
        val lookup = (1..server.requestCount).map { server.takeRequest() }.first { it.path!!.startsWith("/api/lookup") }
        assertEquals("Bearer tok-123", lookup.getHeader("Authorization"))
        assertEquals("01811223344", lookup.requestUrl!!.queryParameter("number"))
        assertEquals(64, lookup.requestUrl!!.queryParameter("sig")!!.length)
    }

    @Test
    fun clientTokenIsCachedBetweenLookups() = runBlocking {
        val upstream = source()
        upstream.lookupLive("01811223344")
        upstream.lookupLive("01911223344")
        upstream.lookupIncomingFast("01711223344")
        assertEquals(1, tokenCalls.get())
        assertEquals(3, lookupCalls.get())
    }

    @Test
    fun upstreamErrorMapsToUnverified() = runBlocking {
        lookupResponse = { MockResponse().setResponseCode(503).setBody("""{"error_code":"UPSTREAM_ERROR"}""") }
        try {
            source().lookupLive("01811223344")
            fail("expected UpstreamUnverifiedException")
        } catch (_: UpstreamUnverifiedException) {
        }
    }

    @Test
    fun successFalseMapsToNotFound() = runBlocking {
        lookupResponse = { MockResponse().setBody("""{"success":false}""") }
        try {
            source().lookupLive("01811223344")
            fail("expected UpstreamNotFoundException")
        } catch (_: UpstreamNotFoundException) {
        }
    }

    @Test
    fun rateLimitWithoutProxiesFailsWithIoException() = runBlocking {
        lookupResponse = { MockResponse().setResponseCode(429) }
        try {
            source().lookupLive("01811223344")
            fail("expected IOException")
        } catch (e: IOException) {
            assertFalse(e is UpstreamNotFoundException)
        }
    }

    @Test
    fun offlineDoesNotStartACooldown() = runBlocking {
        val upstream = source()
        server.shutdown() // nothing listening: connection refused, like being offline
        repeat(2) {
            try {
                upstream.lookupLive("01811223344")
                fail("expected IOException")
            } catch (_: IOException) {
            }
        }
        // Both attempts went straight to the direct route (no cooldown after a plain network error):
        // with no proxies configured, a cooldown would surface as "No proxy route available".
        try {
            upstream.lookupLive("01811223344")
        } catch (e: IOException) {
            assertFalse(e.message.orEmpty().contains("No proxy route"))
        }
        Unit
    }

    @Test
    fun unconfiguredSourceMakesNoRequest() = runBlocking {
        val upstream = UpstreamLookupDataSource(UpstreamConfig("", "", "", emptyList()))
        assertFalse(upstream.isConfigured)
        try {
            upstream.lookupLive("01811223344")
            fail("expected UpstreamNotConfiguredException")
        } catch (_: UpstreamNotConfiguredException) {
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun plainHttpIsOnlyAcceptedForLoopback() {
        assertFalse(UpstreamConfig("http://example.com", "s", "p", emptyList()).isConfigured)
        assertTrue(UpstreamConfig("http://127.0.0.1:8080", "s", "p", emptyList()).isConfigured)
        assertTrue(UpstreamConfig("https://example.com", "s", "p", emptyList()).isConfigured)
    }
}
