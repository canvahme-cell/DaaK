package com.bdlookup.dialer.ui.dialer

import androidx.core.net.toUri
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import com.bdlookup.dialer.R
import com.bdlookup.dialer.domain.PhoneFormat
import com.bdlookup.dialer.ui.components.FloatingPillNavBar
import com.bdlookup.dialer.ui.components.PILL_NAV_TAG
import com.bdlookup.dialer.ui.components.PillNavItem
import com.bdlookup.dialer.ui.theme.BdMotion
import com.bdlookup.dialer.ui.theme.LocalReduceMotion
import com.bdlookup.dialer.ui.theme.Spacing
import com.bdlookup.dialer.ui.theme.numberMedium
import kotlin.coroutines.cancellation.CancellationException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.GppMaybe
import androidx.compose.material.icons.filled.PersonSearch
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.CacheStats
import com.bdlookup.dialer.domain.CallDirection
import com.bdlookup.dialer.domain.CallerIdentity
import com.bdlookup.dialer.domain.DialerSuggestion
import com.bdlookup.dialer.domain.IncomingCallStyle
import com.bdlookup.dialer.domain.LookupSource
import com.bdlookup.dialer.domain.OutgoingSimPolicy
import com.bdlookup.dialer.domain.SpeedDialEntry
import com.bdlookup.dialer.domain.SuggestionOrigin
import com.bdlookup.dialer.domain.ThemeMode
import com.bdlookup.dialer.domain.TrustLevel
import com.bdlookup.dialer.telecom.CallManager
import com.bdlookup.dialer.ui.components.ContactAvatar
import androidx.compose.runtime.produceState
import com.bdlookup.dialer.domain.RecentsGrouping
import com.bdlookup.dialer.domain.UnreturnedCalls
import com.bdlookup.dialer.ui.theme.BDDialerProTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.bdlookup.dialer.ui.theme.LocalBdPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DialerRoute(
    viewModel: DialerViewModel,
    host: DialerHost,
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val stats by viewModel.cacheStats.collectAsStateWithLifecycle()
    val blocked by viewModel.blockedNumbers.collectAsStateWithLifecycle()
    val callNotes by viewModel.callNotes.collectAsStateWithLifecycle()
    val lastEndedCallSummary by CallManager.lastEndedCallSummary.collectAsStateWithLifecycle()

    // Saveable so a rotation / process restart doesn't silently close an open dialog (M-4).
    // The export *password* itself is never saved; the dialog simply reopens empty.
    var postCallTagNumber by rememberSaveable { mutableStateOf<String?>(null) }
    var postCallTagInitial by rememberSaveable { mutableStateOf("") }
    var showExportDialog by rememberSaveable { mutableStateOf(false) }
    var showPreSyncConsent by rememberSaveable { mutableStateOf(false) }

    val actions: DialerActions = remember(viewModel, host) {
        DefaultDialerActions(
            vm = viewModel,
            host = host,
            onExportRequested = { showExportDialog = true },
            onPreSyncConsentNeeded = { showPreSyncConsent = true },
        )
    }

    if (showExportDialog) {
        ExportBackupDialog(
            onDismiss = { showExportDialog = false },
            onExport = { password ->
                showExportDialog = false
                host.exportBackup(password)
            },
        )
    }

    state.backupPasswordPrompt?.let { prompt ->
        BackupPasswordDialog(
            prompt = prompt,
            onSubmit = viewModel::submitBackupPassword,
            onDismiss = viewModel::cancelBackupPassword,
        )
    }

    if (showPreSyncConsent) {
        PreSyncConsentDialog(
            onAccept = {
                showPreSyncConsent = false
                viewModel.setAutoPreSyncEnabled(true, consentGiven = true)
            },
            onDismiss = { showPreSyncConsent = false },
        )
    }

    LaunchedEffect(state.pendingPermissionRequest) {
        val perm = state.pendingPermissionRequest ?: return@LaunchedEffect
        viewModel.consumePermissionRequest()
        host.requestPermission(perm)
    }

    postCallTagNumber?.let { targetNum ->
        CustomTagDialog(
            number = targetNum,
            initialName = postCallTagInitial,
            onDismiss = { postCallTagNumber = null },
            onSave = { tagName, isSpam ->
                viewModel.saveCustomCallerTag(targetNum, tagName, isSpam)
                postCallTagNumber = null
            },
        )
    }

    state.activeSimPicker?.let { pickerReq ->
        SimPickerDialog(
            request = pickerReq,
            simAccounts = state.simAccounts,
            onSelectSim = { chosenSim ->
                viewModel.dismissSimPicker()
                host.placeCall(pickerReq.number, chosenSim)
            },
            onDismiss = viewModel::dismissSimPicker,
        )
    }

    state.activeSpeedDialDigit?.let { digit ->
        SpeedDialAssignDialog(
            digit = digit,
            contacts = state.contacts,
            existing = settings.speedDials[digit],
            onAssign = { number, name ->
                viewModel.setSpeedDial(digit, number, name)
                viewModel.dismissSpeedDialEditor()
            },
            onClear = {
                viewModel.removeSpeedDial(digit)
                viewModel.dismissSpeedDialEditor()
            },
            onDismiss = viewModel::dismissSpeedDialEditor,
        )
    }

    if (lastEndedCallSummary != null && state.activeHistoryModal == null && state.activeContactEditor == null) {
        val summary = lastEndedCallSummary!!
        val noteKey = summary.normalizedNumber ?: BdOperator.stripToDigits(summary.number)
        val isBlocked = noteKey in blocked
        PostCallSummarySheet(
            summary = summary,
            savedNote = callNotes[noteKey].orEmpty(),
            isBlocked = isBlocked,
            onDismiss = CallManager::clearLastEndedCallSummary,
            onSaveNote = { viewModel.saveCallNote(summary.number, it) },
            onCallBack = { num -> actions.smartCall(num, summary.displayName) },
            onSaveContact = { num, name -> viewModel.openContactEditor(initialName = name, initialNumber = num) },
            onTagNumber = { num, name ->
                postCallTagInitial = name
                postCallTagNumber = num
            },
            onToggleBlock = viewModel::toggleBlock,
        )
    }

    LaunchedEffect(state.statusBannerMessage) {
        val msg = state.statusBannerMessage ?: return@LaunchedEffect
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        viewModel.clearStatusBanner()
    }

    state.activeContactEditor?.let { editor ->
        ContactEditorSheet(
            initialName = editor.initialName,
            initialNumber = editor.initialNumber,
            accounts = state.contactAccounts,
            groups = state.contactGroups,
            onDismiss = viewModel::dismissContactEditor,
            onSave = viewModel::saveNewContact,
        )
    }

    state.activeHistoryModal?.let { modal ->
        val norm = BdOperator.normalizeBdNumber(modal.number)
        val cachedIdentity = norm?.let { state.resolvedRecentsMap[it] }
        val noteKey = norm ?: BdOperator.stripToDigits(modal.number)
        val isBlocked = noteKey in blocked
        val isResolving = norm != null && state.resolvingRecentNumber == norm
        NumberHistorySheet(
            number = modal.number,
            displayName = modal.displayName,
            photoUri = modal.photoUri,
            identity = cachedIdentity,
            historyEntries = modal.entries,
            simAccounts = state.simAccounts,
            savedNote = callNotes[noteKey].orEmpty(),
            isLoadingHistory = modal.isLoading,
            isResolvingIdentity = isResolving,
            isBlocked = isBlocked,
            pinnedSlot = settings.simPins[BdOperator.canonicalKey(modal.number)],
            onPinSim = { slot -> viewModel.pinSim(modal.number, slot) },
            onDismiss = viewModel::dismissNumberHistory,
            onCall = { num, explicitSim ->
                viewModel.resolveAndPlaceCall(
                    rawNumber = num,
                    displayName = modal.displayName,
                    explicitSimId = explicitSim,
                    onPlaceCall = host::placeCall,
                )
            },
            onSaveNote = { viewModel.saveCallNote(modal.number, it) },
            onIdentify = viewModel::identifyRecentNumber,
            onSaveContact = { num, name -> viewModel.openContactEditor(initialName = name, initialNumber = num) },
            onToggleBlock = viewModel::toggleBlock,
        )
    }

    DialerAppScaffold(
        state = state,
        settings = settings,
        stats = stats,
        blockedNumbers = blocked,
        actions = actions,
    )
}

