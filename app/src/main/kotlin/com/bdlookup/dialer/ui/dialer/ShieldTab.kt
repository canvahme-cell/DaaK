package com.bdlookup.dialer.ui.dialer

import android.os.Build
import android.os.PowerManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhonelinkSetup
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.bdlookup.dialer.R
import com.bdlookup.dialer.domain.CacheStats
import com.bdlookup.dialer.domain.IncomingCallStyle
import com.bdlookup.dialer.domain.PhoneFormat
import com.bdlookup.dialer.domain.SetupCheck
import com.bdlookup.dialer.domain.SetupHealth
import com.bdlookup.dialer.domain.SwipeLeftAction
import com.bdlookup.dialer.domain.ThemeMode
import com.bdlookup.dialer.ui.components.SectionTitle
import com.bdlookup.dialer.ui.theme.LocalBdPalette
import com.bdlookup.dialer.ui.theme.Spacing
import com.bdlookup.dialer.ui.theme.numberMedium
import com.bdlookup.dialer.ui.theme.statValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

const val SHIELD_SEARCH_TAG = "shield_search"

/** Shield & Settings: status hero, phone-setup score, grouped sub-pages and settings search. */
@Composable
internal fun ShieldTab(
    state: ShieldUiState,
    stats: CacheStats,
    blockedNumbers: Set<String>,
    settings: DialerSettingsState,
    fullScreenIntentBlocked: Boolean,
    actions: DialerActions,
) {
    var pageName by rememberSaveable { mutableStateOf<String?>(null) }
    val page = pageName?.let { name -> ShieldPage.entries.firstOrNull { it.name == name } }
    BackHandler(enabled = page != null) { pageName = null }

    val context = LocalContext.current
    // Notification / battery state can change in system settings: re-check on every resume.
    var resumeTick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumeTick++ }
    val health = remember(state, fullScreenIntentBlocked, settings.autostartConfirmed, resumeTick) {
        SetupHealth.evaluate(
            isDefaultDialer = state.isDefaultDialer,
            isCallScreeningHeld = state.isCallScreeningHeld,
            canUseFullScreenIntent = !fullScreenIntentBlocked,
            notificationsEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled(),
            ignoringBatteryOptimizations = context.getSystemService(PowerManager::class.java)
                ?.isIgnoringBatteryOptimizations(context.packageName) == true,
            manufacturer = Build.MANUFACTURER.orEmpty(),
            autostartConfirmed = settings.autostartConfirmed,
        )
    }

    if (page == null) {
        ShieldDashboard(
            stats = stats,
            health = health,
            onOpenPage = { pageName = it.name },
            actions = actions,
        )
    } else {
        ShieldSubPage(page = page, onBack = { pageName = null }) {
            when (page) {
                ShieldPage.PHONE_SETUP -> phoneSetupPage(state, health, fullScreenIntentBlocked, actions)
                ShieldPage.SPAM -> spamPage(settings, blockedNumbers, actions)
                ShieldPage.QUIET_HOURS -> item {
                    QuietHoursCard(
                        config = settings.quietHours,
                        onToggle = actions::setQuietHoursEnabled,
                        onSetWindow = actions::setQuietHoursWindow,
                        onToggleRepeat = actions::setRepeatCallerBreakthrough,
                        onAddVip = actions::addVip,
                        onRemoveVip = actions::removeVip,
                    )
                }
                ShieldPage.CALLS_SIM -> callsPage(settings, actions)
                ShieldPage.APPEARANCE -> appearancePage(settings, actions)
                ShieldPage.QUICK_REPLIES -> item {
                    RejectSmsTemplatesCard(
                        templates = settings.rejectSmsTemplates,
                        onAddTemplate = actions::addRejectSmsTemplate,
                        onRemoveTemplate = actions::removeRejectSmsTemplate,
                    )
                }
                ShieldPage.DATA -> dataPage(state, stats, settings, actions)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Dashboard
// ---------------------------------------------------------------------------------------------

@Composable
private fun ShieldDashboard(
    stats: CacheStats,
    health: SetupHealth,
    onOpenPage: (ShieldPage) -> Unit,
    actions: DialerActions,
) {
    val palette = LocalBdPalette.current
    var query by rememberSaveable { mutableStateOf("") }
    val results = remember(query) { SettingsIndex.search(query) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = Spacing.gutter, vertical = Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        item {
            TextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.shield_search_hint)) },
                singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = palette.textMuted) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, contentDescription = "Clear search") }
                },
                shape = RoundedCornerShape(28.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = palette.surface,
                    unfocusedContainerColor = palette.surface,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedTextColor = palette.textPrimary,
                    unfocusedTextColor = palette.textPrimary,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotBlank()) {
            if (results.isEmpty()) {
                item { Text(stringResource(R.string.shield_search_empty), color = palette.textMuted, style = MaterialTheme.typography.bodyMedium) }
            }
            items(results, key = { it.title }) { entry ->
                SettingsTile(
                    icon = iconFor(entry.page),
                    title = entry.title,
                    subtitle = entry.page.title,
                    onClick = {
                        query = ""
                        onOpenPage(entry.page)
                    },
                )
            }
            return@LazyColumn
        }

        item { StatusHero(stats = stats, health = health) }
        item { SetupScoreCard(health = health, actions = actions, onOpenSetup = { onOpenPage(ShieldPage.PHONE_SETUP) }) }
        item { SectionTitle(stringResource(R.string.shield_settings), modifier = Modifier.padding(top = Spacing.xs)) }
        items(ShieldPage.entries.filter { it != ShieldPage.PHONE_SETUP }, key = { it.name }) { p ->
            SettingsTile(icon = iconFor(p), title = p.title, subtitle = p.subtitle, onClick = { onOpenPage(p) })
        }
    }
}

