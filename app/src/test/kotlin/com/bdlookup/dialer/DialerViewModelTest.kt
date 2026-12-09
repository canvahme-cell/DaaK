package com.bdlookup.dialer

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.bdlookup.dialer.data.backup.ShieldBackupCodec
import com.bdlookup.dialer.data.local.DeviceContactsAndLogsDataSource
import com.bdlookup.dialer.data.local.DialerPreferences
import com.bdlookup.dialer.domain.BackupTagEntry
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.CacheStats
import com.bdlookup.dialer.domain.CallerIdentity
import com.bdlookup.dialer.domain.CallerLookupRepository
import com.bdlookup.dialer.domain.LookupOutcome
import com.bdlookup.dialer.domain.LookupSource
import com.bdlookup.dialer.domain.OutgoingSimPolicy
import com.bdlookup.dialer.domain.ShieldBackupPayload
import com.bdlookup.dialer.domain.SimAccountOption
import com.bdlookup.dialer.domain.TrustLevel
import com.bdlookup.dialer.telecom.NetworkConnectivityObserver
import com.bdlookup.dialer.ui.dialer.AutoLookupUiState
import com.bdlookup.dialer.ui.dialer.DialerTab
import com.bdlookup.dialer.ui.dialer.DialerViewModel
import com.bdlookup.dialer.ui.dialer.UnresolvedKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** In-memory repository: the ViewModel's only dependency on data. */
private class FakeRepository : CallerLookupRepository {
    var nextOutcome: LookupOutcome? = null
    val imported = mutableListOf<BackupTagEntry>()