/**
 * Main screen shell (Phase 2c): compact header, the active tab (crossfade + 8dp slide, instant
 * with reduce-motion), and a floating pill nav bar. Predictive back on Recents / Contacts /
 * Shield previews a shrink and then returns to the Keypad. Each tab gets only its state slice.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DialerAppScaffold(
    state: DialerUiState,
    settings: DialerSettingsState,
    stats: CacheStats,
    blockedNumbers: Set<String>,
    actions: DialerActions,
) {
    val palette = LocalBdPalette.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    var backProgress by remember { mutableFloatStateOf(0f) }

    PredictiveBackHandler(enabled = state.activeTab != DialerTab.KEYPAD) { progress ->
        try {
            progress.collect { event -> backProgress = event.progress }
            actions.selectTab(DialerTab.KEYPAD)
        } catch (e: CancellationException) {
            throw e
        } finally {
            backProgress = 0f
        }
    }

    val navItems = listOf(
        PillNavItem(stringResource(R.string.tab_keypad), Icons.Filled.Dialpad),
        PillNavItem(stringResource(R.string.tab_recents), Icons.Filled.History),
        PillNavItem(stringResource(R.string.tab_contacts), Icons.Filled.Contacts),
        PillNavItem(stringResource(R.string.tab_shield), Icons.Filled.Shield),
    )
    val imeVisible = WindowInsets.isImeVisible

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .imePadding(),
    ) {
        DialerTopHeader(
            state = state.header(),
            stats = stats,
            themeMode = settings.themeMode,
            onCycleTheme = actions::cycleTheme,
            onRequestDefaultDialer = actions::requestDefaultDialer,
        )
        AnimatedContent(
            targetState = state.activeTab,
            transitionSpec = {
                if (reduceMotion) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    val slide = with(density) { 8.dp.roundToPx() }
                    (fadeIn(tween(BdMotion.MEDIUM_MS)) + slideInVertically(tween(BdMotion.MEDIUM_MS)) { slide }) togetherWith
                        fadeOut(tween(BdMotion.SHORT_MS))
                }
            },
            label = "tabs",
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .graphicsLayer {
                    val scale = 1f - 0.06f * backProgress
                    scaleX = scale
                    scaleY = scale
                    alpha = 1f - 0.25f * backProgress
                },
        ) { tab ->
            when (tab) {
                DialerTab.KEYPAD -> KeypadTab(state = state.keypad(settings), actions = actions)
                DialerTab.RECENTS -> RecentsTab(state = state.recentsSlice(settings, blockedNumbers), actions = actions)
                DialerTab.CONTACTS -> ContactsTabContent(state = state.contactsSlice(settings), actions = actions)
                DialerTab.SHIELD -> ShieldTab(
                    state = state.shield(),
                    stats = stats,
                    blockedNumbers = blockedNumbers,
                    settings = settings,
                    fullScreenIntentBlocked = state.fullScreenIntentBlocked,
                    actions = actions,
                )
            }
        }
        if (!imeVisible) {
            FloatingPillNavBar(
                items = navItems,
                selectedIndex = state.activeTab.ordinal,
                onSelect = { index -> actions.selectTab(DialerTab.entries[index]) },
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(horizontal = Spacing.gutter, vertical = Spacing.xs)
                    .testTag(PILL_NAV_TAG),
            )
        }
    }
}

/** Compact header: app name + status line, theme toggle. */
@Composable
private fun DialerTopHeader(
    state: HeaderUiState,
    stats: CacheStats,
    themeMode: ThemeMode,
    onCycleTheme: () -> Unit,
    onRequestDefaultDialer: () -> Unit,
) {
    val palette = LocalBdPalette.current
    val themeIcon = when (themeMode) {
        ThemeMode.DAY -> Icons.Filled.LightMode
        ThemeMode.NIGHT -> Icons.Filled.DarkMode
        ThemeMode.SYSTEM -> Icons.Filled.BrightnessAuto
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = Spacing.l, end = Spacing.xs, top = Spacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .clickable(enabled = !state.isDefaultDialer, onClickLabel = "Set as default phone app") { onRequestDefaultDialer() }
                .padding(vertical = Spacing.xxs),
        ) {
            Text(
                text = stringResource(R.string.app_name),
                color = palette.textPrimary,
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = if (state.isDefaultDialer) {
                    stringResource(R.string.header_status_default, stats.cachedCount)
                } else {
                    stringResource(R.string.header_status_not_default)
                },
                color = if (state.isDefaultDialer) palette.textMuted else palette.warning,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        IconButton(onClick = onCycleTheme) {
            Icon(themeIcon, contentDescription = stringResource(R.string.header_theme_toggle), tint = palette.primary)
        }
    }
}

@Composable
internal fun AutoLookupCard(
    autoState: AutoLookupUiState,
    onRetry: () -> Unit,
    onCopy: (String) -> Unit,
    onWhatsApp: (String) -> Unit,
    onSaveContact: (number: String, name: String) -> Unit,
    onTagNumber: (number: String, currentName: String) -> Unit,
    onToggleBlock: (String) -> Unit,
) {
    val palette = LocalBdPalette.current
    when (autoState) {
        AutoLookupUiState.Idle -> {
            Surface(
                color = palette.surface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Filled.VerifiedUser, contentDescription = null, tint = palette.primary, modifier = Modifier.size(20.dp))
                    Column {
                        Text("Auto Caller-ID & Suggestions Ready", color = palette.textPrimary, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                        Text(
                            "Type digits for live contact/cache suggestions or 11 digits for full lookup",
                            color = palette.textMuted,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }
        is AutoLookupUiState.Loading -> {
            val opColor = Color(autoState.operator.accentHex)
            Surface(
                color = palette.surface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.5.dp, color = opColor)
                    Column {
                        Text("Identifying ${PhoneFormat.display(autoState.number)}…", color = palette.textPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text("${autoState.operator.displayName} • checking saved and live sources", color = palette.textMuted, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        is AutoLookupUiState.Resolved -> {
            val identity = autoState.identity
            val opColor = Color(identity.operator.accentHex)
            val trustColor = when (identity.trustLevel) {
                TrustLevel.TRUSTWORTHY -> palette.secondary
                TrustLevel.SUSPICIOUS -> palette.warning
                TrustLevel.HIGH_RISK, TrustLevel.BLOCKED -> palette.danger
            }
            val sourceLabel = when (identity.source) {
                LookupSource.CONTACTS -> "Contact"
                LookupSource.LOCAL_CACHE -> "Saved lookup"
                LookupSource.CUSTOM_TAG -> "Your tag"
                LookupSource.LIVE_DIRECT -> "Live lookup"
                LookupSource.LIVE_PROXY -> "Live lookup"
            }

            Surface(
                color = palette.surface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ContactAvatar(
                                name = identity.name,
                                photoUri = identity.photoUri,
                                size = 44.dp,
                                accentColor = opColor,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = identity.name,
                                    color = palette.textPrimary,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Black,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${identity.operator.displayName} • $sourceLabel",
                                    color = opColor,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                color = trustColor.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.border(1.dp, trustColor.copy(alpha = 0.35f), RoundedCornerShape(8.dp)),
                            ) {
                                Text(
                                    text = "${identity.trustLevel.score}%",
                                    color = trustColor,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Black,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                )
                            }
                            IconButton(onClick = { onTagNumber(identity.number, identity.name) }) {
                                Icon(Icons.Filled.Edit, contentDescription = "Edit tag", tint = palette.textMuted, modifier = Modifier.size(20.dp))
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ActionChip(
                            icon = Icons.AutoMirrored.Filled.Chat,
                            label = "WhatsApp",
                            tint = palette.success,
                            modifier = Modifier.weight(1f),
                            onClick = { onWhatsApp(identity.number) },
                        )
                        ActionChip(
                            icon = Icons.Filled.ContentCopy,
                            label = "Copy",
                            tint = palette.primary,
                            modifier = Modifier.weight(1f),
                            onClick = { onCopy(identity.number) },
                        )
                        ActionChip(
                            icon = Icons.Filled.PersonAdd,
                            label = "Save",
                            tint = palette.secondary,
                            modifier = Modifier.weight(1f),
                            onClick = { onSaveContact(identity.number, identity.name) },
                        )
                        ActionChip(
                            icon = Icons.Filled.Block,
                            label = if (identity.isBlocked) "Unblock" else "Block",
                            tint = if (identity.isBlocked) palette.warning else palette.danger,
                            modifier = Modifier.weight(1f),
                            onClick = { onToggleBlock(identity.number) },
                        )
                        IconButton(
                            onClick = onRetry,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(palette.surfaceVariant),
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Refresh lookup", tint = palette.textMuted, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
        is AutoLookupUiState.Error -> {
            Surface(
                color = palette.danger.copy(alpha = 0.1f),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Lookup Failed", color = palette.danger, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                        Text(autoState.message, color = palette.textMuted, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(onClick = onRetry) {
                        Text("Retry", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        is AutoLookupUiState.Unresolved -> UnresolvedLookupCard(
            state = autoState,
            onRetry = onRetry,
            onSaveContact = { onSaveContact(autoState.number, "") },
            onTagNumber = { onTagNumber(autoState.number, "") },
        )
    }
}

/**
 * Each "no name" outcome gets its own look and actions, instead of a fake caller name
 * ("Identity Unverified") or a generic red error.
 */
@Composable
private fun UnresolvedLookupCard(
    state: AutoLookupUiState.Unresolved,
    onRetry: () -> Unit,
    onSaveContact: () -> Unit,
    onTagNumber: () -> Unit,
) {
    val palette = LocalBdPalette.current
    val (icon, tint, title, subtitle) = when (state.kind) {
        UnresolvedKind.NOT_FOUND -> UnresolvedStyle(Icons.Filled.PersonSearch, palette.textMuted, "No name found", "Not in your contacts or the lookup database")
        UnresolvedKind.UNVERIFIED -> UnresolvedStyle(Icons.Filled.GppMaybe, palette.warning, "Couldn't verify this caller", "Be careful sharing personal or payment details")
        UnresolvedKind.OFFLINE -> UnresolvedStyle(Icons.Filled.CloudOff, palette.textMuted, "You're offline", "Connect to the internet and tap Retry")
        UnresolvedKind.DISABLED -> UnresolvedStyle(Icons.Filled.Block, palette.textMuted, "Online lookup is off", "This build has no lookup service configured")
    }
    Surface(
        color = tint.copy(alpha = 0.08f),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier
            .fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, color = palette.textPrimary, style = MaterialTheme.typography.titleSmall)
                    Text(
                        "${PhoneFormat.display(state.number)} • ${state.operator.displayName}. $subtitle",
                        color = palette.textMuted,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.kind == UnresolvedKind.OFFLINE || state.kind == UnresolvedKind.UNVERIFIED) {
                    OutlinedButton(onClick = onRetry) { Text("Retry") }
                }
                OutlinedButton(onClick = onTagNumber) { Text("Tag") }
                OutlinedButton(onClick = onSaveContact) { Text("Save") }
            }
        }
    }
}

private data class UnresolvedStyle(
    val icon: ImageVector,
    val tint: Color,
    val title: String,
    val subtitle: String,
)

@Composable
internal fun CustomTagDialog(
    number: String,
    initialName: String,
    onDismiss: () -> Unit,
    onSave: (name: String, isSpam: Boolean) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var isSpam by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save Caller Tag / Report Spam", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Number: ${PhoneFormat.display(number)}", style = MaterialTheme.typography.numberMedium)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Caller Name / Label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = isSpam, onCheckedChange = { isSpam = it })
                    Text("Mark as Spam / Telemarketer", style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            Button(onClick = { if (name.isNotBlank()) onSave(name, isSpam) }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun ActionChip(
    icon: ImageVector,
    label: String,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(tint.copy(alpha = 0.12f))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(3.dp))
        Text(label, color = tint, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}


@Composable
internal fun PermissionEmptyCard(
    title: String,
    subtitle: String,
    buttonLabel: String,
    onAction: () -> Unit,
) {
    val palette = LocalBdPalette.current
    Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Surface(
            color = palette.surface,
            shape = RoundedCornerShape(28.dp),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Filled.Shield, contentDescription = null, tint = palette.primary, modifier = Modifier.size(36.dp))
                Text(title, color = palette.textPrimary, style = MaterialTheme.typography.titleLarge)
                Text(subtitle, color = palette.textMuted, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                Button(
                    onClick = onAction,
                    modifier = Modifier.height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = palette.primary, contentColor = palette.onPrimary),
                ) {
                    Text(buttonLabel, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

internal fun playDtmfTone(toneGenerator: ToneGenerator?, digit: String) {
    val tone = when (digit) {
        "0" -> ToneGenerator.TONE_DTMF_0
        "1" -> ToneGenerator.TONE_DTMF_1
        "2" -> ToneGenerator.TONE_DTMF_2
        "3" -> ToneGenerator.TONE_DTMF_3
        "4" -> ToneGenerator.TONE_DTMF_4
        "5" -> ToneGenerator.TONE_DTMF_5
        "6" -> ToneGenerator.TONE_DTMF_6
        "7" -> ToneGenerator.TONE_DTMF_7
        "8" -> ToneGenerator.TONE_DTMF_8
        "9" -> ToneGenerator.TONE_DTMF_9
        "*" -> ToneGenerator.TONE_DTMF_S
        "#" -> ToneGenerator.TONE_DTMF_P
        else -> return
    }
    runCatching { toneGenerator?.startTone(tone, 85) }
}

internal fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard?.setPrimaryClip(ClipData.newPlainText("Phone number", text))
    Toast.makeText(context, "Copied: $text", Toast.LENGTH_SHORT).show()
}

internal fun openWhatsApp(context: Context, rawNumber: String) {
    // BD numbers get 880…; numbers already written internationally keep their own country code.
    val intent = Intent(Intent.ACTION_VIEW, "https://wa.me/${BdOperator.toInternationalDigits(rawNumber)}".toUri()).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}
@Preview(showBackground = true, showSystemUi = true)
@Composable
private fun DialerKeypadNightPreview() {
    BDDialerProTheme(themeMode = ThemeMode.NIGHT) {
        DialerAppScaffold(
            state = DialerUiState(
                activeTab = DialerTab.KEYPAD,
                dialedNumber = "01715",
                detectedOperator = BdOperator.GRAMEENPHONE,
                suggestions = listOf(
                    DialerSuggestion("01715049481", "Its Me", BdOperator.GRAMEENPHONE, SuggestionOrigin.CACHE, trustScore = 98),
                ),
            ),
            settings = DialerSettingsState(rejectSmsTemplates = listOf("I'll call you right back.")),
            stats = CacheStats(cachedCount = 24, blockedCount = 2, pendingQueueCount = 1),
            blockedNumbers = emptySet(),
            actions = NoOpDialerActions(),
        )
    }
}
