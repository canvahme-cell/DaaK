package com.bdlookup.dialer.ui.dialer

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import com.bdlookup.dialer.R
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.CallDirection
import com.bdlookup.dialer.domain.CallLogEntry
import com.bdlookup.dialer.domain.CallerIdentity
import com.bdlookup.dialer.domain.PhoneFormat
import com.bdlookup.dialer.domain.RecentsSections
import com.bdlookup.dialer.domain.SimAccountOption
import com.bdlookup.dialer.domain.TrustLevel
import com.bdlookup.dialer.telecom.CallReminderReceiver
import com.bdlookup.dialer.ui.components.ContactAvatar
import com.bdlookup.dialer.ui.components.LocalClock
import com.bdlookup.dialer.ui.components.StatusDot
import com.bdlookup.dialer.ui.theme.BdCallGreen
import com.bdlookup.dialer.ui.theme.LocalBdPalette
import com.bdlookup.dialer.ui.theme.Spacing
import com.bdlookup.dialer.ui.theme.numberSmall
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

const val HISTORY_TAB_TAG = "history_tab"
const val DETAILS_TAB_TAG = "details_tab"

/** "14 calls • 3 missed • 41m talk" (pure, unit-tested). */
internal fun historySummary(entries: List<CallLogEntry>): String {
    val missed = entries.count { it.direction == CallDirection.MISSED || it.direction == CallDirection.REJECTED }
    val talk = entries.sumOf { it.durationSeconds }
    return buildString {
        append(if (entries.size == 1) "1 call" else "${entries.size} calls")
        if (missed > 0) append(" • $missed missed")
        if (talk > 0) append(" • ${formatDuration(talk)} talk")
    }
}

