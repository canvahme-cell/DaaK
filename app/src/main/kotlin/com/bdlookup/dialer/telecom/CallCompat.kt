package com.bdlookup.dialer.telecom

import android.os.Build
import android.telecom.Call

/**
 * `Call.Details.getState()` only exists on API 31+. Older devices (minSdk 26) must use the
 * deprecated `Call.getState()`, otherwise every call crashes with NoSuchMethodError.
 */
val Call.stateCompat: Int
    get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        details?.state ?: Call.STATE_NEW
    } else {
        @Suppress("DEPRECATION")
        state
    }

/**
 * True for incoming calls. Uses `Call.Details.getCallDirection()` on API 29+; below that only
 * incoming calls start in RINGING, so the initial state is a reliable signal.
 */
fun Call.isIncomingCompat(initialState: Int = stateCompat): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        details?.callDirection == Call.Details.DIRECTION_INCOMING
    } else {
        initialState == Call.STATE_RINGING
    }

/** Raw dialable number of the remote party, or "" for private/unknown callers. */
val Call.rawNumber: String
    get() = details?.handle?.schemeSpecificPart.orEmpty()
