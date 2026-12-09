package com.bdlookup.dialer.ui.dialer

import com.bdlookup.dialer.domain.ContactEntry
import com.bdlookup.dialer.domain.IncomingCallStyle
import com.bdlookup.dialer.domain.OutgoingSimPolicy
import com.bdlookup.dialer.domain.SpamAction
import com.bdlookup.dialer.domain.SwipeLeftAction
import com.bdlookup.dialer.domain.ThemeMode

/**
 * Every user action the main screen can trigger, as one interface instead of ~50 lambda
 * parameters threaded through DialerAppScaffold. Implemented by [DefaultDialerActions]; previews
 * and UI tests use [NoOpDialerActions].
 */
interface DialerActions {
    // Navigation & header
    fun selectTab(tab: DialerTab)
    fun cycleTheme()

    // Keypad
    fun digit(digit: String)
    fun appendPlus()
    fun backspace()
    fun clearNumber()
    fun selectSim(simId: String)
    fun callFromKeypad(number: String)
    fun smartCall(number: String, displayName: String?)
    fun retryLookup()
    fun saveCustomTag(number: String, name: String, isSpam: Boolean)
    fun toggleBlock(number: String)
    fun pickNumber(number: String)
    fun openAddContact(initialName: String, initialNumber: String)
    fun editSpeedDial(digit: String)
    fun dismissFullScreenIntentWarning()

    // Recents
    fun identifyRecent(number: String)
    fun setRecentsFilter(filter: RecentsFilter)
    fun openNumberHistory(number: String, displayName: String, photoUri: String?)
    fun searchRecents(query: String)
    fun loadMoreRecents()

    // Contacts
    fun searchContacts(query: String)
    fun selectContactsFilter(selection: ContactsFilterSelection)
    fun selectContactsGroup(groupTitle: String?)
    fun toggleContactStarred(contact: ContactEntry)

    // Shield & settings
    fun setThemeMode(mode: ThemeMode)
    fun setDynamicColor(enabled: Boolean)
    fun setDialpadTones(enabled: Boolean)
    fun setAutoPreSync(enabled: Boolean)
    fun setCallStateHaptics(enabled: Boolean)
    fun setIncomingCallStyle(style: IncomingCallStyle)
    fun pickRingtone()
    fun resetRingtone()
    fun setOutgoingSimPolicy(policy: OutgoingSimPolicy)
    fun setAutoRejectHighRisk(enabled: Boolean)
    fun setBlockUnknownPrivate(enabled: Boolean)
    fun addBlockedPrefix(prefix: String)
    fun removeBlockedPrefix(prefix: String)
    fun addRejectSmsTemplate(message: String)
    fun removeRejectSmsTemplate(message: String)
    fun exportBackup()
    fun importBackup()
    fun syncPendingNow()
    fun clearCache()

    // System
    fun requestDefaultDialer()
    fun requestCallScreening()
    fun openSystemDefaultApps()
    fun requestPermissions()

    // Phase 2b
    fun markMissedHandled(number: String)
    fun pinSim(number: String, slot: Int?)
    fun setOperatorRouting(enabled: Boolean)
    fun setSpamAction(action: SpamAction)
    fun setQuietHoursEnabled(enabled: Boolean)
    fun setQuietHoursWindow(startMinute: Int, endMinute: Int)
    fun setRepeatCallerBreakthrough(enabled: Boolean)
    fun addVip(number: String)
    fun removeVip(key: String)

    // Phase 2c
    /** Call pill long-press: pick the SIM for this call. */
    fun chooseSimAndCall(number: String)
    fun setSwipeLeftAction(action: SwipeLeftAction)
    fun setAutostartConfirmed(confirmed: Boolean)
    fun markAllMissedHandled(numbers: List<String>)
    fun undoMarkAllHandled()
}

/** Things only the hosting Activity can do (system UI, results, placing calls). */
interface DialerHost {
    fun placeCall(number: String, simId: String?)
    fun requestDefaultDialer()
    fun requestCallScreening()
    fun openSystemDefaultApps()
    fun pickRingtone()
    fun exportBackup(password: String?)
    fun importBackup()
    fun requestPermissions()
    fun requestPermission(permission: String)
}

/**
 * Production wiring: ViewModel for state changes, [host] for Activity-only work, and two UI hooks
 * for dialogs that are owned by the screen (export password, pre-sync consent).
 */
