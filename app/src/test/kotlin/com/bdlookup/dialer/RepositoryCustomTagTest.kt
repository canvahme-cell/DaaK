package com.bdlookup.dialer

import android.content.Context
import android.telecom.Call
import android.telecom.CallAudioState
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.bdlookup.dialer.data.local.DeviceContactsAndLogsDataSource
import com.bdlookup.dialer.data.local.DialerDatabaseHelper
import com.bdlookup.dialer.data.local.LocalCacheDataSource
import com.bdlookup.dialer.data.remote.LiveLookupSource
import com.bdlookup.dialer.data.remote.UpstreamLookupResult
import com.bdlookup.dialer.data.repository.DefaultCallerLookupRepository
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.LookupOutcome
import com.bdlookup.dialer.domain.LookupSource
import com.bdlookup.dialer.domain.TrustLevel
import com.bdlookup.dialer.telecom.ProximityScreenController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Fake network lookup: returns whatever name/carrier the test configures, and counts calls. */
private class FakeLive(var name: String = "Live Name", var carrier: String? = null) : LiveLookupSource {
    var calls = 0
    override val isConfigured: Boolean = true
    override suspend fun lookupIncomingFast(normalizedNumber: String) = result()
    override suspend fun lookupLive(normalizedNumber: String) = result()
    private fun result(): UpstreamLookupResult {
        calls++
        return UpstreamLookupResult(name, carrier, LookupSource.LIVE_DIRECT, shouldCache = true)
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class RepositoryCustomTagTest {
    private lateinit var scope: CoroutineScope
    private lateinit var cache: LocalCacheDataSource
    private lateinit var live: FakeLive
    private lateinit var repo: DefaultCallerLookupRepository
    private val number = "01911223344" // Banglalink prefix

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        cache = LocalCacheDataSource(DialerDatabaseHelper(context))
        live = FakeLive()
        // No READ_CONTACTS under Robolectric: contacts lookups return "not a contact".
        repo = DefaultCallerLookupRepository(cache, DeviceContactsAndLogsDataSource(context), live, scope)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun forceRefreshReturnsCustomTagNotLiveName() = runBlocking {
        repo.saveCustomTag(number, "Loan Agent", isSpam = true)
        live.name = "Some Live Name"

        val refreshed = (repo.lookup(number, forceRefresh = true) as LookupOutcome.Found).identity

        assertEquals(1, live.calls)
        assertEquals("Loan Agent", refreshed.name)
        assertEquals(LookupSource.CUSTOM_TAG, refreshed.source)
        assertTrue(refreshed.isSpam)
        assertEquals(TrustLevel.HIGH_RISK, refreshed.trustLevel)
        // ...and the tag is still what every later read sees.
        val cached = repo.getInstantMatch(number)!!
        assertEquals("Loan Agent", cached.name)
        assertTrue(cached.isSpam)
    }

    @Test
    fun forceRefreshLearnsPortedCarrierForTaggedNumber() = runBlocking {
        repo.saveCustomTag(number, "Plumber", isSpam = false)
        assertEquals(BdOperator.BANGLALINK, repo.getInstantMatch(number)!!.operator)

        live.carrier = "Grameenphone" // number was ported (MNP)
        val refreshed = (repo.lookup(number, forceRefresh = true) as LookupOutcome.Found).identity

        assertEquals("Plumber", refreshed.name)
        assertEquals(BdOperator.GRAMEENPHONE, refreshed.operator)
        assertEquals(BdOperator.GRAMEENPHONE, repo.getInstantMatch(number)!!.operator)
    }

    @Test
    fun retaggingKeepsLearnedCarrier() = runBlocking {
        live.carrier = "Robi"
        (repo.lookup(number) as LookupOutcome.Found).identity // live result cached with MNP carrier
        repo.saveCustomTag(number, "Tutor", isSpam = false)
        val tag = repo.getInstantMatch(number)!!
        assertEquals("Tutor", tag.name)
        assertEquals(BdOperator.ROBI, tag.operator)
    }

    @Test
    fun liveResultIsCachedWithCarrierWhenNoTag() = runBlocking {
        live.name = "Rahim Store"
        live.carrier = "Airtel"
        val first = (repo.lookup(number) as LookupOutcome.Found).identity
        assertEquals("Rahim Store", first.name)
        assertEquals(BdOperator.AIRTEL, first.operator)

        // Second call is served from cache: no extra network request.
        val second = (repo.lookup(number) as LookupOutcome.Found).identity
        assertEquals(1, live.calls)
        assertEquals("Rahim Store", second.name)
        assertEquals(BdOperator.AIRTEL, second.operator)
    }

    @Test
    fun newTagReplacesOldTagAndLiveRow() = runBlocking {
        (repo.lookup(number) as LookupOutcome.Found).identity
        repo.saveCustomTag(number, "First", isSpam = true)
        repo.saveCustomTag(number, "Second", isSpam = false)
        val tag = repo.getInstantMatch(number)!!
        assertEquals("Second", tag.name)
        assertFalse(tag.isSpam)
        assertEquals(LookupSource.CUSTOM_TAG, tag.source)
    }

    @Test
    fun blockedNumberIsReportedThroughFastPath() = runBlocking {
        assertFalse(repo.isBlocked(number))
        repo.setBlocked("+880 1911-223344", blocked = true)
        assertTrue(repo.isBlocked(number))
        assertEquals(TrustLevel.BLOCKED, (repo.lookup(number) as LookupOutcome.Found).identity.trustLevel)
    }

    @Test
    fun getInstantMatchNeverUsesNetwork() = runBlocking {
        assertNull(repo.getInstantMatch(number))
        assertNull(repo.getInstantMatch("+44 7700 900123"))
        assertEquals(0, live.calls)
    }

    @Test
    fun proximityHoldsOnlyOnEarpieceDuringCall() {
        assertTrue(ProximityScreenController.shouldHold(Call.STATE_ACTIVE, CallAudioState.ROUTE_EARPIECE))
        assertTrue(ProximityScreenController.shouldHold(Call.STATE_DIALING, null))
        assertTrue(ProximityScreenController.shouldHold(Call.STATE_HOLDING, CallAudioState.ROUTE_EARPIECE))
        assertFalse(ProximityScreenController.shouldHold(Call.STATE_RINGING, CallAudioState.ROUTE_EARPIECE))
        assertFalse(ProximityScreenController.shouldHold(Call.STATE_ACTIVE, CallAudioState.ROUTE_SPEAKER))
        assertFalse(ProximityScreenController.shouldHold(Call.STATE_ACTIVE, CallAudioState.ROUTE_BLUETOOTH))
        assertFalse(ProximityScreenController.shouldHold(Call.STATE_ACTIVE, CallAudioState.ROUTE_WIRED_HEADSET))
        assertFalse(ProximityScreenController.shouldHold(null, CallAudioState.ROUTE_EARPIECE))
    }

    @Test
    fun spamMarkOnContactWinsButNameStays() {
        assertEquals(TrustLevel.HIGH_RISK, TrustLevel.evaluate("Ammu", source = LookupSource.CONTACTS, isSpam = true))
        assertEquals(TrustLevel.TRUSTWORTHY, TrustLevel.evaluate("Ammu", source = LookupSource.CONTACTS))
    }
}