/**
 * Number sheet, history first: a compact identity header, one row of 4 round actions, a one-line
 * summary, then History | Details tabs. History (the timeline) fills the sheet; Details holds the
 * note, SIM pin, per-SIM calling, lookup, save and block. Opens part-way with the timeline already
 * visible; scrolling the timeline expands it and slims the header.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NumberHistorySheet(
    number: String,
    displayName: String,
    photoUri: String?,
    identity: CallerIdentity?,
    historyEntries: List<CallLogEntry>,
    simAccounts: List<SimAccountOption>,
    savedNote: String,
    isLoadingHistory: Boolean,
    isResolvingIdentity: Boolean,
    isBlocked: Boolean,
    pinnedSlot: Int? = null,
    onPinSim: (slot: Int?) -> Unit = {},
    onDismiss: () -> Unit,
    onCall: (number: String, explicitSimId: String?) -> Unit,
    onSaveNote: (String) -> Unit,
    onIdentify: (String) -> Unit,
    onSaveContact: (number: String, name: String) -> Unit,
    onToggleBlock: (String) -> Unit,
) {
    val palette = LocalBdPalette.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val operator = identity?.operator?.takeIf { it != BdOperator.UNKNOWN } ?: BdOperator.fromNumber(number)
    val opColor = Color(operator.accentHex)
    var tab by rememberSaveable(number) { mutableIntStateOf(0) }
    val listState = rememberLazyListState()
    val slim by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 24 } }
    val summary = remember(historyEntries) { historySummary(historyEntries) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surface,
    ) {
        Column(modifier = Modifier.fillMaxWidth().animateContentSize()) {
            // ---- Compact header ----
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = Spacing.l, end = Spacing.xxs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ContactAvatar(
                    name = displayName,
                    photoUri = photoUri ?: identity?.photoUri,
                    accentColor = opColor,
                    size = if (slim) 36.dp else 48.dp,
                    fontSize = if (slim) 14.sp else 18.sp,
                )
                Column(modifier = Modifier.weight(1f).padding(start = Spacing.s)) {
                    Text(
                        displayName,
                        color = palette.textPrimary,
                        style = if (slim) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "${PhoneFormat.display(number)} • ${operator.code.ifBlank { operator.displayName }}",
                            color = palette.textMuted,
                            style = MaterialTheme.typography.numberSmall,
                            maxLines = 1,
                        )
                        identity?.let {
                            val trust = when (it.trustLevel) {
                                TrustLevel.TRUSTWORTHY -> palette.success
                                TrustLevel.SUSPICIOUS -> palette.warning
                                TrustLevel.HIGH_RISK, TrustLevel.BLOCKED -> palette.danger
                            }
                            StatusDot(trust)
                        }
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Close", tint = palette.textMuted)
                }
            }

            // ---- One row of 4 round actions ----
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.m, vertical = Spacing.s),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                RoundAction(Icons.Filled.Call, "Call", primary = true) {
                    onDismiss()
                    onCall(number, null)
                }
                RoundAction(Icons.AutoMirrored.Filled.Chat, "WhatsApp") { openWhatsAppChat(context, number) }
                Box {
                    var menu by remember { mutableStateOf(false) }
                    RoundAction(Icons.Filled.Alarm, "Remind") { menu = true }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        listOf(15 to "In 15 minutes", 60 to "In 1 hour", 180 to "In 3 hours").forEach { (mins, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = {
                                    menu = false
                                    scheduleReminder(context, number, displayName, mins, label)
                                },
                            )
                        }
                    }
                }
                RoundAction(Icons.Filled.MoreHoriz, "More") { tab = 1 }
            }

            AnimatedVisibility(visible = !slim) {
                Column(modifier = Modifier.padding(horizontal = Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                    Text(summary, color = palette.textMuted, style = MaterialTheme.typography.bodySmall)
                    if (savedNote.isNotBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(onClickLabel = "Edit note") { tab = 1 }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.EditNote, contentDescription = null, tint = palette.primary, modifier = Modifier.size(18.dp))
                            Text(
                                savedNote,
                                color = palette.textPrimary,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 6.dp),
                            )
                        }
                    }
                }
            }

            // ---- History | Details ----
            PrimaryTabRow(
                selectedTabIndex = tab,
                containerColor = palette.surface,
                contentColor = palette.primary,
                indicator = {
                    TabRowDefaults.PrimaryIndicator(
                        modifier = Modifier.tabIndicatorOffset(tab, matchContentSize = true),
                        color = palette.primary,
                    )
                },
                divider = {},
            ) {
                Tab(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    modifier = Modifier.testTag(HISTORY_TAB_TAG),
                    text = { Text("History (${historyEntries.size})", style = MaterialTheme.typography.labelLarge) },
                    unselectedContentColor = palette.textMuted,
                )
                Tab(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    modifier = Modifier.testTag(DETAILS_TAB_TAG),
                    text = { Text("Details", style = MaterialTheme.typography.labelLarge) },
                    unselectedContentColor = palette.textMuted,
                )
            }

            if (tab == 0) {
                HistoryTimeline(historyEntries, isLoadingHistory, listState)
            } else {
                DetailsPane(
                    number = number,
                    displayName = displayName,
                    simAccounts = simAccounts,
                    savedNote = savedNote,
                    isResolvingIdentity = isResolvingIdentity,
                    isBlocked = isBlocked,
                    pinnedSlot = pinnedSlot,
                    onPinSim = onPinSim,
                    onDismiss = onDismiss,
                    onCall = onCall,
                    onSaveNote = onSaveNote,
                    onIdentify = onIdentify,
                    onSaveContact = onSaveContact,
                    onToggleBlock = onToggleBlock,
                )
            }
        }
    }
}

@Composable
private fun RoundAction(icon: ImageVector, label: String, primary: Boolean = false, onClick: () -> Unit) {
    val palette = LocalBdPalette.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(76.dp)
            .clip(RoundedCornerShape(18.dp))
            .semantics(mergeDescendants = true) { role = Role.Button }
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(if (primary) BdCallGreen else palette.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = if (primary) Color.White else palette.primary)
        }
        Text(label, color = palette.textPrimary, style = MaterialTheme.typography.labelMedium, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun HistoryTimeline(
    historyEntries: List<CallLogEntry>,
    isLoadingHistory: Boolean,
    listState: androidx.compose.foundation.lazy.LazyListState,
) {
    val palette = LocalBdPalette.current
    when {
        isLoadingHistory -> Box(modifier = Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = palette.primary)
        }
        historyEntries.isEmpty() -> Text(
            "No calls with this number in your call log.",
            color = palette.textMuted,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(Spacing.l).navigationBarsPadding(),
        )
        else -> {
            val timeFmt = remember { SimpleDateFormat("h:mm a", Locale.getDefault()) }
            val clock = LocalClock.current
            val sections = remember(historyEntries) {
                RecentsSections.sectionize(historyEntries.sortedByDescending { it.timestampMs }, { it.timestampMs }, clock())
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().fillMaxHeight(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = Spacing.l, end = Spacing.l, top = Spacing.xs, bottom = Spacing.xxl),
            ) {
                sections.forEach { (day, entries) ->
                    item(key = "day_$day") {
                        Text(day, color = palette.textMuted, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                    }
                    items(entries, key = { it.id }) { item ->
                        TimelineRow(item = item, isLast = item == entries.last(), timeLabel = timeFmt.format(Date(item.timestampMs)))
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineRow(item: CallLogEntry, isLast: Boolean, timeLabel: String) {
    val palette = LocalBdPalette.current
    val icon = when (item.direction) {
        CallDirection.INCOMING -> Icons.AutoMirrored.Filled.CallReceived
        CallDirection.OUTGOING -> Icons.AutoMirrored.Filled.CallMade
        CallDirection.MISSED, CallDirection.REJECTED, CallDirection.BLOCKED -> Icons.AutoMirrored.Filled.CallMissed
    }
    val color = when (item.direction) {
        CallDirection.INCOMING -> palette.secondary
        CallDirection.OUTGOING -> palette.primary
        CallDirection.MISSED, CallDirection.REJECTED, CallDirection.BLOCKED -> palette.danger
    }
    val dirLabel = when (item.direction) {
        CallDirection.INCOMING -> "Incoming"
        CallDirection.OUTGOING -> "Outgoing"
        CallDirection.MISSED -> "Missed"
        CallDirection.REJECTED -> "Declined"
        CallDirection.BLOCKED -> "Blocked"
    }
    Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(36.dp).fillMaxHeight()) {
            Box(
                modifier = Modifier.size(32.dp).clip(CircleShape).background(color.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
            }
            if (!isLast) Box(modifier = Modifier.width(2.dp).weight(1f).background(palette.surfaceVariant))
        }
        Row(modifier = Modifier.weight(1f).padding(start = 10.dp, bottom = 12.dp), verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(dirLabel, color = palette.textPrimary, style = MaterialTheme.typography.titleSmall)
                Text(
                    buildString {
                        append(timeLabel)
                        item.simSlotLabel?.takeIf { it.isNotBlank() }?.let { append(" • ").append(it) }
                    },
                    color = palette.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                text = if (item.durationSeconds > 0) formatDuration(item.durationSeconds) else "—",
                color = palette.textMuted,
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            )
        }
    }
}

@Composable
private fun DetailsPane(
    number: String,
    displayName: String,
    simAccounts: List<SimAccountOption>,
    savedNote: String,
    isResolvingIdentity: Boolean,
    isBlocked: Boolean,
    pinnedSlot: Int?,
    onPinSim: (slot: Int?) -> Unit,
    onDismiss: () -> Unit,
    onCall: (number: String, explicitSimId: String?) -> Unit,
    onSaveNote: (String) -> Unit,
    onIdentify: (String) -> Unit,
    onSaveContact: (number: String, name: String) -> Unit,
    onToggleBlock: (String) -> Unit,
) {
    val palette = LocalBdPalette.current
    val context = LocalContext.current
    // Keyed on the number only: a background refresh of savedNote never wipes an in-progress edit.
    var noteDraft by remember(number) { mutableStateOf(savedNote) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.l, vertical = Spacing.s)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        OutlinedTextField(
            value = noteDraft,
            onValueChange = { noteDraft = it },
            label = { Text("Private note") },
            leadingIcon = { Icon(Icons.Filled.EditNote, contentDescription = null, tint = palette.primary) },
            minLines = 2,
            maxLines = 5,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        if (noteDraft != savedNote) {
            Button(onClick = { onSaveNote(noteDraft) }, modifier = Modifier.align(Alignment.End)) { Text("Save note") }
        }

        if (simAccounts.size > 1) {
            Text("Always call this number from", color = palette.textMuted, style = MaterialTheme.typography.labelLarge)
            SegmentedChoice(
                options = listOf<Int?>(null) + simAccounts.map { it.slotIndex },
                selected = pinnedSlot,
                label = { slot -> if (slot == null) "Auto" else "SIM $slot" },
                onSelect = onPinSim,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                simAccounts.forEach { sim ->
                    DetailButton(Icons.Filled.SimCard, "Call with ${sim.shortLabel}") {
                        onDismiss()
                        onCall(number, sim.id)
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            DetailButton(Icons.Filled.Sms, "Message") { openSmsApp(context, number) }
            DetailButton(Icons.Filled.PersonAdd, "Save contact") {
                onDismiss()
                onSaveContact(number, if (displayName == number) "" else displayName)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            OutlinedButton(onClick = { onIdentify(number) }, enabled = !isResolvingIdentity, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                if (isResolvingIdentity) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Text("  Look up ID")
            }
            OutlinedButton(onClick = { onToggleBlock(number) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Icon(Icons.Filled.Block, contentDescription = null, tint = palette.danger, modifier = Modifier.size(18.dp))
                Text(if (isBlocked) "  Unblock" else "  Block", color = palette.danger)
            }
        }
    }
}

@Composable
private fun RowScope.DetailButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val palette = LocalBdPalette.current
    Row(
        modifier = Modifier
            .weight(1f)
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(palette.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(horizontal = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = palette.primary, modifier = Modifier.size(18.dp))
        Text(label, color = palette.textPrimary, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp))
    }
}

private fun scheduleReminder(context: Context, number: String, name: String, minutes: Int, label: String) {
    CallReminderReceiver.scheduleReminder(context, number, name, minutes)
    val notificationsOn = NotificationManagerCompat.from(context).areNotificationsEnabled()
    val msg = if (notificationsOn) {
        "Reminder set: ${label.lowercase()}"
    } else {
        "Reminder set, but notifications are off for ${context.getString(R.string.app_name)}. Turn them on to see it."
    }
    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
}

private fun formatDuration(totalSeconds: Long): String {
    if (totalSeconds <= 0) return "0s"
    val hrs = totalSeconds / 3600
    val mins = (totalSeconds % 3600) / 60
    val secs = totalSeconds % 60
    return when {
        hrs > 0 -> "${hrs}h ${mins}m"
        mins > 0 -> "${mins}m ${secs}s"
        else -> "${secs}s"
    }
}

private fun openWhatsAppChat(context: Context, rawNumber: String) {
    // BD numbers get 880…; numbers already written internationally keep their own country code.
    val intent = Intent(Intent.ACTION_VIEW, "https://wa.me/${BdOperator.toInternationalDigits(rawNumber)}".toUri())
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

private fun openSmsApp(context: Context, rawNumber: String) {
    val intent = Intent(Intent.ACTION_SENDTO, "smsto:$rawNumber".toUri())
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
