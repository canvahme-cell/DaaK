package com.bdlookup.dialer.ui.dialer

import android.Manifest
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.bdlookup.dialer.usecase.BackupUseCase
import com.bdlookup.dialer.usecase.CallContext
import com.bdlookup.dialer.usecase.CallDecision
import com.bdlookup.dialer.usecase.ImportResult
import com.bdlookup.dialer.usecase.PlaceCallUseCase
import com.bdlookup.dialer.data.local.ContactsLoadResult
import com.bdlookup.dialer.data.local.DeviceContactsAndLogsDataSource
import com.bdlookup.dialer.data.local.DialerPreferences
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.CacheStats
import com.bdlookup.dialer.domain.CallDirection
import com.bdlookup.dialer.domain.CallLogEntry
import com.bdlookup.dialer.domain.CallerIdentity
import com.bdlookup.dialer.domain.CallerLookupRepository
import com.bdlookup.dialer.domain.ContactAccountCategory
import com.bdlookup.dialer.domain.ContactAccountSource
import com.bdlookup.dialer.domain.ContactDraft
import com.bdlookup.dialer.domain.ContactEntry
import com.bdlookup.dialer.domain.ContactGroup
import com.bdlookup.dialer.domain.DialerSuggestion
import com.bdlookup.dialer.domain.HybridContactSearch
import com.bdlookup.dialer.domain.IncomingCallStyle
import com.bdlookup.dialer.domain.LookupOutcome
import com.bdlookup.dialer.domain.LookupSource
import com.bdlookup.dialer.telecom.CallManager
import com.bdlookup.dialer.domain.OutgoingSimPolicy
import com.bdlookup.dialer.domain.QuietHoursConfig
import com.bdlookup.dialer.domain.RouteReason
import com.bdlookup.dialer.domain.SpamAction
import com.bdlookup.dialer.domain.SimAccountOption
import com.bdlookup.dialer.domain.SimLabels
import com.bdlookup.dialer.domain.SimPickerRequest
import com.bdlookup.dialer.domain.SwipeLeftAction
import com.bdlookup.dialer.domain.SpeedDialEntry
import com.bdlookup.dialer.domain.SuggestionOrigin
import com.bdlookup.dialer.domain.ThemeMode
import com.bdlookup.dialer.domain.ShieldBackupPayload
import com.bdlookup.dialer.telecom.NetworkConnectivityObserver
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class DialerTab(val title: String) {
    KEYPAD("Keypad"),
    RECENTS("Recents"),
    CONTACTS("Contacts"),
    SHIELD("Shield"),
}

/** Call-log rows loaded per page in Recents. */
const val RECENTS_PAGE = 400

enum class RecentsFilter(val label: String) {
    ALL("All"),
    MISSED("Missed"),
    INCOMING("Incoming"),
    OUTGOING("Outgoing"),
    UNKNOWN("Unknown"),
    /** Only numbers that still need a call back (shown as a chip while there are any). */
    CALL_BACK("Call back"),
}

sealed interface ContactsFilterSelection {
    data object All : ContactsFilterSelection
    data object Favorites : ContactsFilterSelection
    data class Category(val category: ContactAccountCategory) : ContactsFilterSelection
    data class Account(val accountKey: String, val label: String) : ContactsFilterSelection
}

sealed interface AutoLookupUiState {
    data object Idle : AutoLookupUiState
    data class Loading(val number: String, val operator: BdOperator) : AutoLookupUiState
    data class Resolved(val identity: CallerIdentity) : AutoLookupUiState
    data class Error(val number: String, val message: String) : AutoLookupUiState

    /** Looked up, but no name: shown with its own icon, colour and actions (not as an error). */
    data class Unresolved(val number: String, val operator: BdOperator, val kind: UnresolvedKind) : AutoLookupUiState
}

enum class UnresolvedKind { NOT_FOUND, UNVERIFIED, OFFLINE, DISABLED }

data class NumberHistoryModalState(
    val number: String,
    val displayName: String,
    val photoUri: String?,
    val entries: List<CallLogEntry> = emptyList(),
    val isLoading: Boolean = true,
)

data class ContactEditorModalState(
    val initialName: String = "",
    val initialNumber: String = "",
)

/** Backup import waiting for the user's password. */
data class BackupPasswordPrompt(val wrongPasswordAttempt: Boolean = false)

@Immutable
data class DialerUiState(
    val activeTab: DialerTab = DialerTab.KEYPAD,
    val dialedNumber: String = "",
    val detectedOperator: BdOperator = BdOperator.UNKNOWN,
    val autoLookup: AutoLookupUiState = AutoLookupUiState.Idle,
    val suggestions: List<DialerSuggestion> = emptyList(),
    val contacts: List<ContactEntry> = emptyList(),
    val filteredContacts: List<ContactEntry> = emptyList(),
    val contactAccounts: List<ContactAccountSource> = emptyList(),
    val contactGroups: List<ContactGroup> = emptyList(),
    val contactsFilter: ContactsFilterSelection = ContactsFilterSelection.All,
    val selectedGroupTitle: String? = null,
    val contactSearchQuery: String = "",
    val recents: List<CallLogEntry> = emptyList(),
    /** How many call-log rows are loaded (grows by [RECENTS_PAGE] with "Load older calls"). */
    val recentsLimit: Int = RECENTS_PAGE,
    val canLoadMoreRecents: Boolean = false,
    val isLoadingMoreRecents: Boolean = false,
    val recentsSearchQuery: String = "",
    /** Results of searching the whole call log; null when no search is active. */
    val recentsSearchResults: List<CallLogEntry>? = null,
    val recentsFilter: RecentsFilter = RecentsFilter.ALL,
    val recentResolvedCache: List<CallerIdentity> = emptyList(),
    val resolvedRecentsMap: Map<String, CallerIdentity> = emptyMap(),
    val resolvingRecentNumber: String? = null,
    val activeHistoryModal: NumberHistoryModalState? = null,
    val activeContactEditor: ContactEditorModalState? = null,
    val activeSimPicker: SimPickerRequest? = null,
    val activeSpeedDialDigit: String? = null,
    val statusBannerMessage: String? = null,
    val simAccounts: List<SimAccountOption> = emptyList(),
    val selectedSimId: String? = null,
    val isDefaultDialer: Boolean = false,
    val isCallScreeningHeld: Boolean = false,
    val hasContactsPermission: Boolean = false,
    val hasCallLogPermission: Boolean = false,
    val backupPasswordPrompt: BackupPasswordPrompt? = null,
    /** Android denies the full-screen incoming-call permission (H-1). */
    val fullScreenIntentBlocked: Boolean = false,
    val fullScreenIntentBannerDismissed: Boolean = false,
    /** Starred contacts, newest list on every contacts reload (keypad favorites carousel). */
    val favorites: List<ContactEntry> = emptyList(),
    /** Keypad hint like "via SIM 2 • on-net (GP)" when Smart routing picked the SIM. */
    val routeHint: String? = null,
    /** The user tapped a SIM chip for the current number (Smart routing then stays out of it). */
    val keypadSimChosenManually: Boolean = false,
    /** A runtime permission the UI should request now (e.g. WRITE_CONTACTS on first save). */
    val pendingPermissionRequest: String? = null,
)

