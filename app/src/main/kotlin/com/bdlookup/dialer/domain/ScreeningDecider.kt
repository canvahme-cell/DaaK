package com.bdlookup.dialer.domain

/** Settings that drive incoming-call screening. */
data class ScreeningRules(
    val blockHiddenCallerId: Boolean,
    val blockedPrefixes: List<String>,
    val spamAction: SpamAction,
)

enum class ScreeningVerdict { ALLOW, SILENCE, REJECT }

/** Why a verdict was reached (for tests / diagnostics; never shown with the number). */
enum class ScreeningReason { HIDDEN_CALLER_ID, EXPLICITLY_BLOCKED, SAVED_CONTACT, PREFIX_RULE, SPAM, DEFAULT_ALLOW }

data class ScreeningDecision(val verdict: ScreeningVerdict, val reason: ScreeningReason)

/**
 * The incoming-call screening rules as one pure, ordered function.
 *
 * Order (first match wins):
 * 1. Hidden caller ID → reject only if the user enabled that rule.
 * 2. Explicitly blocked number → reject (even a saved contact: the user chose this).
 * 3. Saved contact → allow. Prefix rules and auto-spam NEVER block contacts.
 * 4. Prefix rule (≥4 digits, national form) → reject.
 * 5. Spam mark / high risk (non-contacts only) → reject or silence, per the user's spam action.
 * 6. Otherwise allow.
 *
 * Lookups are lazy suspend functions so the cheap checks run first inside Telecom's time budget.
 */
object ScreeningDecider {
    suspend fun decide(
        number: String,
        isHiddenCallerId: Boolean,
        rules: ScreeningRules,
        isBlocked: suspend () -> Boolean,
        isSavedContact: suspend () -> Boolean,
        instantMatch: suspend () -> CallerIdentity?,
    ): ScreeningDecision {
        if (isHiddenCallerId) {
            return if (rules.blockHiddenCallerId) {
                ScreeningDecision(ScreeningVerdict.REJECT, ScreeningReason.HIDDEN_CALLER_ID)
            } else {
                ScreeningDecision(ScreeningVerdict.ALLOW, ScreeningReason.HIDDEN_CALLER_ID)
            }
        }
        if (isBlocked()) return ScreeningDecision(ScreeningVerdict.REJECT, ScreeningReason.EXPLICITLY_BLOCKED)
        if (isSavedContact()) return ScreeningDecision(ScreeningVerdict.ALLOW, ScreeningReason.SAVED_CONTACT)
        if (PrefixRules.matches(number, rules.blockedPrefixes)) {
            return ScreeningDecision(ScreeningVerdict.REJECT, ScreeningReason.PREFIX_RULE)
        }
        if (rules.spamAction != SpamAction.OFF) {
            val instant = instantMatch()
            if (isSpam(instant)) {
                val verdict = if (rules.spamAction == SpamAction.REJECT) ScreeningVerdict.REJECT else ScreeningVerdict.SILENCE
                return ScreeningDecision(verdict, ScreeningReason.SPAM)
            }
        }
        return ScreeningDecision(ScreeningVerdict.ALLOW, ScreeningReason.DEFAULT_ALLOW)
    }

    /** Spam = flagged / high-risk identity that is NOT one of the user's saved contacts. */
    fun isSpam(identity: CallerIdentity?): Boolean =
        identity != null && identity.source != LookupSource.CONTACTS &&
            (identity.isSpam || identity.trustLevel == TrustLevel.HIGH_RISK)
}
