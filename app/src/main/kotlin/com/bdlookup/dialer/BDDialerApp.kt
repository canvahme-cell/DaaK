package com.bdlookup.dialer

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.StrictMode
import android.util.Log
import com.bdlookup.dialer.data.local.DeviceContactsAndLogsDataSource
import com.bdlookup.dialer.data.local.DialerDatabaseHelper
import com.bdlookup.dialer.data.local.DialerPreferences
import com.bdlookup.dialer.data.local.LocalCacheDataSource
import com.bdlookup.dialer.data.remote.UpstreamConfig
import com.bdlookup.dialer.data.remote.UpstreamLookupDataSource
import com.bdlookup.dialer.data.repository.DefaultCallerLookupRepository
import com.bdlookup.dialer.domain.CallerLookupRepository
import com.bdlookup.dialer.telecom.InCallActivity
import com.bdlookup.dialer.telecom.NetworkConnectivityObserver
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.util.concurrent.atomic.AtomicInteger

class AppContainer(context: Application, val appScope: CoroutineScope) {
    val preferences = DialerPreferences(context)
    private val dbHelper = DialerDatabaseHelper(context)
    val localCache = LocalCacheDataSource(dbHelper)
    val contactsAndLogs = DeviceContactsAndLogsDataSource(context)

    // Values come from local.properties via BuildConfig (see app/build.gradle.kts). They are still
    // embedded in the APK; a self-hosted backend broker is required before any public release.
    private val upstream = UpstreamLookupDataSource(
        UpstreamConfig(
            baseUrl = BuildConfig.UPSTREAM_BASE_URL,
            signSalt = BuildConfig.UPSTREAM_SIGN_SALT,
            aesPassword = BuildConfig.UPSTREAM_AES_PASSWORD,
            proxies = UpstreamConfig.parseProxyList(BuildConfig.UPSTREAM_PROXY_LIST),
        )
    )

    val lookupRepository: CallerLookupRepository = DefaultCallerLookupRepository(
        localCache = localCache,
        contactsAndLogs = contactsAndLogs,
        upstream = upstream,
        appScope = appScope,
    )

    val networkObserver = NetworkConnectivityObserver(context, lookupRepository, appScope)
}

class BDDialerApp : Application() {
    lateinit var container: AppContainer
        private set

    /** Application-lifetime scope for work that must outlive a Service or Activity. */
    val appScope: CoroutineScope by lazy {
        CoroutineScope(
            SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, error ->
                Log.w(TAG, "Background task failed: ${error.javaClass.simpleName}")
            }
        )
    }

    private val startedCount = AtomicInteger(0)

    @Volatile
    var isAppInForeground: Boolean = false
        private set

    @Volatile
    var isInCallUiVisible: Boolean = false
        private set

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) enableStrictMode()
        container = AppContainer(this, appScope)
        container.networkObserver.register()

        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                isAppInForeground = startedCount.incrementAndGet() > 0
                if (activity is InCallActivity) isInCallUiVisible = true
            }

            override fun onActivityStopped(activity: Activity) {
                isAppInForeground = startedCount.decrementAndGet().coerceAtLeast(0) > 0
                if (activity is InCallActivity) isInCallUiVisible = false
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {
                if (activity is InCallActivity) isInCallUiVisible = true
            }
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    private fun enableStrictMode() {
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectDiskReads()
                .detectDiskWrites()
                .detectNetwork()
                .penaltyLog()
                .build()
        )
        StrictMode.setVmPolicy(
            StrictMode.VmPolicy.Builder()
                .detectLeakedClosableObjects()
                .detectLeakedSqlLiteObjects()
                .detectActivityLeaks()
                .penaltyLog()
                .build()
        )
    }

    private companion object {
        const val TAG = "BDDialerApp"
    }
}