class DefaultDialerActions(
    private val vm: DialerViewModel,
    private val host: DialerHost,
    private val onExportRequested: () -> Unit,
    private val onPreSyncConsentNeeded: () -> Unit,
) : DialerActions {
    private val place: (String, String?) -> Unit = { number, sim -> host.placeCall(number, sim) }

    override fun selectTab(tab: DialerTab) = vm.selectTab(tab)
    override fun cycleTheme() = vm.cycleThemeMode()
    override fun digit(digit: String) = vm.appendDigit(digit)
    override fun appendPlus() = vm.appendPlusFromLongPress()
    override fun backspace() = vm.backspace()
    override fun clearNumber() = vm.clearDialedNumber()
    override fun selectSim(simId: String) = vm.selectSim(simId)
    override fun callFromKeypad(number: String) =
        vm.resolveAndPlaceCall(rawNumber = number, preferKeypadSelectedSim = true, onPlaceCall = place)
    override fun smartCall(number: String, displayName: String?) =
        vm.resolveAndPlaceCall(rawNumber = number, displayName = displayName, onPlaceCall = place)
    override fun retryLookup() = vm.forceRetryLookup()
    override fun saveCustomTag(number: String, name: String, isSpam: Boolean) = vm.saveCustomCallerTag(number, name, isSpam)
    override fun toggleBlock(number: String) = vm.toggleBlock(number)
    override fun pickNumber(number: String) {
        vm.setDialedNumber(number)
        vm.selectTab(DialerTab.KEYPAD)
    }
    override fun openAddContact(initialName: String, initialNumber: String) = vm.openContactEditor(initialName, initialNumber)
    override fun editSpeedDial(digit: String) = vm.openSpeedDialEditor(digit)
    override fun dismissFullScreenIntentWarning() = vm.dismissFullScreenIntentBanner()
    override fun identifyRecent(number: String) = vm.identifyRecentNumber(number)
    override fun setRecentsFilter(filter: RecentsFilter) = vm.setRecentsFilter(filter)
    override fun openNumberHistory(number: String, displayName: String, photoUri: String?) =
        vm.openNumberHistory(number, displayName, photoUri)
    override fun searchRecents(query: String) = vm.searchRecents(query)
    override fun loadMoreRecents() = vm.loadMoreRecents()
    override fun searchContacts(query: String) = vm.updateContactSearch(query)
    override fun selectContactsFilter(selection: ContactsFilterSelection) = vm.setContactsFilter(selection)
    override fun selectContactsGroup(groupTitle: String?) = vm.setContactGroupFilter(groupTitle)
    override fun toggleContactStarred(contact: ContactEntry) = vm.toggleContactStarred(contact)
    override fun setThemeMode(mode: ThemeMode) = vm.setThemeMode(mode)
    override fun setDynamicColor(enabled: Boolean) = vm.setDynamicColorEnabled(enabled)
    override fun setDialpadTones(enabled: Boolean) = vm.setDialpadTonesEnabled(enabled)
    override fun setAutoPreSync(enabled: Boolean) {
        if (enabled && !vm.hasPreSyncConsent) onPreSyncConsentNeeded() else vm.setAutoPreSyncEnabled(enabled)
    }
    override fun setCallStateHaptics(enabled: Boolean) = vm.setCallStateHapticsEnabled(enabled)
    override fun setIncomingCallStyle(style: IncomingCallStyle) = vm.setIncomingCallStyle(style)
    override fun pickRingtone() = host.pickRingtone()
    override fun resetRingtone() = vm.setCustomRingtoneUri(null)
    override fun setOutgoingSimPolicy(policy: OutgoingSimPolicy) = vm.setOutgoingSimPolicy(policy)
    override fun setAutoRejectHighRisk(enabled: Boolean) = vm.setAutoRejectHighRisk(enabled)
    override fun setBlockUnknownPrivate(enabled: Boolean) = vm.setBlockUnknownPrivate(enabled)
    override fun addBlockedPrefix(prefix: String) = vm.addBlockedPrefix(prefix)
    override fun removeBlockedPrefix(prefix: String) = vm.removeBlockedPrefix(prefix)
    override fun addRejectSmsTemplate(message: String) = vm.addRejectSmsTemplate(message)
    override fun removeRejectSmsTemplate(message: String) = vm.removeRejectSmsTemplate(message)
    override fun exportBackup() = onExportRequested()
    override fun importBackup() = host.importBackup()
    override fun syncPendingNow() = vm.syncPendingNow()
    override fun clearCache() = vm.clearLocalCache()
    override fun requestDefaultDialer() = host.requestDefaultDialer()
    override fun requestCallScreening() = host.requestCallScreening()
    override fun openSystemDefaultApps() = host.openSystemDefaultApps()
    override fun requestPermissions() = host.requestPermissions()
    override fun markMissedHandled(number: String) = vm.markMissedHandled(number)
    override fun pinSim(number: String, slot: Int?) = vm.pinSim(number, slot)
    override fun setOperatorRouting(enabled: Boolean) = vm.setOperatorRoutingEnabled(enabled)
    override fun setSpamAction(action: SpamAction) = vm.setSpamAction(action)
    override fun setQuietHoursEnabled(enabled: Boolean) = vm.setQuietHoursEnabled(enabled)
    override fun setQuietHoursWindow(startMinute: Int, endMinute: Int) = vm.setQuietHoursWindow(startMinute, endMinute)
    override fun setRepeatCallerBreakthrough(enabled: Boolean) = vm.setRepeatCallerBreakthrough(enabled)
    override fun addVip(number: String) = vm.addVip(number)
    override fun removeVip(key: String) = vm.removeVip(key)
    override fun chooseSimAndCall(number: String) = vm.openSimPicker(number)
    override fun setSwipeLeftAction(action: SwipeLeftAction) = vm.setSwipeLeftAction(action)
    override fun setAutostartConfirmed(confirmed: Boolean) = vm.setAutostartConfirmed(confirmed)
    override fun markAllMissedHandled(numbers: List<String>) = vm.markAllMissedHandled(numbers)
    override fun undoMarkAllHandled() = vm.undoMarkAllHandled()
}

