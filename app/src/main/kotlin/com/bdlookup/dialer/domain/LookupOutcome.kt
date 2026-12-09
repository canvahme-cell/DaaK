package com.bdlookup.dialer.domain

/**
 * Result of resolving a number. Replaces the old "Identity Unverified" placeholder name, so the UI
 * can show each situation deliberately instead of displaying a fake caller name.
 */
sealed interface LookupOutcome {
    val number: String

    /** A name is known: saved contact, your tag, the cache or the live lookup. */
    data class Found(val identity: CallerIdentity) : LookupOutcome {
        override val number: String get() = identity.number
    }

    /** The lookup service answered but could not verify an identity for this number. */
    data class Unverified(override val number: String) : LookupOutcome

    /** The lookup service has no name for this number. */
    data class NotFound(override val number: String) : LookupOutcome

    /** No usable network; [queued] = it will be retried automatically when online. */
    data class Offline(override val number: String, val queued: Boolean = false) : LookupOutcome

    /** Live lookup is not configured in this build (no network request was made). */
    data class Disabled(override val number: String) : LookupOutcome

    /** The input is not a valid Bangladeshi mobile number. */
    data class Invalid(override val number: String) : LookupOutcome

    val identityOrNull: CallerIdentity? get() = (this as? Found)?.identity
}