class DialerViewModel(
    private val savedState: SavedStateHandle,
    private val repository: CallerLookupRepository,
    private val contactsAndLogs: DeviceContactsAndLogsDataSource,
    private val preferences: DialerPreferences,
    private val networkObserver: NetworkConnectivityObserver,
    /** Fires when Contacts / CallLog change (see DeviceDataObserver). */
    private val deviceDataChanges: Flow<Unit> = emptyFlow(),
    private val placeCallUseCase: PlaceCallUseCase = PlaceCallUseCase(),
    private val backupUseCase: BackupUseCase = BackupUseCase(repository, preferences),
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        DialerUiState(
            activeTab = savedState.get<String>(KEY_TAB)?.let { name -> DialerTab.entries.firstOrNull { it.name == name } }
                ?: DialerTab.KEYPAD,
        )
    )

    /** Any unexpected failure in a ViewModel coroutine becomes a banner instead of a crash. */
    private val errorHandler = CoroutineExceptionHandler { _, error ->
        _uiState.update { it.copy(statusBannerMessage = error.message?.take(120) ?: "Something went wrong") }
    }
    val uiState: StateFlow<DialerUiState> = _uiState.asStateFlow()

    val cacheStats: StateFlow<CacheStats> = repository.observeStats()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CacheStats(0, 0, 0))

    val blockedNumbers: StateFlow<Set<String>> = repository.observeBlockedNumbers()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val themeMode: StateFlow<ThemeMode> = preferences.themeMode
    val dialpadTonesEnabled: StateFlow<Boolean> = preferences.dialpadTonesEnabled
    val autoPreSyncEnabled: StateFlow<Boolean> = preferences.autoPreSyncEnabled
    val incomingCallStyle: StateFlow<IncomingCallStyle> = preferences.incomingCallStyle
    val customRingtoneUri: StateFlow<String?> = preferences.customRingtoneUri
    val callStateHapticsEnabled: StateFlow<Boolean> = preferences.callStateHapticsEnabled
    val outgoingSimPolicy: StateFlow<OutgoingSimPolicy> = preferences.outgoingSimPolicy
    val autoRejectHighRisk: StateFlow<Boolean> = preferences.autoRejectHighRisk
    val blockUnknownPrivate: StateFlow<Boolean> = preferences.blockUnknownPrivate
    val blockedPrefixes: StateFlow<List<String>> = preferences.blockedPrefixes
    val speedDials: StateFlow<Map<String, SpeedDialEntry>> = preferences.speedDials
    val rejectSmsTemplates: StateFlow<List<String>> = preferences.rejectSmsTemplates
    val callNotes: StateFlow<Map<String, String>> = preferences.callNotes

    /** Every setting as one immutable value (replaces 14 separate collectors in the UI). */
    val settings: StateFlow<DialerSettingsState> = combine(
        listOf(
            preferences.themeMode, preferences.dynamicColorEnabled, preferences.dialpadTonesEnabled,
            preferences.autoPreSyncEnabled, preferences.incomingCallStyle, preferences.customRingtoneUri,
            preferences.callStateHapticsEnabled, preferences.outgoingSimPolicy, preferences.autoRejectHighRisk,
            preferences.blockUnknownPrivate, preferences.blockedPrefixes, preferences.speedDials,
            preferences.rejectSmsTemplates, preferences.operatorRoutingEnabled, preferences.simPins,
            preferences.handledMissed, preferences.quietHours, preferences.spamAction,
            preferences.swipeLeftAction, preferences.autostartConfirmed,
        )
    ) { v ->
        @Suppress("UNCHECKED_CAST")
        DialerSettingsState(
            themeMode = v[0] as ThemeMode,
            dynamicColor = v[1] as Boolean,
            dialpadTonesEnabled = v[2] as Boolean,
            autoPreSyncEnabled = v[3] as Boolean,
            incomingCallStyle = v[4] as IncomingCallStyle,
            customRingtoneUri = v[5] as String?,
            callStateHapticsEnabled = v[6] as Boolean,
            outgoingSimPolicy = v[7] as OutgoingSimPolicy,
            autoRejectHighRisk = v[8] as Boolean,
            blockUnknownPrivate = v[9] as Boolean,
            blockedPrefixes = v[10] as List<String>,
            speedDials = v[11] as Map<String, SpeedDialEntry>,
            rejectSmsTemplates = v[12] as List<String>,
            operatorRoutingEnabled = v[13] as Boolean,
            simPins = v[14] as Map<String, Int>,
            handledMissed = v[15] as Map<String, Long>,
            quietHours = v[16] as QuietHoursConfig,
            spamAction = v[17] as SpamAction,
            swipeLeftAction = v[18] as SwipeLeftAction,
            autostartConfirmed = v[19] as Boolean,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, DialerSettingsState())

    private var activeLookupJob: Job? = null
    private var cachedHistoryJob: Job? = null
    private var pendingEncryptedImport: String? = null
    private var lastZeroTapAtMs = 0L
    private var suggestionJob: Job? = null
    private var contactFilterJob: Job? = null
    private var hasPreSyncedThisSession = false
    private var reloadJob: Job? = null
    private var recentsSearchJob: Job? = null
    private var observerJob: Job? = null
    /** (contacts, call log) permission state of the last load; null = never loaded. */
    private var loadedWithPermissions: Pair<Boolean, Boolean>? = null

    init {
        refreshCachedHistory()
        savedState.get<String>(KEY_DIALED)?.takeIf { it.isNotEmpty() }?.let { setDialedNumber(it) }
        observeDeviceData()
    }

    /** Reload contacts/call log only when the providers report a change (debounced). */
    @OptIn(FlowPreview::class)
    private fun observeDeviceData() {
        observerJob?.cancel()
        observerJob = viewModelScope.launch(errorHandler) {
            deviceDataChanges.debounce(DEVICE_RELOAD_DEBOUNCE_MS).collect { reloadContactsAndLogs() }
        }
    }

    fun refreshDeviceData(
        isDefaultDialer: Boolean,
        isCallScreeningHeld: Boolean,
        simAccounts: List<SimAccountOption>,
    ) {
        val hasContacts = contactsAndLogs.hasContactsPermission()
        val hasLogs = contactsAndLogs.hasCallLogPermission()
        _uiState.update { state ->
            state.copy(
                isDefaultDialer = isDefaultDialer,
                isCallScreeningHeld = isCallScreeningHeld,
                hasContactsPermission = hasContacts,
                hasCallLogPermission = hasLogs,
                simAccounts = simAccounts,
                selectedSimId = state.selectedSimId?.takeIf { id -> simAccounts.any { it.id == id } }
                    ?: simAccounts.firstOrNull()?.id,
            )
        }
        updateKeypadRoute()
        // Resume only refreshes role / permission / SIM flags. Contacts and the call log are
        // reloaded by the ContentObservers, or here when permissions changed / first launch.
        val permissions = hasContacts to hasLogs
        if (loadedWithPermissions != permissions) {
            val firstLoad = loadedWithPermissions == null
            loadedWithPermissions = permissions
            reloadContactsAndLogs()
            // Observers registered before a permission grant may have failed: register again.
            if (!firstLoad) observeDeviceData()
        }
    }

    fun loadMoreRecents() {
        val state = _uiState.value
        if (!state.canLoadMoreRecents || state.isLoadingMoreRecents) return
        _uiState.update { it.copy(recentsLimit = it.recentsLimit + RECENTS_PAGE, isLoadingMoreRecents = true) }
        reloadContactsAndLogs()
    }

    /** Searches the entire call log, not only the loaded rows. */
    fun searchRecents(query: String) {
        _uiState.update { it.copy(recentsSearchQuery = query, recentsSearchResults = if (query.isBlank()) null else it.recentsSearchResults) }
        recentsSearchJob?.cancel()
        if (query.isBlank()) return
        recentsSearchJob = viewModelScope.launch(errorHandler) {
            delay(250L)
            val results = contactsAndLogs.searchCallLog(query, sims = _uiState.value.simAccounts)
            _uiState.update { if (it.recentsSearchQuery == query) it.copy(recentsSearchResults = results) else it }
        }
    }

    private fun reloadContactsAndLogs() {
        val hasContacts = contactsAndLogs.hasContactsPermission()
        val hasLogs = contactsAndLogs.hasCallLogPermission()
        reloadJob?.cancel()
        reloadJob = viewModelScope.launch(errorHandler) {
            val loaded = if (hasContacts) {
                contactsAndLogs.loadAllContactsWithMetadata()
            } else {
                ContactsLoadResult(emptyList(), emptyList(), emptyList())
            }

            val photoByNumber = HashMap<String, String>()
            for (c in loaded.contacts) {
                val uri = c.photoUri ?: continue
                for (num in c.numbers) {
                    num.normalized?.let { photoByNumber[it] = uri }
                    photoByNumber[BdOperator.stripToDigits(num.raw)] = uri
                }
            }

            val limit = _uiState.value.recentsLimit
            val logs = if (hasLogs) {
                contactsAndLogs.loadCallLogs(limit = limit, photoByNumber = photoByNumber, sims = _uiState.value.simAccounts)
            } else {
                emptyList()
            }
            val recentCache = repository.getRecentCachedIdentities(limit = 100)

            _uiState.update { state ->
                state.copy(
                    contacts = loaded.contacts,
                    favorites = loaded.contacts.filter { it.isStarred }.take(FAVORITES_MAX),
                    contactAccounts = loaded.accounts,
                    contactGroups = loaded.groups,
                    recents = logs,
                    canLoadMoreRecents = logs.size >= limit,
                    isLoadingMoreRecents = false,
                    recentResolvedCache = recentCache,
                    resolvedRecentsMap = recentCache.associateBy { it.number },
                )
            }
            recomputeFilteredContacts()
            refreshSuggestions(_uiState.value.dialedNumber)

            if (!hasPreSyncedThisSession && preferences.autoPreSyncEnabled.value && logs.isNotEmpty()) {
                hasPreSyncedThisSession = true
                val unknownRecentNumbers = logs
                    .filter { it.cachedOrContactName == null && it.normalizedNumber != null }
                    .mapNotNull { it.normalizedNumber }
                repository.preWarmRecentNumbers(unknownRecentNumbers, maxCount = 6)
                refreshCachedHistory()
            }
        }
    }

    fun selectTab(tab: DialerTab) {
        savedState[KEY_TAB] = tab.name
        _uiState.update { it.copy(activeTab = tab) }
        if (tab == DialerTab.SHIELD || tab == DialerTab.RECENTS) {
            refreshCachedHistory()
        }
    }

    fun setRecentsFilter(filter: RecentsFilter) {
        _uiState.update { it.copy(recentsFilter = filter) }
    }

    fun setContactsFilter(selection: ContactsFilterSelection) {
        _uiState.update { it.copy(contactsFilter = selection) }
        recomputeFilteredContacts()
    }

    fun setContactGroupFilter(groupTitle: String?) {
        _uiState.update {
            val next = if (it.selectedGroupTitle == groupTitle) null else groupTitle
            it.copy(selectedGroupTitle = next)
        }
        recomputeFilteredContacts()
    }

    fun updateContactSearch(query: String) {
        _uiState.update { it.copy(contactSearchQuery = query) }
        recomputeFilteredContacts()
    }

    fun consumePermissionRequest() {
        _uiState.update { it.copy(pendingPermissionRequest = null) }
    }

    fun toggleContactStarred(contact: ContactEntry) {
        if (!contactsAndLogs.hasWriteContactsPermission()) {
            _uiState.update { it.copy(pendingPermissionRequest = Manifest.permission.WRITE_CONTACTS) }
            return
        }
        val nextStarred = !contact.isStarred
        viewModelScope.launch(errorHandler) {
            val updated = contactsAndLogs.toggleStarred(contact.id, nextStarred)
            if (updated) {
                _uiState.update { state ->
                    val updated = state.contacts.map {
                        if (it.id == contact.id) it.copy(isStarred = nextStarred) else it
                    }
                    state.copy(contacts = updated, favorites = updated.filter { it.isStarred }.take(FAVORITES_MAX))
                }
                recomputeFilteredContacts()
            }
        }
    }

    fun openContactEditor(initialName: String = "", initialNumber: String = "") {
        _uiState.update {
            it.copy(activeContactEditor = ContactEditorModalState(initialName = initialName, initialNumber = initialNumber))
        }
    }

    fun dismissContactEditor() {
        _uiState.update { it.copy(activeContactEditor = null) }
    }

    fun saveNewContact(draft: ContactDraft) {
        if (!contactsAndLogs.hasWriteContactsPermission()) {
            // Write access is requested lazily, the first time the user actually saves a contact.
            _uiState.update {
                it.copy(
                    pendingPermissionRequest = Manifest.permission.WRITE_CONTACTS,
                    statusBannerMessage = "Allow contact access, then tap Save again",
                )
            }
            return
        }
        viewModelScope.launch(errorHandler) {
            val res = contactsAndLogs.saveNewContact(draft)
            res.onSuccess {
                _uiState.update {
                    it.copy(
                        activeContactEditor = null,
                        statusBannerMessage = "Contact saved: ${draft.name}",
                    )
                }
                reloadContactsAndLogs()
                val curDialed = _uiState.value.dialedNumber
                if (curDialed.isNotEmpty()) scheduleAutoLookup(curDialed)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(statusBannerMessage = err.message ?: "Failed to save contact")
                }
            }
        }
    }

    fun clearStatusBanner() {
        _uiState.update { it.copy(statusBannerMessage = null) }
    }

    fun openNumberHistory(number: String, displayName: String, photoUri: String?) {
        _uiState.update {
            it.copy(
                activeHistoryModal = NumberHistoryModalState(
                    number = number,
                    displayName = displayName,
                    photoUri = photoUri,
                    isLoading = true,
                )
            )
        }
        viewModelScope.launch(errorHandler) {
            val history = contactsAndLogs.loadHistoryForNumber(number, sims = _uiState.value.simAccounts)
            _uiState.update { state ->
                val cur = state.activeHistoryModal ?: return@update state
                if (cur.number != number) return@update state
                state.copy(activeHistoryModal = cur.copy(entries = history, isLoading = false))
            }
        }
    }

    fun dismissNumberHistory() {
        _uiState.update { it.copy(activeHistoryModal = null) }
    }

    /** A manual chip tap always wins over Smart routing for the number being typed. */
    fun selectSim(simId: String) {
        _uiState.update { it.copy(selectedSimId = simId, keypadSimChosenManually = true, routeHint = null) }
    }

    private fun callContext(state: DialerUiState): CallContext {
        val key = BdOperator.canonicalKey(state.dialedNumber)
        val knownOperator = state.resolvedRecentsMap[key]?.operator
            ?: (state.autoLookup as? AutoLookupUiState.Resolved)?.identity?.takeIf { it.number == key }?.operator
        return CallContext(
            sims = state.simAccounts,
            keypadSelectedSimId = state.selectedSimId,
            policy = preferences.outgoingSimPolicy.value,
            recents = state.recents,
            contacts = state.contacts,
            pinnedSlots = preferences.simPins.value,
            destinationOperator = knownOperator?.takeIf { it != BdOperator.UNKNOWN },
            operatorRoutingEnabled = preferences.operatorRoutingEnabled.value,
            keypadSimChosenManually = state.keypadSimChosenManually,
        )
    }

    /**
     * Smart routing on the keypad: highlight the SIM it would use (pinned / on-net) for the typed
     * number, unless the user picked a SIM chip themselves. Last-used SIM is not applied here.
     */
    private fun updateKeypadRoute() {
        _uiState.update { state ->
            if (state.keypadSimChosenManually || preferences.outgoingSimPolicy.value != OutgoingSimPolicy.SMART_LAST_SIM) {
                return@update state.copy(routeHint = null)
            }
            val suggestion = BdOperator.normalizeBdNumber(state.dialedNumber)?.let { placeCallUseCase.suggest(it, callContext(state)) }
                ?.takeIf { it.reason == RouteReason.PINNED || it.reason == RouteReason.OPERATOR_MATCH }
                ?: return@update state.copy(routeHint = null)
            val hint = when (suggestion.reason) {
                RouteReason.PINNED -> "via ${suggestion.sim.shortLabel} • pinned for this number"
                else -> "via ${suggestion.sim.shortLabel} • on-net (${suggestion.sim.operator?.code ?: ""})"
            }
            state.copy(selectedSimId = suggestion.sim.id, routeHint = hint)
        }
    }

    /** Pin (or with null, unpin) the SIM slot used for this number in Smart mode. */
    fun pinSim(rawNumber: String, slot: Int?) {
        preferences.setSimPin(BdOperator.canonicalKey(rawNumber), slot)
        updateKeypadRoute()
        _uiState.update {
            it.copy(statusBannerMessage = if (slot == null) "SIM pin removed" else "This number will always use SIM $slot")
        }
    }

    fun markMissedHandled(rawNumber: String) = preferences.markMissedHandled(BdOperator.canonicalKey(rawNumber))

    private var handledUndoSnapshot: Map<String, Long>? = null

    /** "Mark all handled" on the call-back strip; [undoMarkAllHandled] reverts it. */
    fun markAllMissedHandled(rawNumbers: List<String>) {
        handledUndoSnapshot = preferences.markAllMissedHandled(rawNumbers.map { BdOperator.canonicalKey(it) })
    }

    fun undoMarkAllHandled() {
        handledUndoSnapshot?.let { preferences.restoreHandledMissed(it) }
        handledUndoSnapshot = null
    }
    fun setOperatorRoutingEnabled(enabled: Boolean) {
        preferences.setOperatorRoutingEnabled(enabled)
        updateKeypadRoute()
    }
    fun setSpamAction(action: SpamAction) = preferences.setSpamAction(action)
    fun setQuietHoursEnabled(enabled: Boolean) = preferences.updateQuietHours { it.copy(enabled = enabled) }
    fun setQuietHoursWindow(startMinute: Int, endMinute: Int) =
        preferences.updateQuietHours { it.copy(startMinute = startMinute, endMinute = endMinute) }
    fun setRepeatCallerBreakthrough(enabled: Boolean) = preferences.updateQuietHours { it.copy(repeatCallerBreakthrough = enabled) }
    fun addVip(rawNumber: String) {
        if (!BdOperator.isPlausiblePhoneNumber(rawNumber)) {
            _uiState.update { it.copy(statusBannerMessage = "Enter a valid phone number for VIP") }
            return
        }
        val key = BdOperator.canonicalKey(rawNumber)
        preferences.updateQuietHours { it.copy(vipNumbers = it.vipNumbers + key) }
    }
    fun removeVip(key: String) = preferences.updateQuietHours { it.copy(vipNumbers = it.vipNumbers - key) }

    fun resolveAndPlaceCall(
        rawNumber: String,
        displayName: String? = null,
        explicitSimId: String? = null,
        preferKeypadSelectedSim: Boolean = false,
        onPlaceCall: (number: String, simId: String?) -> Unit,
    ) {
        val state = _uiState.value
        val decision = placeCallUseCase.decide(
            rawNumber = rawNumber,
            displayName = displayName,
            explicitSimId = explicitSimId,
            preferKeypadSelectedSim = preferKeypadSelectedSim,
            context = callContext(state).let { ctx ->
                // Destination operator is only known for the typed number; elsewhere use the cache.
                if (BdOperator.canonicalKey(rawNumber) == BdOperator.canonicalKey(state.dialedNumber)) {
                    ctx
                } else {
                    ctx.copy(destinationOperator = state.resolvedRecentsMap[BdOperator.canonicalKey(rawNumber)]?.operator)
                }
            },
        )
        when (decision) {
            is CallDecision.Place -> onPlaceCall(decision.number, decision.simId)
            is CallDecision.AskSim -> _uiState.update { it.copy(activeSimPicker = decision.request) }
            CallDecision.Ignore -> Unit
        }
    }

    /** Call pill long-press: always ask which SIM to use for this number. */
    fun openSimPicker(rawNumber: String, displayName: String? = null) {
        val number = rawNumber.trim()
        if (number.isEmpty()) return
        _uiState.update {
            it.copy(activeSimPicker = SimPickerRequest(number, displayName ?: number, it.selectedSimId))
        }
    }

    fun setSwipeLeftAction(action: SwipeLeftAction) = preferences.setSwipeLeftAction(action)
    fun setAutostartConfirmed(confirmed: Boolean) = preferences.setAutostartConfirmed(confirmed)

    fun dismissSimPicker() {
        _uiState.update { it.copy(activeSimPicker = null) }
    }

    fun openSpeedDialEditor(digit: String) {
        _uiState.update { it.copy(activeSpeedDialDigit = digit) }
    }

    fun dismissSpeedDialEditor() {
        _uiState.update { it.copy(activeSpeedDialDigit = null) }
    }

    fun cycleThemeMode() = preferences.cycleThemeMode()
    fun setDynamicColorEnabled(enabled: Boolean) = preferences.setDynamicColorEnabled(enabled)

    /** Called on every resume with NotificationManagerCompat.canUseFullScreenIntent(). */
    fun setFullScreenIntentAllowed(allowed: Boolean) {
        _uiState.update { it.copy(fullScreenIntentBlocked = !allowed) }
    }

    /** Hides the warning banner for this app session (the Setup Health card keeps showing it). */
    fun dismissFullScreenIntentBanner() {
        _uiState.update { it.copy(fullScreenIntentBannerDismissed = true) }
    }
    fun setThemeMode(mode: ThemeMode) = preferences.setThemeMode(mode)
    fun setDialpadTonesEnabled(enabled: Boolean) = preferences.setDialpadTonesEnabled(enabled)
    /** [consentGiven] is true only when called from the accepted disclosure dialog. */
    fun setAutoPreSyncEnabled(enabled: Boolean, consentGiven: Boolean = false) =
        preferences.setAutoPreSyncEnabled(enabled, consentGiven)
    val hasPreSyncConsent: Boolean get() = preferences.hasPreSyncConsent
    fun setIncomingCallStyle(style: IncomingCallStyle) = preferences.setIncomingCallStyle(style)
    fun setCustomRingtoneUri(uriString: String?) = preferences.setCustomRingtoneUri(uriString)
    fun setCallStateHapticsEnabled(enabled: Boolean) = preferences.setCallStateHapticsEnabled(enabled)
    fun setOutgoingSimPolicy(policy: OutgoingSimPolicy) = preferences.setOutgoingSimPolicy(policy)
    fun setAutoRejectHighRisk(enabled: Boolean) = preferences.setAutoRejectHighRisk(enabled)
    fun setBlockUnknownPrivate(enabled: Boolean) = preferences.setBlockUnknownPrivate(enabled)
    fun addBlockedPrefix(prefix: String) {
        if (!preferences.addBlockedPrefix(prefix)) {
            _uiState.update { it.copy(statusBannerMessage = "Prefix needs at least 4 digits (e.g. 0161 or +880161)") }
        }
    }
    fun removeBlockedPrefix(prefix: String) = preferences.removeBlockedPrefix(prefix)
    fun setSpeedDial(digit: String, number: String, name: String) {
        if (!preferences.setSpeedDial(digit, number, name)) {
            _uiState.update { it.copy(statusBannerMessage = "Enter a valid phone number for speed dial $digit") }
        }
    }
    fun removeSpeedDial(digit: String) = preferences.removeSpeedDial(digit)
    fun addRejectSmsTemplate(msg: String) = preferences.addRejectSmsTemplate(msg)
    fun removeRejectSmsTemplate(msg: String) = preferences.removeRejectSmsTemplate(msg)
    fun saveCallNote(rawNumber: String, note: String) {
        val key = BdOperator.normalizeBdNumber(rawNumber) ?: BdOperator.stripToDigits(rawNumber)
        if (key.isNotBlank()) preferences.saveCallNote(key, note)
    }

    /** Serialises the Shield backup; encrypted with AES-GCM when [password] is non-empty. */
    suspend fun exportBackupJson(password: String?): String = backupUseCase.export(password)

    /** Starts an import; encrypted files open a password prompt instead of failing. */
    fun importBackup(rawJson: String) {
        if (backupUseCase.isEncrypted(rawJson)) {
            pendingEncryptedImport = rawJson
            _uiState.update { it.copy(backupPasswordPrompt = BackupPasswordPrompt()) }
            return
        }
        runImport(rawJson, password = null)
    }

    fun submitBackupPassword(password: String) {
        val raw = pendingEncryptedImport ?: return
        runImport(raw, password)
    }

    fun cancelBackupPassword() {
        pendingEncryptedImport = null
        _uiState.update { it.copy(backupPasswordPrompt = null) }
    }

    private fun runImport(rawJson: String, password: String?) {
        viewModelScope.launch(errorHandler) {
            when (val result = backupUseCase.import(rawJson, password)) {
                is ImportResult.Restored -> {
                    pendingEncryptedImport = null
                    refreshCachedHistory()
                    val skipped = if (result.skipped > 0) " (${result.skipped} invalid entries skipped)" else ""
                    _uiState.update {
                        it.copy(
                            backupPasswordPrompt = null,
                            statusBannerMessage = "Restored ${result.tags} tags, ${result.blocked} blocked & settings$skipped",
                        )
                    }
                }
                ImportResult.NeedsPassword -> _uiState.update { it.copy(backupPasswordPrompt = BackupPasswordPrompt()) }
                ImportResult.WrongPassword ->
                    _uiState.update { it.copy(backupPasswordPrompt = BackupPasswordPrompt(wrongPasswordAttempt = true)) }
                is ImportResult.Invalid -> {
                    pendingEncryptedImport = null
                    _uiState.update { it.copy(backupPasswordPrompt = null, statusBannerMessage = result.message) }
                }
            }
        }
    }

    fun syncPendingNow() {
        networkObserver.triggerPendingResolution()
        viewModelScope.launch(errorHandler) {
            delay(800L)
            refreshCachedHistory()
        }
    }

    fun appendDigit(digit: String) {
        val current = _uiState.value.dialedNumber
        if (current.length >= 16) return
        if (digit == "0") lastZeroTapAtMs = System.currentTimeMillis()
        setDialedNumber(current + digit)
    }

    /**
     * Long-press on 0 inserts '+'. Some ROMs deliver the tap before the long-press, which used to
     * leave "0+": if a '0' was appended moments ago, it is replaced instead of kept.
     */
    fun appendPlusFromLongPress() {
        val current = _uiState.value.dialedNumber
        val zeroJustTyped = current.endsWith("0") && System.currentTimeMillis() - lastZeroTapAtMs < 1_000L
        val base = if (zeroJustTyped) current.dropLast(1) else current
        lastZeroTapAtMs = 0L
        if (base.length >= 16) return
        setDialedNumber("$base+")
    }

    fun backspace() {
        val current = _uiState.value.dialedNumber
        if (current.isEmpty()) return
        setDialedNumber(current.dropLast(1))
    }

    fun clearDialedNumber() {
        setDialedNumber("")
    }

    fun setDialedNumber(rawInput: String) {
        val sanitized = rawInput.filter { it.isDigit() || it in setOf('+', '*', '#') }
        val operator = BdOperator.fromNumber(sanitized)
        savedState[KEY_DIALED] = sanitized

        _uiState.update { state ->
            state.copy(
                dialedNumber = sanitized,
                detectedOperator = operator,
                // A new (or cleared) number lets Smart routing choose again.
                keypadSimChosenManually = if (sanitized.isEmpty()) false else state.keypadSimChosenManually,
            )
        }
        updateKeypadRoute()

        refreshSuggestions(sanitized)
        scheduleAutoLookup(sanitized)
    }

    fun forceRetryLookup() {
        val current = _uiState.value.dialedNumber
        val normalized = BdOperator.normalizeBdNumber(current) ?: return
        activeLookupJob?.cancel()
        activeLookupJob = viewModelScope.launch(errorHandler) {
            _uiState.update { it.copy(autoLookup = AutoLookupUiState.Loading(normalized, BdOperator.fromNumber(normalized))) }
            executeLookupAndPublish(normalized, forceRefresh = true)
        }
    }

    fun identifyRecentNumber(rawNumber: String) {
        val normalized = BdOperator.normalizeBdNumber(rawNumber) ?: return
        viewModelScope.launch(errorHandler) {
            _uiState.update { it.copy(resolvingRecentNumber = normalized) }
            val outcome = repository.lookup(normalized)
            val found = outcome.identityOrNull
            if (found != null) {
                val identity = found
                _uiState.update { state ->
                    val hist = state.activeHistoryModal
                    val updatedHist = if (hist != null && (BdOperator.normalizeBdNumber(hist.number) == identity.number || hist.number == rawNumber)) {
                        hist.copy(displayName = identity.name, photoUri = hist.photoUri ?: identity.photoUri)
                    } else {
                        hist
                    }
                    state.copy(
                        resolvingRecentNumber = null,
                        resolvedRecentsMap = state.resolvedRecentsMap + (identity.number to identity),
                        activeHistoryModal = updatedHist,
                    )
                }
                refreshCachedHistory()
            } else {
                _uiState.update {
                    it.copy(resolvingRecentNumber = null, statusBannerMessage = outcome.userMessage())
                }
            }
        }
    }

    fun saveCustomCallerTag(rawNumber: String, customName: String, isSpam: Boolean) {
        viewModelScope.launch(errorHandler) {
            repository.saveCustomTag(rawNumber, customName, isSpam)
            refreshCachedHistory()
            val normalized = BdOperator.canonicalKey(rawNumber)
            // What the user should now see everywhere: the tag, or (for a saved contact) the
            // contact name with the spam flag applied.
            val updated = repository.getInstantMatch(rawNumber)
            val isContact = updated?.source == LookupSource.CONTACTS
            _uiState.update { state ->
                val auto = state.autoLookup
                val autoMatches = when (auto) {
                    is AutoLookupUiState.Resolved -> auto.identity.number == normalized
                    is AutoLookupUiState.Loading -> auto.number == normalized
                    is AutoLookupUiState.Error -> auto.number == normalized
                    is AutoLookupUiState.Unresolved -> auto.number == normalized
                    AutoLookupUiState.Idle -> BdOperator.canonicalKey(state.dialedNumber) == normalized
                }
                state.copy(
                    autoLookup = if (autoMatches && updated != null) AutoLookupUiState.Resolved(updated) else auto,
                    resolvedRecentsMap = if (updated != null && !isContact) state.resolvedRecentsMap + (normalized to updated) else state.resolvedRecentsMap,
                    statusBannerMessage = when {
                        isContact && isSpam -> "Marked as spam. This number is a saved contact, so its contact name is still shown."
                        isContact -> "Tag saved. This number is a saved contact, so the contact name is shown instead."
                        else -> "Tag saved: ${customName.trim()}"
                    },
                )
            }
            // The post-call sheet is driven by CallManager: show the new name there immediately.
            if (updated != null) CallManager.updateLastEndedIdentity(normalized, updated)
            refreshSuggestions(_uiState.value.dialedNumber)
        }
    }

    fun toggleBlock(rawNumber: String) {
        val normalized = BdOperator.normalizeBdNumber(rawNumber) ?: BdOperator.stripToDigits(rawNumber)
        if (normalized.isBlank()) return
        viewModelScope.launch(errorHandler) {
            val currentlyBlocked = repository.isBlocked(normalized)
            repository.setBlocked(normalized, !currentlyBlocked)
            refreshCachedHistory()
            val autoState = _uiState.value.autoLookup
            if (autoState is AutoLookupUiState.Resolved && autoState.identity.number == normalized) {
                val updated = repository.getInstantMatch(normalized) ?: autoState.identity.copy(isBlocked = !currentlyBlocked)
                _uiState.update { it.copy(autoLookup = AutoLookupUiState.Resolved(updated)) }
            }
        }
    }

    fun clearLocalCache() {
        viewModelScope.launch(errorHandler) {
            repository.clearCache()
            refreshCachedHistory()
            refreshSuggestions(_uiState.value.dialedNumber)
        }
    }

    private fun recomputeFilteredContacts() {
        contactFilterJob?.cancel()
        contactFilterJob = viewModelScope.launch(errorHandler) {
            val snapshot = _uiState.value
            val result = withContext(Dispatchers.Default) {
                val base = snapshot.contacts.filter { contact ->
                    val matchesFilter = when (val f = snapshot.contactsFilter) {
                        ContactsFilterSelection.All -> true
                        ContactsFilterSelection.Favorites -> contact.isStarred
                        is ContactsFilterSelection.Category -> contact.accounts.any { it.category == f.category }
                        is ContactsFilterSelection.Account -> contact.accounts.any { it.key == f.accountKey }
                    }
                    val matchesGroup = snapshot.selectedGroupTitle == null ||
                        contact.groups.any { it.equals(snapshot.selectedGroupTitle, ignoreCase = true) }
                    matchesFilter && matchesGroup
                }
                HybridContactSearch.searchContacts(base, snapshot.contactSearchQuery)
            }
            _uiState.update { it.copy(filteredContacts = result) }
        }
    }

    private fun refreshSuggestions(rawInput: String) {
        suggestionJob?.cancel()
        val digits = BdOperator.stripToDigits(rawInput)
        if (digits.length < 2) {
            _uiState.update { it.copy(suggestions = emptyList()) }
            return
        }

        suggestionJob = viewModelScope.launch(errorHandler) {
            val stateSnapshot = _uiState.value
            val rankedContacts = withContext(Dispatchers.Default) {
                stateSnapshot.contacts
                    .mapNotNull { c ->
                        val score = HybridContactSearch.scoreDialpadDigits(c, digits)
                        if (score > 0) c to score else null
                    }
                    .sortedByDescending { it.second }
                    .take(10)
            }

            val suggestionsMap = LinkedHashMap<String, DialerSuggestion>()
            for ((contact, _) in rankedContacts) {
                val matchedItem = contact.numbers.firstOrNull {
                    BdOperator.stripToDigits(it.raw).contains(digits)
                } ?: contact.numbers.first()
                val key = matchedItem.normalized ?: BdOperator.stripToDigits(matchedItem.raw)
                if (key.isNotEmpty() && !suggestionsMap.containsKey(key)) {
                    suggestionsMap[key] = DialerSuggestion(
                        number = matchedItem.normalized ?: matchedItem.raw,
                        displayName = contact.name,
                        operator = matchedItem.operator,
                        origin = SuggestionOrigin.CONTACT,
                        photoUri = contact.photoUri,
                        accountHint = matchedItem.accountSource.displayLabel,
                    )
                }
            }

            val cachedMatches = repository.searchCachedIdentities(digits, limit = 10)
            for (item in cachedMatches) {
                if (!suggestionsMap.containsKey(item.number)) {
                    suggestionsMap[item.number] = DialerSuggestion(
                        number = item.number,
                        displayName = item.name,
                        operator = item.operator,
                        origin = SuggestionOrigin.CACHE,
                        photoUri = item.photoUri,
                        isSpam = item.isSpam || item.isBlocked,
                        trustScore = item.trustLevel.score,
                    )
                }
            }

            for (log in stateSnapshot.recents) {
                val logDigits = BdOperator.stripToDigits(log.number)
                val key = log.normalizedNumber ?: logDigits
                if (logDigits.contains(digits) && key.isNotEmpty() && !suggestionsMap.containsKey(key)) {
                    val resolved = log.normalizedNumber?.let { stateSnapshot.resolvedRecentsMap[it] }
                    suggestionsMap[key] = DialerSuggestion(
                        number = log.normalizedNumber ?: log.number,
                        displayName = log.cachedOrContactName ?: resolved?.name ?: log.number,
                        operator = log.operator,
                        origin = SuggestionOrigin.RECENT,
                        photoUri = log.photoUri ?: resolved?.photoUri,
                        isSpam = resolved?.isSpam == true || log.direction == CallDirection.BLOCKED,
                        trustScore = resolved?.trustLevel?.score,
                    )
                }
                if (suggestionsMap.size >= 16) break
            }

            _uiState.update { it.copy(suggestions = suggestionsMap.values.take(14)) }
        }
    }

    private fun scheduleAutoLookup(rawInput: String) {
        activeLookupJob?.cancel()
        val normalized = BdOperator.normalizeBdNumber(rawInput)
        if (normalized == null) {
            _uiState.update { it.copy(autoLookup = AutoLookupUiState.Idle) }
            return
        }

        val operator = BdOperator.fromNumber(normalized)
        activeLookupJob = viewModelScope.launch(errorHandler) {
            val instant = repository.getInstantMatch(normalized)
            if (instant != null) {
                _uiState.update { it.copy(autoLookup = AutoLookupUiState.Resolved(instant)) }
                return@launch
            }

            _uiState.update { it.copy(autoLookup = AutoLookupUiState.Loading(normalized, operator)) }
            delay(350L)
            executeLookupAndPublish(normalized, forceRefresh = false)
        }
    }

    private suspend fun executeLookupAndPublish(normalized: String, forceRefresh: Boolean) {
        val outcome = repository.lookup(normalized, forceRefresh = forceRefresh)
        val operator = BdOperator.fromNumber(normalized)
        when (outcome) {
            is LookupOutcome.Found -> {
                val identity = outcome.identity
                _uiState.update { state ->
                    state.copy(
                        autoLookup = AutoLookupUiState.Resolved(identity),
                        resolvedRecentsMap = state.resolvedRecentsMap + (identity.number to identity),
                    )
                }
                updateKeypadRoute() // the live carrier (MNP) may change the on-net SIM
                refreshCachedHistory()
                refreshSuggestions(_uiState.value.dialedNumber)
            }
            is LookupOutcome.Invalid -> _uiState.update {
                it.copy(autoLookup = AutoLookupUiState.Error(normalized, "Enter a valid 11-digit BD number (01XXXXXXXXX)"))
            }
            else -> _uiState.update { it.copy(autoLookup = AutoLookupUiState.Unresolved(normalized, operator, outcome.toUnresolvedKind())) }
        }
    }

    private fun refreshCachedHistory() {
        cachedHistoryJob?.cancel()
        cachedHistoryJob = viewModelScope.launch(errorHandler) {
            val cached = repository.getRecentCachedIdentities(limit = 100)
            _uiState.update {
                it.copy(
                    recentResolvedCache = cached,
                    resolvedRecentsMap = cached.associateBy { item -> item.number },
                )
            }
        }
    }

    companion object {
        private const val KEY_DIALED = "dialed_number"
        private const val DEVICE_RELOAD_DEBOUNCE_MS = 800L
        private const val FAVORITES_MAX = 20
        private const val KEY_TAB = "active_tab"

        /** Factory with SavedStateHandle so the half-typed number and tab survive process death. */
        fun factory(
            repository: CallerLookupRepository,
            contactsAndLogs: DeviceContactsAndLogsDataSource,
            preferences: DialerPreferences,
            networkObserver: NetworkConnectivityObserver,
            deviceDataChanges: Flow<Unit> = emptyFlow(),
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                DialerViewModel(
                    createSavedStateHandle(), repository, contactsAndLogs, preferences, networkObserver, deviceDataChanges,
                )
            }
        }
    }
}

internal fun LookupOutcome.toUnresolvedKind(): UnresolvedKind = when (this) {
    is LookupOutcome.Unverified -> UnresolvedKind.UNVERIFIED
    is LookupOutcome.Offline -> UnresolvedKind.OFFLINE
    is LookupOutcome.Disabled -> UnresolvedKind.DISABLED
    else -> UnresolvedKind.NOT_FOUND
}

internal fun LookupOutcome.userMessage(): String = when (this) {
    is LookupOutcome.Found -> "Identified: ${identity.name}"
    is LookupOutcome.NotFound -> "No name found for this number"
    is LookupOutcome.Unverified -> "This number couldn't be verified"
    is LookupOutcome.Offline -> "You're offline. Try again when connected."
    is LookupOutcome.Disabled -> "Online lookup isn't set up in this build"
    is LookupOutcome.Invalid -> "Not a valid Bangladeshi mobile number"
}