/** For previews and UI tests. */
open class NoOpDialerActions : DialerActions {
    override fun selectTab(tab: DialerTab) {}
    override fun cycleTheme() {}
    override fun digit(digit: String) {}
    override fun appendPlus() {}
    override fun backspace() {}
    override fun clearNumber() {}
    override fun selectSim(simId: String) {}
    override fun callFromKeypad(number: String) {}
    override fun smartCall(number: String, displayName: String?) {}
    override fun retryLookup() {}
    override fun saveCustomTag(number: String, name: String, isSpam: Boolean) {}
    override fun toggleBlock(number: String) {}
    override fun pickNumber(number: String) {}
    override fun openAddContact(initialName: String, initialNumber: String) {}
    override fun editSpeedDial(digit: String) {}
    override fun dismissFullScreenIntentWarning() {}
    override fun identifyRecent(number: String) {}
    override fun setRecentsFilter(filter: RecentsFilter) {}
    override fun openNumberHistory(number: String, displayName: String, photoUri: String?) {}
    override fun searchRecents(query: String) {}
    override fun loadMoreRecents() {}
    override fun searchContacts(query: String) {}
    override fun selectContactsFilter(selection: ContactsFilterSelection) {}
    override fun selectContactsGroup(groupTitle: String?) {}
    override fun toggleContactStarred(contact: ContactEntry) {}
    override fun setThemeMode(mode: ThemeMode) {}
    override fun setDynamicColor(enabled: Boolean) {}
    override fun setDialpadTones(enabled: Boolean) {}
    override fun setAutoPreSync(enabled: Boolean) {}
    override fun setCallStateHaptics(enabled: Boolean) {}
    override fun setIncomingCallStyle(style: IncomingCallStyle) {}
    override fun pickRingtone() {}
    override fun resetRingtone() {}
    override fun setOutgoingSimPolicy(policy: OutgoingSimPolicy) {}
    override fun setAutoRejectHighRisk(enabled: Boolean) {}
    override fun setBlockUnknownPrivate(enabled: Boolean) {}
    override fun addBlockedPrefix(prefix: String) {}
    override fun removeBlockedPrefix(prefix: String) {}
    override fun addRejectSmsTemplate(message: String) {}
    override fun removeRejectSmsTemplate(message: String) {}
    override fun exportBackup() {}
    override fun importBackup() {}
    override fun syncPendingNow() {}
    override fun clearCache() {}
    override fun requestDefaultDialer() {}
    override fun requestCallScreening() {}
    override fun openSystemDefaultApps() {}
    override fun requestPermissions() {}
    override fun markMissedHandled(number: String) {}
    override fun pinSim(number: String, slot: Int?) {}
    override fun setOperatorRouting(enabled: Boolean) {}
    override fun setSpamAction(action: SpamAction) {}
    override fun setQuietHoursEnabled(enabled: Boolean) {}
    override fun setQuietHoursWindow(startMinute: Int, endMinute: Int) {}
    override fun setRepeatCallerBreakthrough(enabled: Boolean) {}
    override fun addVip(number: String) {}
    override fun removeVip(key: String) {}
    override fun chooseSimAndCall(number: String) {}
    override fun setSwipeLeftAction(action: SwipeLeftAction) {}
    override fun setAutostartConfirmed(confirmed: Boolean) {}
    override fun markAllMissedHandled(numbers: List<String>) {}
    override fun undoMarkAllHandled() {}
}
