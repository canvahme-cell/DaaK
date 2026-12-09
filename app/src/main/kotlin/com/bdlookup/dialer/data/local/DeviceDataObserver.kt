package com.bdlookup.dialer.data.local

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.provider.ContactsContract
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/**
 * Emits whenever the device's contacts or call log change, so the UI reloads only when data
 * actually changed (instead of re-reading everything on every onResume).
 *
 * Registration can fail before READ_CONTACTS / READ_CALL_LOG are granted; callers re-collect after
 * a permission change. Debounce the flow on the consumer side: the providers fire in bursts.
 */
class DeviceDataObserver(private val context: Context) {

    fun changes(): Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }

            override fun onChange(selfChange: Boolean, uri: Uri?) {
                trySend(Unit)
            }
        }
        val resolver = context.contentResolver
        for (uri in WATCHED) {
            runCatching { resolver.registerContentObserver(uri, true, observer) }
        }
        awaitClose { runCatching { resolver.unregisterContentObserver(observer) } }
    }.conflate()

    private companion object {
        val WATCHED: List<Uri> = listOf(
            ContactsContract.Contacts.CONTENT_URI,
            ContactsContract.Data.CONTENT_URI,
            CallLog.Calls.CONTENT_URI,
        )
    }
}
