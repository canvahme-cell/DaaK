package com.bdlookup.dialer.ui.dialer

import androidx.compose.runtime.Immutable
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.CallLogEntry
import com.bdlookup.dialer.domain.CallerIdentity
import com.bdlookup.dialer.domain.ContactAccountSource
import com.bdlookup.dialer.domain.ContactEntry
import com.bdlookup.dialer.domain.ContactGroup
import com.bdlookup.dialer.domain.DialerSuggestion
import com.bdlookup.dialer.domain.IncomingCallStyle
import com.bdlookup.dialer.domain.OutgoingSimPolicy
import com.bdlookup.dialer.domain.QuietHoursConfig
import com.bdlookup.dialer.domain.SpamAction
import com.bdlookup.dialer.domain.SimAccountOption
import com.bdlookup.dialer.domain.SpeedDialEntry
import com.bdlookup.dialer.domain.SwipeLeftAction
import com.bdlookup.dialer.domain.ThemeMode

/*
 * Per-tab state slices. Each tab receives ONLY the fields it reads, as an @Immutable value, so
 * typing on the keypad no longer recomposes Recents / Contacts / Shield (their slice is equal and
 * Compose skips them). Property names match DialerUiState so tab code reads `state.x` unchanged.
 */

@Immutable
data class HeaderUiState(
    val detectedOperator: BdOperator,
    val isDefaultDialer: Boolean,
)

@Immutable
data class KeypadUiState(
    val autoLookup: AutoLookupUiState,
    val dialedNumber: String,
    val isDefaultDialer: Boolean,
    val selectedSimId: String?,
    val simAccounts: List<SimAccountOption>,
    val suggestions: List<DialerSuggestion>,
    val showFullScreenIntentWarning: Boolean,
    /** Starred contacts for the quick-call carousel (shown while nothing is typed). */
    val favorites: List<ContactEntry> = emptyList(),
    /** Why the highlighted SIM was chosen for the typed number (pinned / on-net), if Smart routed it. */
    val routeHint: String? = null,
    // Phase 2c: everything the keypad reads now lives in its slice (no loose settings params).
    val detectedOperator: BdOperator = BdOperator.UNKNOWN,
    val speedDials: Map<String, SpeedDialEntry> = emptyMap(),
    val dialpadTonesEnabled: Boolean = true,
)

@Immutable
data class RecentsUiState(
    val hasCallLogPermission: Boolean,
    val recents: List<CallLogEntry>,
    val recentsFilter: RecentsFilter,
    val resolvedRecentsMap: Map<String, CallerIdentity>,
    val resolvingRecentNumber: String?,
    val canLoadMoreRecents: Boolean,
    val isLoadingMoreRecents: Boolean,
    val recentsSearchQuery: String,
    val recentsSearchResults: List<CallLogEntry>?,
    val handledMissed: Map<String, Long> = emptyMap(),
    val blockedNumbers: Set<String> = emptySet(),
    val swipeLeftAction: SwipeLeftAction = SwipeLeftAction.WHATSAPP,
)

@Immutable
data class ContactsUiState(
    val hasContactsPermission: Boolean,
    val contacts: List<ContactEntry>,
    val filteredContacts: List<ContactEntry>,
    val contactAccounts: List<ContactAccountSource>,
    val contactGroups: List<ContactGroup>,
    val contactsFilter: ContactsFilterSelection,
    val selectedGroupTitle: String?,
    val contactSearchQuery: String,
    val simAccounts: List<SimAccountOption> = emptyList(),
    val simPins: Map<String, Int> = emptyMap(),
)

@Immutable
data class ShieldUiState(
    val isDefaultDialer: Boolean,
    val isCallScreeningHeld: Boolean,
    val recentResolvedCache: List<CallerIdentity>,
)

/** All user settings in one immutable value (one StateFlow instead of 14 separate collectors). */
@Immutable
data class DialerSettingsState(
    val themeMode: ThemeMode = ThemeMode.NIGHT,
    val dynamicColor: Boolean = false,
    val dialpadTonesEnabled: Boolean = true,
    val autoPreSyncEnabled: Boolean = false,
    val incomingCallStyle: IncomingCallStyle = IncomingCallStyle.SMART,
    val customRingtoneUri: String? = null,
    val callStateHapticsEnabled: Boolean = true,
    val outgoingSimPolicy: OutgoingSimPolicy = OutgoingSimPolicy.SMART_LAST_SIM,
    val autoRejectHighRisk: Boolean = false,
    val blockUnknownPrivate: Boolean = false,
    val blockedPrefixes: List<String> = emptyList(),
    val speedDials: Map<String, SpeedDialEntry> = emptyMap(),
    val rejectSmsTemplates: List<String> = emptyList(),
    // Phase 2b
    val operatorRoutingEnabled: Boolean = true,
    val simPins: Map<String, Int> = emptyMap(),
    val handledMissed: Map<String, Long> = emptyMap(),
    val quietHours: QuietHoursConfig = QuietHoursConfig(),
    val spamAction: SpamAction = SpamAction.OFF,
    // Phase 2c
    val swipeLeftAction: SwipeLeftAction = SwipeLeftAction.WHATSAPP,
    val autostartConfirmed: Boolean = false,
)

fun DialerUiState.header() = HeaderUiState(detectedOperator, isDefaultDialer)

fun DialerUiState.keypad(settings: DialerSettingsState = DialerSettingsState()) = KeypadUiState(
    autoLookup = autoLookup,
    dialedNumber = dialedNumber,
    isDefaultDialer = isDefaultDialer,
    selectedSimId = selectedSimId,
    simAccounts = simAccounts,
    suggestions = suggestions,
    showFullScreenIntentWarning = fullScreenIntentBlocked && !fullScreenIntentBannerDismissed,
    favorites = favorites,
    routeHint = routeHint,
    detectedOperator = detectedOperator,
    speedDials = settings.speedDials,
    dialpadTonesEnabled = settings.dialpadTonesEnabled,
)

fun DialerUiState.recentsSlice(
    settings: DialerSettingsState = DialerSettingsState(),
    blocked: Set<String> = emptySet(),
) = RecentsUiState(
    hasCallLogPermission = hasCallLogPermission,
    recents = recents,
    recentsFilter = recentsFilter,
    resolvedRecentsMap = resolvedRecentsMap,
    resolvingRecentNumber = resolvingRecentNumber,
    canLoadMoreRecents = canLoadMoreRecents,
    isLoadingMoreRecents = isLoadingMoreRecents,
    recentsSearchQuery = recentsSearchQuery,
    recentsSearchResults = recentsSearchResults,
    handledMissed = settings.handledMissed,
    blockedNumbers = blocked,
    swipeLeftAction = settings.swipeLeftAction,
)

fun DialerUiState.contactsSlice(settings: DialerSettingsState = DialerSettingsState()) = ContactsUiState(
    hasContactsPermission = hasContactsPermission,
    contacts = contacts,
    filteredContacts = filteredContacts,
    contactAccounts = contactAccounts,
    contactGroups = contactGroups,
    contactsFilter = contactsFilter,
    selectedGroupTitle = selectedGroupTitle,
    contactSearchQuery = contactSearchQuery,
    simAccounts = simAccounts,
    simPins = settings.simPins,
)

fun DialerUiState.shield() = ShieldUiState(isDefaultDialer, isCallScreeningHeld, recentResolvedCache)