private fun iconFor(page: ShieldPage): ImageVector = when (page) {
    ShieldPage.PHONE_SETUP -> Icons.Filled.PhonelinkSetup
    ShieldPage.SPAM -> Icons.Filled.Block
    ShieldPage.QUIET_HOURS -> Icons.Filled.Bedtime
    ShieldPage.CALLS_SIM -> Icons.Filled.SimCard
    ShieldPage.APPEARANCE -> Icons.Filled.Palette
    ShieldPage.QUICK_REPLIES -> Icons.AutoMirrored.Filled.Chat
    ShieldPage.DATA -> Icons.Filled.Save
}

@Composable
private fun StatusHero(stats: CacheStats, health: SetupHealth) {
    val palette = LocalBdPalette.current
    val protected = health.passed.containsAll(listOf(SetupCheck.DEFAULT_DIALER, SetupCheck.CALLER_ID))
    val tone = if (protected) palette.success else palette.warning
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(listOf(tone.copy(alpha = 0.22f), palette.primary.copy(alpha = 0.10f), palette.surface)))
            .padding(Spacing.l),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Box(
                modifier = Modifier.size(56.dp).clip(CircleShape).background(tone.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Shield, contentDescription = null, tint = tone, modifier = Modifier.size(30.dp))
            }
            Column {
                Text(
                    stringResource(if (protected) R.string.shield_protected else R.string.shield_attention),
                    color = palette.textPrimary,
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    stringResource(R.string.shield_hero_summary, stats.blockedCount, stats.cachedCount),
                    color = palette.textMuted,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            HeroStat(stringResource(R.string.shield_stat_blocked), stats.blockedCount.toString(), palette.danger, Modifier.weight(1f))
            HeroStat(stringResource(R.string.shield_stat_identified), stats.cachedCount.toString(), palette.secondary, Modifier.weight(1f))
            HeroStat(stringResource(R.string.shield_stat_queued), stats.pendingQueueCount.toString(), palette.warning, Modifier.weight(1f))
        }
    }
}

