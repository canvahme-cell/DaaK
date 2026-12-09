package com.bdlookup.dialer

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.telecom.Call
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.bdlookup.dialer.data.local.DialerDatabaseHelper
import com.bdlookup.dialer.data.local.LocalCacheDataSource
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.CallerIdentity
import com.bdlookup.dialer.domain.LookupSource
import com.bdlookup.dialer.domain.TrustLevel
import com.bdlookup.dialer.telecom.CallNotificationHelper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class DatabaseAndNotificationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun live(number: String, name: String = "Live $number") =
        CallerIdentity(number, name, BdOperator.fromNumber(number), TrustLevel.TRUSTWORTHY, LookupSource.LIVE_DIRECT)

    // ---------------- cache TTL & cap ----------------

    @Test
    fun liveCacheExpiresAfterTtlButTagsDoNot() = runBlocking {
        var now = 1_000_000_000_000L
        val cache = LocalCacheDataSource(DialerDatabaseHelper(context), clock = { now })
        cache.saveCachedIdentity(live("01711223344"))
        cache.saveCachedIdentity(live("01811223344").copy(name = "My Tag", source = LookupSource.CUSTOM_TAG))

        now += LocalCacheDataSource.LIVE_TTL_MS - 1
        assertNotNull(cache.getCachedIdentity("01711223344"))

        now += 2
        assertNull("live row must be re-verified after 30 days", cache.getCachedIdentity("01711223344"))
        assertEquals("My Tag", cache.getCachedIdentity("01811223344")?.name)
    }

    @Test
    fun liveCacheIsCappedAndTagsSurvivePruning() = runBlocking {
        var now = 1_000L
        val cache = LocalCacheDataSource(DialerDatabaseHelper(context), clock = { now++ }, maxLiveRows = 3)
        cache.saveCachedIdentity(live("01811000000").copy(name = "Tag", source = LookupSource.CUSTOM_TAG))
        for (i in 1..6) cache.saveCachedIdentity(live("0171100000$i"))

        assertNotNull(cache.getCachedIdentity("01811000000")) // tag kept
        assertNull(cache.getCachedIdentity("01711000001"))      // oldest live rows pruned
        assertNull(cache.getCachedIdentity("01711000003"))
        assertNotNull(cache.getCachedIdentity("01711000006"))  // newest kept
        assertEquals(4, cache.getRecentCached(50).size)
    }

    @Test
    fun pendingQueueHidesExhaustedNumbers() = runBlocking {
        val cache = LocalCacheDataSource(DialerDatabaseHelper(context))
        cache.queuePending("01711223344")
        repeat(LocalCacheDataSource.MAX_PENDING_ATTEMPTS) { cache.incrementPendingAttempt("01711223344") }
        assertTrue(cache.getPendingNumbers().isEmpty())
    }

    // ---------------- migrations ----------------

    @Test
    fun upgradeFromV1AddsSpamColumnAndQueue() {
        val helper = DialerDatabaseHelper(context)
        val db = helper.writableDatabase
        // Simulate a v1 database: phone_cache without isSpam, no pending table.
        db.execSQL("DROP TABLE IF EXISTS phone_cache")
        db.execSQL("DROP TABLE IF EXISTS pending_lookups")
        db.execSQL("CREATE TABLE phone_cache (number TEXT PRIMARY KEY, name TEXT NOT NULL, operator TEXT NOT NULL, source TEXT NOT NULL, cachedAt INTEGER NOT NULL)")
        db.execSQL("INSERT INTO phone_cache VALUES ('01711223344','Old','Grameenphone','LIVE_DIRECT',1)")

        helper.onUpgrade(db, 1, 2)

        db.rawQuery("SELECT isSpam FROM phone_cache WHERE number='01711223344'", null).use {
            assertTrue(it.moveToFirst())
            assertEquals(0, it.getInt(0))
        }
        db.rawQuery("SELECT COUNT(*) FROM pending_lookups", null).use { assertTrue(it.moveToFirst()) }
    }

    @Test
    fun downgradeKeepsUserData() = runBlocking {
        val helper = DialerDatabaseHelper(context)
        val cache = LocalCacheDataSource(helper)
        cache.setBlocked("01711223344", true, "test")
        helper.onDowngrade(helper.writableDatabase, 3, 2) // older build reinstalled over a newer one
        assertTrue(cache.isBlocked("01711223344"))
    }

    // ---------------- call notifications ----------------

    private fun build(highPriority: Boolean, alreadyAlerted: Boolean = false, state: Int = Call.STATE_RINGING): Notification =
        CallNotificationHelper.buildCallNotification(
            context = context,
            callState = state,
            number = "01711223344",
            identity = null,
            isLookingUp = true,
            highPriority = highPriority,
            alreadyAlerted = alreadyAlerted,
        ).first

    @Test
    fun ringingPopupUsesHighImportanceChannelAndIsNotSilent() {
        val n = build(highPriority = true)
        val channel = context.getSystemService(NotificationManager::class.java).getNotificationChannel(n.channelId)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertNotNull("full-screen intent for the lock screen", n.fullScreenIntent)
        assertEquals(Notification.CATEGORY_CALL, n.category)
        // setSilent(true) is implemented via group-alert suppression, which blocks the heads-up peek.
        assertFalse(n.groupAlertBehavior == Notification.GROUP_ALERT_SUMMARY && n.group != null)
        assertFalse(n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
    }

    @Test
    fun updatesForTheSameCallDoNotRePeek() {
        val n = build(highPriority = true, alreadyAlerted = true)
        assertTrue(n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
    }

    @Test
    fun ongoingCallUsesQuietChannel() {
        val n = build(highPriority = false, state = Call.STATE_ACTIVE)
        val channel = context.getSystemService(NotificationManager::class.java).getNotificationChannel(n.channelId)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
        assertTrue(n.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertTrue(n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
    }
}
