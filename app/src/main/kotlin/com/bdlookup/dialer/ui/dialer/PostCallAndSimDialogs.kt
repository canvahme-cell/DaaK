package com.bdlookup.dialer.ui.dialer

import androidx.core.net.toUri
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.CallSummaryEvent
import com.bdlookup.dialer.domain.ContactEntry
import com.bdlookup.dialer.domain.SimAccountOption
import com.bdlookup.dialer.domain.SimPickerRequest
import com.bdlookup.dialer.domain.SpeedDialEntry
import com.bdlookup.dialer.ui.components.ContactAvatar
import com.bdlookup.dialer.ui.theme.LocalBdPalette

@Composable
fun SimPickerDialog(
    request: SimPickerRequest,
    simAccounts: List<SimAccountOption>,
    onSelectSim: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalBdPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        title = {
            Column {
                Text("Select Calling SIM", color = palette.textPrimary, fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "${request.displayName} (${request.number})",
                    color = palette.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                simAccounts.forEach { sim ->
                    val isSuggested = request.suggestedSimId == sim.id
                    Surface(
                        color = if (isSuggested) palette.primary.copy(alpha = 0.14f) else palette.surfaceVariant,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                1.dp,
                                if (isSuggested) palette.primary else palette.border,
                                RoundedCornerShape(14.dp),
                            )
                            .clickable { onSelectSim(sim.id) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(palette.primary.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Filled.SimCard, contentDescription = null, tint = palette.primary, modifier = Modifier.size(18.dp))
                                }
                                Column {
                                    Text(sim.shortLabel, color = palette.textPrimary, fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleSmall)
                                    sim.carrierName?.let { Text(it, color = palette.textMuted, style = MaterialTheme.typography.bodySmall) }
                                }
                            }
                            if (isSuggested) {
                                Surface(
                                    color = palette.primary.copy(alpha = 0.2f),
                                    shape = RoundedCornerShape(8.dp),
                                ) {
                                    Text(
                                        text = "LAST SIM",
                                        color = palette.primary,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Black,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostCallSummarySheet(
    summary: CallSummaryEvent,
    savedNote: String,
    isBlocked: Boolean,
    onDismiss: () -> Unit,
    onSaveNote: (String) -> Unit,
    onCallBack: (String) -> Unit,
    onSaveContact: (number: String, name: String) -> Unit,
    onTagNumber: (number: String, name: String) -> Unit,
    onToggleBlock: (String) -> Unit,
) {
    val palette = LocalBdPalette.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val opColor = Color(summary.operator.accentHex)
    var noteText by remember(summary.number, savedNote) { mutableStateOf(savedNote) }

    val statusText = when {
        summary.wasMissedOrRejected -> "Missed / Declined Call"
        summary.durationSeconds > 0 -> {
            val mins = summary.durationSeconds / 60
            val secs = summary.durationSeconds % 60
            val durStr = if (mins > 0) "${mins}m ${secs}s" else "${secs}s"
            if (summary.wasIncoming) "Incoming • $durStr" else "Outgoing • $durStr"
        }
        else -> if (summary.wasIncoming) "Incoming Call Ended" else "Call Ended"
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    ContactAvatar(
                        name = summary.displayName,
                        photoUri = summary.photoUri,
                        accentColor = opColor,
                        size = 48.dp,
                        fontSize = 18.sp,
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "POST-CALL SUMMARY",
                            color = palette.primary,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 1.sp,
                        )
                        Text(
                            text = summary.displayName,
                            color = palette.textPrimary,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Black,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = buildString {
                                append("${summary.number} • $statusText")
                                if (!summary.simLabel.isNullOrBlank()) append(" • ${summary.simLabel}")
                            },
                            color = palette.textMuted,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Close", tint = palette.textMuted)
                }
            }

            // Quick Post-Call Note
            OutlinedTextField(
                value = noteText,
                onValueChange = { noteText = it },
                label = { Text("Quick Call Note") },
                leadingIcon = { Icon(Icons.Filled.EditNote, contentDescription = null, tint = palette.primary) },
                trailingIcon = {
                    if (noteText != savedNote) {
                        TextButton(onClick = { onSaveNote(noteText) }) {
                            Text("Save", fontWeight = FontWeight.Bold)
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        if (noteText != savedNote) onSaveNote(noteText)
                        onDismiss()
                        onCallBack(summary.number)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.success, contentColor = Color.White),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.Call, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("  Call Back", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onSaveContact(summary.number, if (summary.displayName == summary.number) "" else summary.displayName)
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(15.dp))
                    Text("  Save", style = MaterialTheme.typography.bodySmall)
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val intent = android.content.Intent(
                            android.content.Intent.ACTION_VIEW,
                            "https://wa.me/${BdOperator.toInternationalDigits(summary.number)}".toUri(),
                        ).apply { addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK) }
                        runCatching { context.startActivity(intent) }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, tint = palette.success, modifier = Modifier.size(15.dp))
                    Text("  WhatsApp", style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onTagNumber(summary.number, if (summary.displayName == summary.number) "" else summary.displayName)
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                    Text("  Tag/Spam", style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(
                    onClick = { onToggleBlock(summary.number) },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.Block, contentDescription = null, tint = palette.danger, modifier = Modifier.size(15.dp))
                    Text(if (isBlocked) " Unblock" else " Block", color = palette.danger, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
fun SpeedDialAssignDialog(
    digit: String,
    contacts: List<ContactEntry>,
    existing: SpeedDialEntry?,
    onAssign: (number: String, name: String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalBdPalette.current
    var customNumber by remember(existing) { mutableStateOf(existing?.number.orEmpty()) }
    var customName by remember(existing) { mutableStateOf(existing?.displayName.orEmpty()) }
    var filter by remember { mutableStateOf("") }

    val matchingContacts = remember(contacts, filter) {
        if (filter.isBlank()) contacts.take(12)
        else contacts.filter {
            it.name.contains(filter, ignoreCase = true) ||
                it.primaryNumber.contains(filter)
        }.take(12)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Speed, contentDescription = null, tint = palette.primary)
                Text("Speed Dial Key $digit", color = palette.textPrimary, fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleMedium)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = customNumber,
                    onValueChange = { customNumber = it },
                    label = { Text("Phone Number") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = customName,
                    onValueChange = { customName = it },
                    label = { Text("Label / Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (contacts.isNotEmpty()) {
                    HorizontalDivider(color = palette.border)
                    OutlinedTextField(
                        value = filter,
                        onValueChange = { filter = it },
                        placeholder = { Text("Pick from contacts...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 160.dp)) {
                        items(matchingContacts, key = { it.id }) { contact ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        customNumber = contact.primaryNumber
                                        customName = contact.name
                                    }
                                    .padding(vertical = 6.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(contact.name, color = palette.textPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(contact.primaryNumber, color = palette.textMuted, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                // Only plausible phone numbers can be assigned (no "hello" speed dials).
                enabled = BdOperator.isPlausiblePhoneNumber(customNumber),
                onClick = { onAssign(customNumber.trim(), customName.trim().ifBlank { customNumber.trim() }) },
            ) { Text("Assign") }
        },
        dismissButton = {
            Row {
                if (existing != null) {
                    IconButton(onClick = onClear) {
                        Icon(Icons.Filled.DeleteOutline, contentDescription = "Remove", tint = palette.danger)
                    }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