@Composable
private fun HeroStat(label: String, value: String, color: Color, modifier: Modifier) {
    val palette = LocalBdPalette.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(palette.surface.copy(alpha = 0.7f))
            .padding(horizontal = Spacing.s, vertical = Spacing.xs),
    ) {
        Text(value, color = color, style = MaterialTheme.typography.statValue)
        Text(label, color = palette.textMuted, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** "Your phone setup X/6" with a one-tap fix for every missing item. */
@Composable
private fun SetupScoreCard(health: SetupHealth, actions: DialerActions, onOpenSetup: () -> Unit) {
    val palette = LocalBdPalette.current
    val tone = if (health.isComplete) palette.success else palette.warning
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(palette.surface)
            .padding(Spacing.m),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(52.dp)) {
                CircularProgressIndicator(
                    progress = { health.score / health.total.toFloat() },
                    color = tone,
                    trackColor = palette.surfaceVariant,
                    strokeWidth = 5.dp,
                    modifier = Modifier.size(52.dp),
                )
                Text("${health.score}/${health.total}", color = palette.textPrimary, style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"))
            }
            Column(modifier = Modifier.weight(1f).padding(start = Spacing.s)) {
                Text(stringResource(R.string.setup_title, health.score, health.total), color = palette.textPrimary, style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(if (health.isComplete) R.string.setup_complete else R.string.setup_incomplete),
                    color = palette.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            TextButton(onClick = onOpenSetup) { Text(stringResource(R.string.action_details)) }
        }
        health.missing.forEach { check -> SetupFixRow(check = check, actions = actions) }
    }
}

@Composable
private fun SetupFixRow(check: SetupCheck, actions: DialerActions) {
    val palette = LocalBdPalette.current
    val context = LocalContext.current
    val maker = Build.MANUFACTURER.orEmpty().lowercase()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(palette.surfaceVariant)
            .padding(start = Spacing.s, end = Spacing.xxs, top = Spacing.xxs, bottom = Spacing.xxs)
            .heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = palette.warning, modifier = Modifier.size(20.dp))
        Text(check.title, color = palette.textPrimary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(start = Spacing.xs))
        if (check == SetupCheck.AUTOSTART) {
            TextButton(onClick = { actions.setAutostartConfirmed(true) }) { Text(stringResource(R.string.action_mark_done)) }
        }
        Button(
            onClick = {
                when (check) {
                    SetupCheck.DEFAULT_DIALER -> actions.requestDefaultDialer()
                    SetupCheck.CALLER_ID -> actions.requestCallScreening()
                    SetupCheck.FULL_SCREEN -> openFullScreenIntentSettings(context)
                    SetupCheck.NOTIFICATIONS -> openAppDetails(context)
                    SetupCheck.BATTERY -> openBatterySettings(context)
                    SetupCheck.AUTOSTART -> openVendorAutostart(context, maker)
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = palette.primary, contentColor = palette.onPrimary),
            contentPadding = PaddingValues(horizontal = Spacing.m),
        ) { Text(stringResource(R.string.action_fix)) }
    }
}

@Composable
private fun SettingsTile(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    val palette = LocalBdPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(palette.surface)
            .clickable(onClick = onClick)
            .padding(Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(palette.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = palette.primary, modifier = Modifier.size(22.dp))
        }
        Column(modifier = Modifier.weight(1f).padding(horizontal = Spacing.s)) {
            Text(title, color = palette.textPrimary, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, color = palette.textMuted, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = palette.textMuted)
    }
}

// ---------------------------------------------------------------------------------------------
// Sub-pages
// ---------------------------------------------------------------------------------------------

@Composable
private fun ShieldSubPage(
    page: ShieldPage,
    onBack: () -> Unit,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    val palette = LocalBdPalette.current
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back), tint = palette.textPrimary)
            }
            Text(page.title, color = palette.textPrimary, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = Spacing.gutter, vertical = Spacing.xs),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
            content = content,
        )
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.phoneSetupPage(
    state: ShieldUiState,
    health: SetupHealth,
    fullScreenIntentBlocked: Boolean,
    actions: DialerActions,
) {
    item {
        SettingsCard {
            SetupCheck.entries.forEach { check ->
                val ok = check in health.passed
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 40.dp)) {
                    Icon(
                        if (ok) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                        contentDescription = if (ok) "Done" else "Needs attention",
                        tint = if (ok) LocalBdPalette.current.success else LocalBdPalette.current.warning,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(check.title, color = LocalBdPalette.current.textPrimary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = Spacing.xs))
                }
            }
        }
    }
    item {
        SettingsCard {
            Text(stringResource(R.string.setup_default_apps), color = LocalBdPalette.current.textPrimary, style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                if (!state.isDefaultDialer) {
                    Button(onClick = actions::requestDefaultDialer) { Text("Set default dialer") }
                }
                if (!state.isCallScreeningHeld) {
                    OutlinedButton(onClick = actions::requestCallScreening) { Text("Enable caller ID") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                OutlinedButton(onClick = actions::openSystemDefaultApps) { Text("Default apps") }
                OutlinedButton(onClick = actions::requestPermissions) { Text("Permissions") }
            }
        }
    }
    item { SetupHealthCard(fullScreenIntentBlocked = fullScreenIntentBlocked) }
}

private fun androidx.compose.foundation.lazy.LazyListScope.spamPage(
    settings: DialerSettingsState,
    blockedNumbers: Set<String>,
    actions: DialerActions,
) {
    item {
        SpamRulesCard(
            spamAction = settings.spamAction,
            onSetSpamAction = actions::setSpamAction,
            blockUnknownPrivate = settings.blockUnknownPrivate,
            blockedPrefixes = settings.blockedPrefixes,
            onToggleBlockUnknownPrivate = actions::setBlockUnknownPrivate,
            onAddPrefix = actions::addBlockedPrefix,
            onRemovePrefix = actions::removeBlockedPrefix,
        )
    }
    if (blockedNumbers.isNotEmpty()) {
        item { SectionTitle("Blocked numbers (${blockedNumbers.size})") }
        items(blockedNumbers.sorted(), key = { "blk_$it" }) { num ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(LocalBdPalette.current.surface)
                    .padding(start = Spacing.m, end = Spacing.xxs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(PhoneFormat.display(num), color = LocalBdPalette.current.textPrimary, style = MaterialTheme.typography.numberMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { actions.toggleBlock(num) }) { Text("Unblock") }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.callsPage(settings: DialerSettingsState, actions: DialerActions) {
    item {
        DualSimPolicyCard(
            outgoingSimPolicy = settings.outgoingSimPolicy,
            onSetPolicy = actions::setOutgoingSimPolicy,
            operatorRoutingEnabled = settings.operatorRoutingEnabled,
            onToggleOperatorRouting = actions::setOperatorRouting,
        )
    }
    item {
        SettingsCard {
            Text("Incoming call screen", color = LocalBdPalette.current.textPrimary, style = MaterialTheme.typography.titleMedium)
            Text(settings.incomingCallStyle.description, color = LocalBdPalette.current.textMuted, style = MaterialTheme.typography.bodySmall)
            SegmentedChoice(
                options = listOf(IncomingCallStyle.SMART, IncomingCallStyle.POPUP_WHEN_UNLOCKED, IncomingCallStyle.ALWAYS_FULLSCREEN),
                selected = settings.incomingCallStyle,
                label = {
                    when (it) {
                        IncomingCallStyle.SMART -> "Smart"
                        IncomingCallStyle.POPUP_WHEN_UNLOCKED -> "Popup"
                        IncomingCallStyle.ALWAYS_FULLSCREEN -> "Full screen"
                    }
                },
                onSelect = actions::setIncomingCallStyle,
            )
        }
    }
    item { RingtoneCard(settings.customRingtoneUri, actions) }
    item {
        SettingsCard {
            SwitchRow(
                title = "Vibrate on answer & end",
                subtitle = "A short pulse when a call connects or ends",
                checked = settings.callStateHapticsEnabled,
                onChange = actions::setCallStateHaptics,
            )
        }
    }
    item {
        SettingsCard {
            Text("Recents: swipe left to", color = LocalBdPalette.current.textPrimary, style = MaterialTheme.typography.titleMedium)
            Text("Swipe right always calls.", color = LocalBdPalette.current.textMuted, style = MaterialTheme.typography.bodySmall)
            SegmentedChoice(
                options = SwipeLeftAction.entries.toList(),
                selected = settings.swipeLeftAction,
                label = { it.label },
                onSelect = actions::setSwipeLeftAction,
            )
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.appearancePage(settings: DialerSettingsState, actions: DialerActions) {
    item {
        SettingsCard {
            Text("Theme", color = LocalBdPalette.current.textPrimary, style = MaterialTheme.typography.titleMedium)
            SegmentedChoice(
                options = listOf(ThemeMode.NIGHT, ThemeMode.DAY, ThemeMode.SYSTEM),
                selected = settings.themeMode,
                label = {
                    when (it) {
                        ThemeMode.NIGHT -> "Midnight"
                        ThemeMode.DAY -> "Paper"
                        ThemeMode.SYSTEM -> "Auto"
                    }
                },
                onSelect = actions::setThemeMode,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SwitchRow(
                    title = "Material You colours",
                    subtitle = "Use colours from your wallpaper instead of Midnight / Paper",
                    checked = settings.dynamicColor,
                    onChange = actions::setDynamicColor,
                )
            }
            SwitchRow(
                title = "Keypad tones",
                subtitle = "Play touch tones when you tap the keypad",
                checked = settings.dialpadTonesEnabled,
                onChange = actions::setDialpadTones,
            )
        }
    }
    item { SpeedDialManagerCard(speedDials = settings.speedDials, onEditDigit = actions::editSpeedDial) }
}

private fun androidx.compose.foundation.lazy.LazyListScope.dataPage(
    state: ShieldUiState,
    stats: CacheStats,
    settings: DialerSettingsState,
    actions: DialerActions,
) {
    item { BackupRestoreCard(onExportBackup = actions::exportBackup, onImportBackup = actions::importBackup) }
    item {
        SettingsCard {
            SwitchRow(
                title = "Pre-cache unknown callers",
                subtitle = "Off by default. Sends up to 6 recent non-contact numbers to the online lookup so they're identified before they ring again.",
                checked = settings.autoPreSyncEnabled,
                onChange = actions::setAutoPreSync,
            )
            if (stats.pendingQueueCount > 0) {
                OutlinedButton(onClick = actions::syncPendingNow, modifier = Modifier.fillMaxWidth()) {
                    Text("Sync ${stats.pendingQueueCount} pending lookups now")
                }
            }
        }
    }
    item {
        SectionTitle("Saved lookups (${stats.cachedCount})") {
            if (state.recentResolvedCache.isNotEmpty()) {
                IconButton(onClick = actions::clearCache) {
                    Icon(Icons.Filled.DeleteOutline, contentDescription = "Clear saved lookups", tint = LocalBdPalette.current.danger)
                }
            }
        }
    }
    items(state.recentResolvedCache, key = { "cache_${it.number}" }) { item ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(LocalBdPalette.current.surface)
                .clickable { actions.pickNumber(item.number) }
                .padding(Spacing.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(item.name, color = LocalBdPalette.current.textPrimary, style = MaterialTheme.typography.titleSmall)
                Text("${PhoneFormat.display(item.number)} • ${item.operator.displayName}", color = LocalBdPalette.current.textMuted, style = MaterialTheme.typography.bodySmall)
            }
            Text("${item.trustLevel.score}%", color = LocalBdPalette.current.secondary, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun RingtoneCard(customRingtoneUri: String?, actions: DialerActions) {
    val palette = LocalBdPalette.current
    val context = LocalContext.current
    // Resolving a ringtone title hits a ContentProvider: do it off the main thread.
    val ringtoneTitle by produceState(initialValue = "…", customRingtoneUri) {
        value = if (customRingtoneUri.isNullOrBlank()) {
            "System default ringtone"
        } else {
            withContext(Dispatchers.IO) {
                runCatching { android.media.RingtoneManager.getRingtone(context, customRingtoneUri.toUri())?.getTitle(context) }.getOrNull()
            } ?: "Custom ringtone"
        }
    }
    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.MusicNote, contentDescription = null, tint = palette.primary)
            Column(modifier = Modifier.weight(1f).padding(horizontal = Spacing.s)) {
                Text("Ringtone", color = palette.textPrimary, style = MaterialTheme.typography.titleMedium)
                Text(ringtoneTitle, color = palette.textMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (!customRingtoneUri.isNullOrBlank()) TextButton(onClick = actions::resetRingtone) { Text("Reset") }
            Button(
                onClick = actions::pickRingtone,
                colors = ButtonDefaults.buttonColors(containerColor = palette.primary, contentColor = palette.onPrimary),
            ) { Text("Choose") }
        }
    }
}

@Composable
private fun SettingsCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val palette = LocalBdPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(palette.surface)
            .padding(Spacing.m),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
        content = content,
    )
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val palette = LocalBdPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable { onChange(!checked) }
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = Spacing.s)) {
            Text(title, color = palette.textPrimary, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, color = palette.textMuted, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