    override suspend fun lookup(rawNumber: String, forceRefresh: Boolean): LookupOutcome =
        nextOutcome ?: LookupOutcome.NotFound(rawNumber)
    override suspend fun lookupForIncomingCall(rawNumber: String): CallerIdentity? = null
    override suspend fun getInstantMatch(rawNumber: String): CallerIdentity? = null
    override suspend fun isSavedContact(rawNumber: String) = false
    override suspend fun searchCachedIdentities(query: String, limit: Int) = emptyList<CallerIdentity>()
    override suspend fun saveCustomTag(rawNumber: String, name: String, isSpam: Boolean) {}
    override suspend fun setBlocked(rawNumber: String, blocked: Boolean, reason: String) {}
    override suspend fun isBlocked(rawNumber: String) = false
    override suspend fun queuePendingLookup(rawNumber: String) {}
    override suspend fun processPendingLookups() = emptyList<CallerIdentity>()
    override suspend fun preWarmRecentNumbers(numbers: List<String>, maxCount: Int) {}
    override fun observeStats(): Flow<CacheStats> = MutableStateFlow(CacheStats(0, 0, 0))
    override fun observeBlockedNumbers(): Flow<Set<String>> = MutableStateFlow(emptySet())
    override suspend fun getRecentCachedIdentities(limit: Int) = emptyList<CallerIdentity>()
    override suspend fun clearCache() {}
    override suspend fun exportCustomTagsAndBlocked() = Pair(emptyList<BackupTagEntry>(), emptyList<String>())
    override suspend fun importBackupEntries(tags: List<BackupTagEntry>, blockedNumbers: List<String>) {
        imported += tags
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class DialerViewModelTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var repo: FakeRepository
    private lateinit var prefs: DialerPreferences
    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        repo = FakeRepository()
        prefs = DialerPreferences(context)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun vm(saved: SavedStateHandle = SavedStateHandle()) = DialerViewModel(
        savedState = saved,
        repository = repo,
        contactsAndLogs = DeviceContactsAndLogsDataSource(context),
        preferences = prefs,
        networkObserver = NetworkConnectivityObserver(context, repo, CoroutineScope(Dispatchers.Unconfined)),
    )

    /** Lets withContext(Dispatchers.Default/IO) work finish and post back. */
    private fun settle() {
        repeat(20) {
            testDispatcher.scheduler.advanceUntilIdle() // virtual time: the 350 ms lookup debounce
            Thread.sleep(25)
            ShadowLooper.idleMainLooper()
        }
    }

    /** Like [settle], but keeps going (up to [timeoutMs]) until [done] — for real-CPU work like PBKDF2. */
    private fun settleUntil(timeoutMs: Long = 10_000, done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        settle()
        while (!done() && System.currentTimeMillis() < deadline) settle()
    }

    @Test
    fun longPressZeroReplacesJustTypedZeroWithPlus() {
        val vm = vm()
        vm.appendDigit("0")
        vm.appendPlusFromLongPress()
        assertEquals("+", vm.uiState.value.dialedNumber)
        vm.appendDigit("8")
        vm.appendPlusFromLongPress() // no fresh 0 → plain append
        assertEquals("+8+", vm.uiState.value.dialedNumber)
    }

    @Test
    fun dialedNumberAndTabSurviveProcessDeath() {
        val saved = SavedStateHandle()
        val first = vm(saved)
        first.setDialedNumber("0171")
        first.selectTab(DialerTab.RECENTS)

        val restored = vm(saved) // same SavedStateHandle, new ViewModel = process restart
        assertEquals("0171", restored.uiState.value.dialedNumber)
        assertEquals(DialerTab.RECENTS, restored.uiState.value.activeTab)
    }

    @Test
    fun lookupOutcomesRenderDistinctStates() {
        val vm = vm()
        repo.nextOutcome = LookupOutcome.Unverified("01911223344")
        vm.setDialedNumber("01911223344")
        settle()
        val state = vm.uiState.value.autoLookup
        assertTrue(state is AutoLookupUiState.Unresolved)
        assertEquals(UnresolvedKind.UNVERIFIED, (state as AutoLookupUiState.Unresolved).kind)

        repo.nextOutcome = LookupOutcome.Offline("01911223344")
        vm.forceRetryLookup()
        settle()
        assertEquals(UnresolvedKind.OFFLINE, (vm.uiState.value.autoLookup as AutoLookupUiState.Unresolved).kind)

        val found = CallerIdentity("01911223344", "Rahim", BdOperator.BANGLALINK, TrustLevel.TRUSTWORTHY, LookupSource.LIVE_DIRECT)
        repo.nextOutcome = LookupOutcome.Found(found)
        vm.forceRetryLookup()
        settle()
        assertEquals("Rahim", (vm.uiState.value.autoLookup as AutoLookupUiState.Resolved).identity.name)
    }

    @Test
    fun encryptedImportAsksForPasswordThenRestores() {
        val vm = vm()
        val payload = ShieldBackupPayload(exportedAtMs = 1, customTags = listOf(BackupTagEntry("01711223344", "Plumber")))
        val raw = ShieldBackupCodec.encode(payload, "secret-pass")

        vm.importBackup(raw)
        settle()
        assertNotNull(vm.uiState.value.backupPasswordPrompt)

        vm.submitBackupPassword("wrong-pass")
        settleUntil { vm.uiState.value.backupPasswordPrompt?.wrongPasswordAttempt == true }
        assertTrue(vm.uiState.value.backupPasswordPrompt!!.wrongPasswordAttempt)

        vm.submitBackupPassword("secret-pass")
        settleUntil { vm.uiState.value.backupPasswordPrompt == null && repo.imported.isNotEmpty() }
        assertNull(vm.uiState.value.backupPasswordPrompt)
        assertEquals(listOf("Plumber"), repo.imported.map { it.name })
        assertTrue(vm.uiState.value.statusBannerMessage.orEmpty().startsWith("Restored 1 tags"))
    }

    @Test
    fun placeCallHonoursAlwaysSim2Policy() {
        val vm = vm()
        prefs.setOutgoingSimPolicy(OutgoingSimPolicy.ALWAYS_SIM_2)
        vm.refreshDeviceData(
            isDefaultDialer = true,
            isCallScreeningHeld = true,
            simAccounts = listOf(SimAccountOption("a", "SIM 1", 1), SimAccountOption("b", "SIM 2", 2)),
        )
        var placed: Pair<String, String?>? = null
        vm.resolveAndPlaceCall("01711223344") { n, sim -> placed = n to sim }
        assertEquals("01711223344" to "b", placed)
    }

    @Test
    fun fullScreenIntentBannerStateAndDismiss() {
        val vm = vm()
        vm.setFullScreenIntentAllowed(false)
        assertTrue(vm.uiState.value.fullScreenIntentBlocked)
        vm.dismissFullScreenIntentBanner()
        assertTrue(vm.uiState.value.fullScreenIntentBannerDismissed)
        vm.setFullScreenIntentAllowed(true)
        assertTrue(!vm.uiState.value.fullScreenIntentBlocked)
    }

    @Test
    fun invalidPrefixShowsBanner() {
        val vm = vm()
        vm.addBlockedPrefix("016")
        assertTrue(vm.uiState.value.statusBannerMessage.orEmpty().contains("4 digits"))
        runBlocking { assertTrue(prefs.blockedPrefixes.value.isEmpty()) }
    }
}
