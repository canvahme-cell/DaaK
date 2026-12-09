package com.bdlookup.dialer.ui.dialer

import androidx.compose.foundation.border
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.testTag
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import com.bdlookup.dialer.ui.theme.BdCallGreen
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhoneCallback
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.CallLogEntry
import com.bdlookup.dialer.domain.ContactEntry
import com.bdlookup.dialer.domain.QuietHoursConfig
import com.bdlookup.dialer.domain.QuietHoursPolicy
import com.bdlookup.dialer.domain.UnreturnedCall
import com.bdlookup.dialer.domain.UnreturnedCalls
import com.bdlookup.dialer.ui.components.ContactAvatar
import com.bdlookup.dialer.ui.components.LocalClock
import com.bdlookup.dialer.ui.theme.LocalBdPalette

/** Small single-choice segmented row (≥48dp targets, TalkBack announces selection). */
@Composable
fun <T> SegmentedChoice(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
) {
    val palette = LocalBdPalette.current
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { option ->
            val isSelected = option == selected
            Surface(
                color = if (isSelected) palette.primary else palette.surfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .semantics {
                        role = Role.RadioButton
                        this.selected = isSelected
                    }
                    .clickable { onSelect(option) },
            ) {
                Box(modifier = Modifier.padding(vertical = 13.dp, horizontal = 6.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = label(option),
                        color = if (isSelected) palette.onPrimary else palette.textPrimary,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Keypad / Contacts: starred contacts as big tappable avatars. Tap = [onCall] (Smart SIM routing applies). */
@Composable
fun FavoritesCarousel(
    favorites: List<ContactEntry>,
    onCall: (number: String, name: String) -> Unit,
    title: String = "Favorites",
    onClickLabel: String = "Call",
) {
    val palette = LocalBdPalette.current
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Text(title, color = palette.textMuted, style = MaterialTheme.typography.titleSmall)
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
        ) {
            items(favorites, key = { it.id }) { contact ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .width(76.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(onClickLabel = "$onClickLabel ${contact.name}") { onCall(contact.primaryNumber, contact.name) }
                        .padding(vertical = 4.dp)
                        .semantics(mergeDescendants = true) { role = Role.Button },
                ) {
                    ContactAvatar(
                        name = contact.name,
                        photoUri = contact.photoUri,
                        accentColor = Color(contact.operator.accentHex),
                        size = 64.dp,
                        fontSize = 22.sp,
                    )
                    Text(
                        text = contact.name.substringBefore(' '),
                        color = palette.textPrimary,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
    }
}

const val CALL_BACK_STRIP_TAG = "call_back_strip"

/**
 * Recents: lightweight "Needs call back" strip. Collapsed it is one 56dp line (count + avatar
 * stack); expanded it lists one compact row per caller with Done / Call back, plus
 * "Mark all handled" (the caller shows an Undo bar). Avatars never call directly: tapping the
 * strip only expands it, so a scroll can't trigger an accidental call.
 */
@Composable
fun NeedsCallBackLane(
    items: List<UnreturnedCall>,
    nameFor: (CallLogEntry) -> String,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onCall: (entry: CallLogEntry, name: String) -> Unit,
    onDone: (number: String) -> Unit,
    onDoneAll: () -> Unit,
) {
    val palette = LocalBdPalette.current
    val clock = LocalClock.current
    val now = remember(items) { clock() }
    val count = items.size
    val summary = if (count == 1) "1 to call back" else "$count to call back"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(palette.surface)
            .testTag(CALL_BACK_STRIP_TAG)
            .animateContentSize(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    contentDescription = "$count missed " + (if (count == 1) "call needs" else "calls need") + " a call back"
                    stateDescription = if (expanded) "Expanded" else "Collapsed"
                }
                .clickable(onClickLabel = if (expanded) "Collapse" else "Expand", onClick = onToggleExpanded)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(palette.warning))
            Text(
                summary,
                color = palette.textPrimary,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 10.dp),
            )
            if (!expanded) {
                // Overlapping avatar stack (up to 4).
                Box {
                    items.take(4).forEachIndexed { index, item ->
                        ContactAvatar(
                            name = nameFor(item.latestMissed),
                            photoUri = item.latestMissed.photoUri,
                            accentColor = palette.danger,
                            size = 28.dp,
                            fontSize = 11.sp,
                            borderWidth = 2.dp,
                            modifier = Modifier.padding(start = (index * 18).dp),
                        )
                    }
                }
            }
            Icon(
                imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = null,
                tint = palette.textMuted,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        if (expanded) {
            items.forEach { item ->
                val entry = item.latestMissed
                val name = nameFor(entry)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ContactAvatar(name = name, photoUri = entry.photoUri, accentColor = palette.danger, size = 36.dp)
                    Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(name, color = palette.textPrimary, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            buildString {
                                if (item.missedCount > 1) append("${item.missedCount}\u00d7 \u2022 ")
                                append(UnreturnedCalls.ageLabel(entry.timestampMs, now)).append(" ago")
                            },
                            color = palette.textMuted,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                        )
                    }
                    IconButton(onClick = { onDone(entry.number) }) {
                        Icon(Icons.Filled.Check, contentDescription = "Mark $name as handled", tint = palette.textMuted)
                    }
                    IconButton(onClick = { onCall(entry, name) }) {
                        Icon(Icons.Filled.Call, contentDescription = "Call back $name", tint = palette.success)
                    }
                }
            }
            TextButton(
                onClick = onDoneAll,
                modifier = Modifier.align(Alignment.End).padding(end = 8.dp, bottom = 4.dp),
            ) { Text("Mark all handled") }
        }
    }
}

/** Shield: Quiet Hours schedule, VIPs who always ring, repeat-caller breakthrough. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuietHoursCard(
    config: QuietHoursConfig,
    onToggle: (Boolean) -> Unit,
    onSetWindow: (startMinute: Int, endMinute: Int) -> Unit,
    onToggleRepeat: (Boolean) -> Unit,
    onAddVip: (String) -> Unit,
    onRemoveVip: (String) -> Unit,
) {
    val palette = LocalBdPalette.current
    var editing by rememberSaveable { mutableStateOf<String?>(null) } // "start" | "end"
    var vipDraft by rememberSaveable { mutableStateOf("") }

    editing?.let { which ->
        val initial = if (which == "start") config.startMinute else config.endMinute
        val pickerState = rememberTimePickerState(initialHour = initial / 60, initialMinute = initial % 60, is24Hour = false)
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(if (which == "start") "Quiet Hours start" else "Quiet Hours end") },
            text = { TimePicker(state = pickerState) },
            confirmButton = {
                Button(onClick = {
                    val minute = pickerState.hour * 60 + pickerState.minute
                    if (which == "start") onSetWindow(minute, config.endMinute) else onSetWindow(config.startMinute, minute)
                    editing = null
                }) { Text("Set") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } },
        )
    }

    Surface(
        color = palette.surface,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Bedtime, contentDescription = null, tint = palette.primary, modifier = Modifier.size(18.dp))
                Column(modifier = Modifier.weight(1f).padding(start = 8.dp)) {
                    Text("Quiet Hours & VIP", color = palette.textPrimary, style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Calls still appear during Quiet Hours, they just don't ring. VIPs always ring.",
                        color = palette.textMuted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = config.enabled, onCheckedChange = onToggle)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { editing = "start" }, modifier = Modifier.weight(1f)) {
                    Text("From ${QuietHoursPolicy.formatMinute(config.startMinute)}")
                }
                OutlinedButton(onClick = { editing = "end" }, modifier = Modifier.weight(1f)) {
                    Text("To ${QuietHoursPolicy.formatMinute(config.endMinute)}")
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Repeat callers ring through", color = palette.textPrimary, style = MaterialTheme.typography.bodyMedium)
                    Text("Same number again within 3 minutes (likely urgent)", color = palette.textMuted, style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = config.repeatCallerBreakthrough, onCheckedChange = onToggleRepeat)
            }

            Text("VIP numbers (${config.vipNumbers.size})", color = palette.textMuted, style = MaterialTheme.typography.labelMedium)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = vipDraft,
                    onValueChange = { vipDraft = it },
                    placeholder = { Text("Add number, e.g. 017…") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                )
                Button(
                    onClick = {
                        onAddVip(vipDraft)
                        if (BdOperator.isPlausiblePhoneNumber(vipDraft)) vipDraft = ""
                    },
                    enabled = vipDraft.isNotBlank(),
                ) { Text("Add") }
            }
            config.vipNumbers.sorted().forEach { key ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(key, color = palette.textPrimary, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    IconButton(onClick = { onRemoveVip(key) }) {
                        Icon(Icons.Filled.Close, contentDescription = "Remove VIP $key", tint = palette.danger)
                    }
                }
            }
        }
    }
}
