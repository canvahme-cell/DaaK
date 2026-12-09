package com.bdlookup.dialer.data.local

import android.content.Context
import androidx.core.content.edit
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.IncomingCallStyle
import com.bdlookup.dialer.domain.OutgoingSimPolicy
import com.bdlookup.dialer.domain.QuietHoursConfig
import com.bdlookup.dialer.domain.SpamAction
import com.bdlookup.dialer.domain.SwipeLeftAction
import com.bdlookup.dialer.domain.SpeedDialEntry
import com.bdlookup.dialer.domain.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class DialerPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("bd_dialer_prefs", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _themeMode = MutableStateFlow(loadThemeMode())
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _dynamicColorEnabled = MutableStateFlow(prefs.getBoolean(KEY_DYNAMIC_COLOR, false))
    /** Material You (wallpaper) colours instead of the curated Midnight / Paper themes. Android 12+. */
    val dynamicColorEnabled: StateFlow<Boolean> = _dynamicColorEnabled.asStateFlow()

    private val _dialpadTonesEnabled = MutableStateFlow(prefs.getBoolean(KEY_DIALPAD_TONES, true))
    val dialpadTonesEnabled: StateFlow<Boolean> = _dialpadTonesEnabled.asStateFlow()

    // Background pre-sync sends call-log numbers to the live lookup service, so it is OFF by default
    // and only counts as enabled once the user accepted the in-app disclosure (consent v1).
    private val _autoPreSyncEnabled = MutableStateFlow(
        prefs.getBoolean(KEY_AUTO_PRESYNC, false) && prefs.getBoolean(KEY_PRESYNC_CONSENT, false),
    )
    val autoPreSyncEnabled: StateFlow<Boolean> = _autoPreSyncEnabled.asStateFlow()

    private val _incomingCallStyle = MutableStateFlow(loadIncomingCallStyle())
    val incomingCallStyle: StateFlow<IncomingCallStyle> = _incomingCallStyle.asStateFlow()

    private val _customRingtoneUri = MutableStateFlow(prefs.getString(KEY_RINGTONE_URI, null))
    val customRingtoneUri: StateFlow<String?> = _customRingtoneUri.asStateFlow()

    private val _callStateHapticsEnabled = MutableStateFlow(prefs.getBoolean(KEY_CALL_STATE_HAPTICS, true))
    val callStateHapticsEnabled: StateFlow<Boolean> = _callStateHapticsEnabled.asStateFlow()

    private val _outgoingSimPolicy = MutableStateFlow(loadOutgoingSimPolicy())
    val outgoingSimPolicy: StateFlow<OutgoingSimPolicy> = _outgoingSimPolicy.asStateFlow()

    private val _autoRejectHighRisk = MutableStateFlow(prefs.getBoolean(KEY_AUTO_REJECT_SPAM, false))
    val autoRejectHighRisk: StateFlow<Boolean> = _autoRejectHighRisk.asStateFlow()

    private val _blockUnknownPrivate = MutableStateFlow(prefs.getBoolean(KEY_BLOCK_PRIVATE, false))
    val blockUnknownPrivate: StateFlow<Boolean> = _blockUnknownPrivate.asStateFlow()

    private val _blockedPrefixes = MutableStateFlow(
        loadStringList(KEY_BLOCKED_PREFIXES, emptyList()).mapNotNull { BdOperator.normalizePrefix(it) }.distinct(),
    )
    val blockedPrefixes: StateFlow<List<String>> = _blockedPrefixes.asStateFlow()

    private val _speedDials = MutableStateFlow(loadSpeedDials())
    val speedDials: StateFlow<Map<String, SpeedDialEntry>> = _speedDials.asStateFlow()

    private val _rejectSmsTemplates = MutableStateFlow(
        loadStringList(KEY_REJECT_SMS_TEMPLATES, DEFAULT_SMS_TEMPLATES),
    )
    val rejectSmsTemplates: StateFlow<List<String>> = _rejectSmsTemplates.asStateFlow()

    private val _callNotes = MutableStateFlow(loadCallNotes())
    val callNotes: StateFlow<Map<String, String>> = _callNotes.asStateFlow()

    // ---------- Phase 2b ----------

    private val _operatorRoutingEnabled = MutableStateFlow(prefs.getBoolean(KEY_OPERATOR_ROUTING, true))
    /** Smart SIM policy only: prefer the SIM on the same network as the number (on-net). */
    val operatorRoutingEnabled: StateFlow<Boolean> = _operatorRoutingEnabled.asStateFlow()

    private val _simPins = MutableStateFlow(loadMap<Int>(KEY_SIM_PINS))
    /** canonical number → SIM slot (1-based) the user pinned for that number. */
    val simPins: StateFlow<Map<String, Int>> = _simPins.asStateFlow()

    private val _handledMissed = MutableStateFlow(loadMap<Long>(KEY_HANDLED_MISSED))
    /** canonical number → time the user marked its missed calls as handled. */
    val handledMissed: StateFlow<Map<String, Long>> = _handledMissed.asStateFlow()

    private val _quietHours = MutableStateFlow(loadQuietHours())
    val quietHours: StateFlow<QuietHoursConfig> = _quietHours.asStateFlow()

    private val _spamAction = MutableStateFlow(loadSpamAction())
    /** What to do with spam-flagged (non-contact) callers: off / silence / reject. */
    val spamAction: StateFlow<SpamAction> = _spamAction.asStateFlow()

    fun setOperatorRoutingEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_OPERATOR_ROUTING, enabled) }
        _operatorRoutingEnabled.value = enabled
    }

    /** [slot] null removes the pin. */
    @Synchronized
    fun setSimPin(canonicalNumber: String, slot: Int?) {
        if (canonicalNumber.isBlank()) return
        val updated = _simPins.value.toMutableMap().apply { if (slot == null) remove(canonicalNumber) else put(canonicalNumber, slot) }
        prefs.edit { putString(KEY_SIM_PINS, json.encodeToString(updated)) }
        _simPins.value = updated
    }

    @Synchronized
    fun markMissedHandled(canonicalNumber: String, atMs: Long = System.currentTimeMillis()) {
        if (canonicalNumber.isBlank()) return
        // Drop entries older than 14 days so the map stays small.
        val cutoff = atMs - 14L * 24 * 60 * 60 * 1000
        val updated = _handledMissed.value.filterValues { it >= cutoff }.toMutableMap().apply { put(canonicalNumber, atMs) }
        prefs.edit { putString(KEY_HANDLED_MISSED, json.encodeToString(updated)) }
        _handledMissed.value = updated
    }

    /** Marks several numbers handled at once; returns the previous map so the UI can undo. */
    @Synchronized
    fun markAllMissedHandled(canonicalNumbers: Collection<String>, atMs: Long = System.currentTimeMillis()): Map<String, Long> {
        val previous = _handledMissed.value
        val cutoff = atMs - 14L * 24 * 60 * 60 * 1000
        val updated = previous.filterValues { it >= cutoff }.toMutableMap()
        canonicalNumbers.filter { it.isNotBlank() }.forEach { updated[it] = atMs }
        prefs.edit { putString(KEY_HANDLED_MISSED, json.encodeToString(updated)) }
        _handledMissed.value = updated
        return previous
    }

    /** Restores an earlier handled map (Undo of [markAllMissedHandled]). */
    @Synchronized
    fun restoreHandledMissed(snapshot: Map<String, Long>) {
        prefs.edit { putString(KEY_HANDLED_MISSED, json.encodeToString(snapshot)) }
        _handledMissed.value = snapshot
    }

    @Synchronized
    fun updateQuietHours(transform: (QuietHoursConfig) -> QuietHoursConfig) {
        val updated = transform(_quietHours.value)
        prefs.edit {
            putBoolean(KEY_QUIET_ENABLED, updated.enabled)
            putInt(KEY_QUIET_START, updated.startMinute)
            putInt(KEY_QUIET_END, updated.endMinute)
            putString(KEY_VIP_NUMBERS, json.encodeToString(updated.vipNumbers.toList()))
            putBoolean(KEY_REPEAT_BREAKTHROUGH, updated.repeatCallerBreakthrough)
        }
        _quietHours.value = updated
    }

    fun setSpamAction(action: SpamAction) {
        prefs.edit {
            putString(KEY_SPAM_ACTION, action.name)
            putBoolean(KEY_AUTO_REJECT_SPAM, action == SpamAction.REJECT)
        }
        _spamAction.value = action
        _autoRejectHighRisk.value = action == SpamAction.REJECT
    }

    // ---------- Phase 2c ----------

    private val _swipeLeftAction = MutableStateFlow(
        runCatching { SwipeLeftAction.valueOf(prefs.getString(KEY_SWIPE_LEFT_ACTION, null) ?: "") }.getOrDefault(SwipeLeftAction.WHATSAPP),
    )
    /** Recents: what swiping a row to the left does (right always calls). */
    val swipeLeftAction: StateFlow<SwipeLeftAction> = _swipeLeftAction.asStateFlow()

    private val _autostartConfirmed = MutableStateFlow(prefs.getBoolean(KEY_AUTOSTART_CONFIRMED, false))
    /** The user confirmed the vendor autostart / background pop-up switches (Android can't report them). */
    val autostartConfirmed: StateFlow<Boolean> = _autostartConfirmed.asStateFlow()

    fun setSwipeLeftAction(action: SwipeLeftAction) {
        prefs.edit { putString(KEY_SWIPE_LEFT_ACTION, action.name) }
        _swipeLeftAction.value = action
    }

    fun setAutostartConfirmed(confirmed: Boolean) {
        prefs.edit { putBoolean(KEY_AUTOSTART_CONFIRMED, confirmed) }
        _autostartConfirmed.value = confirmed
    }

    private inline fun <reified V> loadMap(key: String): Map<String, V> {
        val raw = prefs.getString(key, null) ?: return emptyMap()
        return runCatching { json.decodeFromString<Map<String, V>>(raw) }.getOrDefault(emptyMap())
    }

    private fun loadQuietHours(): QuietHoursConfig = QuietHoursConfig(
        enabled = prefs.getBoolean(KEY_QUIET_ENABLED, false),
        startMinute = prefs.getInt(KEY_QUIET_START, 22 * 60),
        endMinute = prefs.getInt(KEY_QUIET_END, 7 * 60),
        vipNumbers = loadStringList(KEY_VIP_NUMBERS, emptyList()).toSet(),
        repeatCallerBreakthrough = prefs.getBoolean(KEY_REPEAT_BREAKTHROUGH, true),
    )

    /** Migrates the old on/off "auto-reject" switch to the new three-way setting. */
    private fun loadSpamAction(): SpamAction {
        val stored = prefs.getString(KEY_SPAM_ACTION, null)
        if (stored != null) return runCatching { SpamAction.valueOf(stored) }.getOrDefault(SpamAction.OFF)
        return if (prefs.getBoolean(KEY_AUTO_REJECT_SPAM, false)) SpamAction.REJECT else SpamAction.OFF
    }

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit { putString(KEY_THEME_MODE, mode.name) }
        _themeMode.value = mode
    }

    fun cycleThemeMode() {
        val next = when (_themeMode.value) {
            ThemeMode.NIGHT -> ThemeMode.DAY
            ThemeMode.DAY -> ThemeMode.SYSTEM
            ThemeMode.SYSTEM -> ThemeMode.NIGHT
        }
        setThemeMode(next)
    }

    fun setDynamicColorEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_DYNAMIC_COLOR, enabled) }
        _dynamicColorEnabled.value = enabled
    }

    fun setDialpadTonesEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_DIALPAD_TONES, enabled) }
        _dialpadTonesEnabled.value = enabled
    }

    /** Enabling requires [consentGiven] = true (the disclosure dialog was accepted). */
    @Synchronized
    fun setAutoPreSyncEnabled(enabled: Boolean, consentGiven: Boolean = false) {
        prefs.edit {
            putBoolean(KEY_AUTO_PRESYNC, enabled)
            if (enabled && consentGiven) putBoolean(KEY_PRESYNC_CONSENT, true)
        }
        _autoPreSyncEnabled.value = enabled && (consentGiven || prefs.getBoolean(KEY_PRESYNC_CONSENT, false))
    }

    val hasPreSyncConsent: Boolean get() = prefs.getBoolean(KEY_PRESYNC_CONSENT, false)

    fun setIncomingCallStyle(style: IncomingCallStyle) {
        prefs.edit { putString(KEY_INCOMING_STYLE, style.name) }
        _incomingCallStyle.value = style
    }

    fun setCustomRingtoneUri(uriString: String?) {
        prefs.edit { putString(KEY_RINGTONE_URI, uriString) }
        _customRingtoneUri.value = uriString
    }

    fun setCallStateHapticsEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_CALL_STATE_HAPTICS, enabled) }
        _callStateHapticsEnabled.value = enabled
    }

    fun setOutgoingSimPolicy(policy: OutgoingSimPolicy) {
        prefs.edit { putString(KEY_OUTGOING_SIM_POLICY, policy.name) }
        _outgoingSimPolicy.value = policy
    }

    /** Legacy on/off switch; kept in sync with [spamAction]. */
    fun setAutoRejectHighRisk(enabled: Boolean) = setSpamAction(if (enabled) SpamAction.REJECT else SpamAction.OFF)

    fun setBlockUnknownPrivate(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_BLOCK_PRIVATE, enabled) }
        _blockUnknownPrivate.value = enabled
    }

    /** @return false when the prefix is invalid (fewer than 4 digits after normalising to national form). */
    @Synchronized
    fun addBlockedPrefix(prefix: String): Boolean {
        val normalized = BdOperator.normalizePrefix(prefix) ?: return false
        replaceBlockedPrefixes((_blockedPrefixes.value + normalized).distinct())
        return true
    }

    @Synchronized
    fun removeBlockedPrefix(prefix: String) {
        replaceBlockedPrefixes(_blockedPrefixes.value.filterNot { it == prefix })
    }

    @Synchronized
    fun replaceBlockedPrefixes(list: List<String>) {
        val cleanList = list.mapNotNull { BdOperator.normalizePrefix(it) }.distinct()
        prefs.edit { putString(KEY_BLOCKED_PREFIXES, json.encodeToString(cleanList)) }
        _blockedPrefixes.value = cleanList
    }

    /** @return false when the digit is not 1–9 or the number is not a plausible phone number. */
    @Synchronized
    fun setSpeedDial(digit: String, number: String, displayName: String): Boolean {
        if (digit.length != 1 || digit[0] !in '1'..'9' || !BdOperator.isPlausiblePhoneNumber(number)) return false
        val updated = _speedDials.value.toMutableMap().apply {
            put(digit, SpeedDialEntry(digit = digit, number = number.trim(), displayName = displayName.ifBlank { number }))
        }
        replaceSpeedDials(updated)
        return true
    }

    @Synchronized
    fun removeSpeedDial(digit: String) {
        val updated = _speedDials.value.toMutableMap().apply { remove(digit) }
        replaceSpeedDials(updated)
    }

    @Synchronized
    fun replaceSpeedDials(map: Map<String, SpeedDialEntry>) {
        prefs.edit { putString(KEY_SPEED_DIALS, json.encodeToString(map.values.toList())) }
        _speedDials.value = map
    }

    @Synchronized
    fun addRejectSmsTemplate(message: String) {
        val clean = message.trim()
        if (clean.isEmpty()) return
        replaceRejectSmsTemplates((_rejectSmsTemplates.value + clean).distinct())
    }

    @Synchronized
    fun removeRejectSmsTemplate(message: String) {
        val updated = _rejectSmsTemplates.value.filterNot { it == message }
        if (updated.isNotEmpty()) replaceRejectSmsTemplates(updated)
    }

    @Synchronized
    fun replaceRejectSmsTemplates(list: List<String>) {
        val clean = list.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        prefs.edit { putString(KEY_REJECT_SMS_TEMPLATES, json.encodeToString(clean)) }
        _rejectSmsTemplates.value = clean
    }

    @Synchronized
    fun saveCallNote(numberKey: String, note: String) {
        val trimmedKey = numberKey.trim()
        if (trimmedKey.isEmpty()) return
        val updated = _callNotes.value.toMutableMap()
        if (note.isBlank()) {
            updated.remove(trimmedKey)
        } else {
            updated[trimmedKey] = note.trim()
        }
        replaceCallNotes(updated)
    }

    @Synchronized
    fun replaceCallNotes(map: Map<String, String>) {
        val clean = map.filterKeys { it.isNotBlank() }.filterValues { it.isNotBlank() }
        prefs.edit { putString(KEY_CALL_NOTES, json.encodeToString(clean)) }
        _callNotes.value = clean
    }

    private fun loadThemeMode(): ThemeMode {
        val raw = prefs.getString(KEY_THEME_MODE, ThemeMode.NIGHT.name)
        return runCatching { ThemeMode.valueOf(raw ?: ThemeMode.NIGHT.name) }.getOrDefault(ThemeMode.NIGHT)
    }

    private fun loadIncomingCallStyle(): IncomingCallStyle {
        val raw = prefs.getString(KEY_INCOMING_STYLE, IncomingCallStyle.SMART.name)
        return runCatching { IncomingCallStyle.valueOf(raw ?: IncomingCallStyle.SMART.name) }
            .getOrDefault(IncomingCallStyle.SMART)
    }

    private fun loadOutgoingSimPolicy(): OutgoingSimPolicy {
        val raw = prefs.getString(KEY_OUTGOING_SIM_POLICY, OutgoingSimPolicy.SMART_LAST_SIM.name)
        return runCatching { OutgoingSimPolicy.valueOf(raw ?: OutgoingSimPolicy.SMART_LAST_SIM.name) }
            .getOrDefault(OutgoingSimPolicy.SMART_LAST_SIM)
    }

    private fun loadStringList(key: String, fallback: List<String>): List<String> {
        val raw = prefs.getString(key, null) ?: return fallback
        return runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(fallback)
    }

    private fun loadSpeedDials(): Map<String, SpeedDialEntry> {
        val raw = prefs.getString(KEY_SPEED_DIALS, null) ?: return emptyMap()
        return runCatching {
            json.decodeFromString<List<SpeedDialEntry>>(raw).associateBy { it.digit }
        }.getOrDefault(emptyMap())
    }

    private fun loadCallNotes(): Map<String, String> {
        val raw = prefs.getString(KEY_CALL_NOTES, null) ?: return emptyMap()
        return runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrDefault(emptyMap())
    }

    companion object {
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_DIALPAD_TONES = "dialpad_tones"
        private const val KEY_DYNAMIC_COLOR = "dynamic_color"
        private const val KEY_AUTO_PRESYNC = "auto_presync"
        private const val KEY_PRESYNC_CONSENT = "auto_presync_consent_v1"
        private const val KEY_INCOMING_STYLE = "incoming_call_style"
        private const val KEY_RINGTONE_URI = "custom_ringtone_uri"
        private const val KEY_CALL_STATE_HAPTICS = "call_state_haptics"
        private const val KEY_OUTGOING_SIM_POLICY = "outgoing_sim_policy"
        private const val KEY_AUTO_REJECT_SPAM = "auto_reject_spam"
        private const val KEY_BLOCK_PRIVATE = "block_unknown_private"
        private const val KEY_BLOCKED_PREFIXES = "blocked_prefixes_json"
        private const val KEY_SPEED_DIALS = "speed_dials_json"
        private const val KEY_REJECT_SMS_TEMPLATES = "reject_sms_templates_json"
        private const val KEY_CALL_NOTES = "call_notes_json"
        private const val KEY_OPERATOR_ROUTING = "operator_routing_enabled"
        private const val KEY_SWIPE_LEFT_ACTION = "recents_swipe_left_action"
        private const val KEY_AUTOSTART_CONFIRMED = "setup_autostart_confirmed"
        private const val KEY_SIM_PINS = "sim_pins_json"
        private const val KEY_HANDLED_MISSED = "handled_missed_json"
        private const val KEY_QUIET_ENABLED = "quiet_hours_enabled"
        private const val KEY_QUIET_START = "quiet_hours_start_min"
        private const val KEY_QUIET_END = "quiet_hours_end_min"
        private const val KEY_VIP_NUMBERS = "vip_numbers_json"
        private const val KEY_REPEAT_BREAKTHROUGH = "repeat_caller_breakthrough"
        private const val KEY_SPAM_ACTION = "spam_action"

        private val DEFAULT_SMS_TEMPLATES = listOf(
            "I'll call you right back.",
            "আমি এখন ব্যস্ত আছি, একটু পর কল দিচ্ছি।",
            "মিটিংয়ে আছি, অনুগ্রহ করে মেসেজ দিন।",
            "ড্রাইভিং করছি, পরে কথা বলবো।",
        )
    }
}
