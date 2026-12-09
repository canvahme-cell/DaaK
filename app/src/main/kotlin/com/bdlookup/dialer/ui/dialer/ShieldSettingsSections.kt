package com.bdlookup.dialer.ui.dialer

import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.OutgoingSimPolicy
import com.bdlookup.dialer.domain.SpamAction
import com.bdlookup.dialer.domain.SpeedDialEntry
import com.bdlookup.dialer.ui.theme.LocalBdPalette

@Composable
fun DualSimPolicyCard(
    outgoingSimPolicy: OutgoingSimPolicy,
    onSetPolicy: (OutgoingSimPolicy) -> Unit,
    operatorRoutingEnabled: Boolean,
    onToggleOperatorRouting: (Boolean) -> Unit,
) {
    val palette = LocalBdPalette.current
    Surface(
        color = palette.surface,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier
            .fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.SimCard, contentDescription = null, tint = palette.primary, modifier = Modifier.size(15.dp))
                Text("Dual-SIM smart routing", color = palette.textPrimary, style = MaterialTheme.typography.titleMedium)
            }
            Text(outgoingSimPolicy.description, color = palette.textMuted, style = MaterialTheme.typography.bodySmall)

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutgoingSimPolicy.entries.chunked(2).forEach { pair ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { policy ->
                            val selected = outgoingSimPolicy == policy
                            Surface(
                                color = if (selected) palette.primary else palette.surfaceVariant,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { onSetPolicy(policy) },
                            ) {
                                Box(modifier = Modifier.padding(vertical = 9.dp, horizontal = 6.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        text = policy.label,
                                        color = if (selected) palette.onPrimary else palette.textPrimary,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Operator-smart routing only applies to the Smart policy (never overrides Always SIM 1/2).
            val smart = outgoingSimPolicy == OutgoingSimPolicy.SMART_LAST_SIM
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Operator-smart routing",
                        color = if (smart) palette.textPrimary else palette.textMuted,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        if (smart) {
                            "Calls a GP number from your GP SIM, Robi from Robi, etc. (on-net is usually cheaper). " +
                                "A SIM you pin for a number always wins. Uses the number's real network when known (MNP)."
                        } else {
                            "Only used with the Smart (Last SIM) policy."
                        },
                        color = palette.textMuted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = operatorRoutingEnabled, enabled = smart, onCheckedChange = onToggleOperatorRouting)
            }
        }
    }
}

@Composable
fun SpamRulesCard(
    spamAction: SpamAction,
    onSetSpamAction: (SpamAction) -> Unit,
    blockUnknownPrivate: Boolean,
    blockedPrefixes: List<String>,
    onToggleBlockUnknownPrivate: (Boolean) -> Unit,
    onAddPrefix: (String) -> Unit,
    onRemovePrefix: (String) -> Unit,
) {
    val palette = LocalBdPalette.current
    var newPrefix by remember { mutableStateOf("") }

    Surface(
        color = palette.surface,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier
            .fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Spam & prefix blocker", color = palette.textPrimary, style = MaterialTheme.typography.titleMedium)

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Spam calls", color = palette.textPrimary, style = MaterialTheme.typography.titleSmall)
                Text(
                    when (spamAction) {
                        SpamAction.OFF -> "Spam callers ring normally (still labelled)."
                        SpamAction.SILENCE -> "Spam callers don't ring, but still appear and are logged."
                        SpamAction.REJECT -> "Spam callers are rejected automatically."
                    } + " Saved contacts are never affected.",
                    color = palette.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
                SegmentedChoice(
                    options = SpamAction.entries,
                    selected = spamAction,
                    label = { it.label },
                    onSelect = onSetSpamAction,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Block Private / Unknown Calls", color = palette.textPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text("Reject calls hiding their caller number", color = palette.textMuted, style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = blockUnknownPrivate, onCheckedChange = onToggleBlockUnknownPrivate)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = newPrefix,
                    onValueChange = { newPrefix = it },
                    placeholder = { Text("Block prefix, min 4 digits (e.g. 0961)", style = MaterialTheme.typography.bodySmall) },
                    supportingText = { Text("Saved contacts are never blocked by prefix rules", style = MaterialTheme.typography.bodySmall) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                )
                Button(
                    onClick = {
                        onAddPrefix(newPrefix)
                        newPrefix = ""
                    },
                    enabled = BdOperator.normalizePrefix(newPrefix) != null,
                    colors = ButtonDefaults.buttonColors(containerColor = palette.danger, contentColor = Color.White),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = "Add Prefix", modifier = Modifier.size(16.dp))
                }
            }

            if (blockedPrefixes.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(blockedPrefixes) { prefix ->
                        Surface(
                            color = palette.danger.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.border(1.dp, palette.danger.copy(alpha = 0.35f), RoundedCornerShape(999.dp)),
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 10.dp, end = 0.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text("$prefix*", color = palette.danger, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
                                IconButton(
                                    onClick = { onRemovePrefix(prefix) },
                                    // 40dp touch target (the 14dp icon alone was too small to hit reliably).
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Icon(Icons.Filled.Close, contentDescription = "Remove prefix $prefix", tint = palette.danger, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SpeedDialManagerCard(
    speedDials: Map<String, SpeedDialEntry>,
    onEditDigit: (String) -> Unit,
) {
    val palette = LocalBdPalette.current
    Surface(
        color = palette.surface,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier
            .fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.Speed, contentDescription = null, tint = palette.primary, modifier = Modifier.size(15.dp))
                Text("Speed dial (long-press 1–9)", color = palette.textPrimary, style = MaterialTheme.typography.titleMedium)
            }
            Text("Long-press any key on Keypad to quick-call or assign.", color = palette.textMuted, style = MaterialTheme.typography.bodySmall)

            listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9")).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { digit ->
                        val entry = speedDials[digit]
                        Surface(
                            color = if (entry != null) palette.primary.copy(alpha = 0.12f) else palette.surfaceVariant,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .border(
                                    1.dp,
                                    if (entry != null) palette.primary.copy(alpha = 0.45f) else palette.border,
                                    RoundedCornerShape(12.dp),
                                )
                                .clickable { onEditDigit(digit) },
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(digit, color = palette.primary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Black)
                                Text(
                                    text = entry?.displayName ?: "Assign",
                                    color = if (entry != null) palette.textPrimary else palette.textMuted,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun RejectSmsTemplatesCard(
    templates: List<String>,
    onAddTemplate: (String) -> Unit,
    onRemoveTemplate: (String) -> Unit,
) {
    val palette = LocalBdPalette.current
    var newTemplate by remember { mutableStateOf("") }

    Surface(
        color = palette.surface,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier
            .fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Quick reply messages", color = palette.textPrimary, style = MaterialTheme.typography.titleMedium)

            templates.forEach { msg ->
                Surface(
                    color = palette.surfaceVariant,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(msg, color = palette.textPrimary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        if (templates.size > 1) {
                            IconButton(onClick = { onRemoveTemplate(msg) }, modifier = Modifier.size(40.dp)) {
                                Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete", tint = palette.danger, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = newTemplate,
                    onValueChange = { newTemplate = it },
                    placeholder = { Text("Add Bangla/English reply...", style = MaterialTheme.typography.bodySmall) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                )
                Button(
                    onClick = {
                        onAddTemplate(newTemplate)
                        newTemplate = ""
                    },
                    enabled = newTemplate.isNotBlank(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = "Add", modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
fun BackupRestoreCard(
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
) {
    val palette = LocalBdPalette.current
    Surface(
        color = palette.surface,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier
            .fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Shield backup & restore", color = palette.textPrimary, style = MaterialTheme.typography.titleMedium)
            Text(
                "Export or restore custom tags, blocked numbers, prefix rules, speed dials, call notes & SMS templates. " +
                    "Add a password to encrypt the file (AES-256-GCM). Without one, anyone with the file can read your call notes.",
                color = palette.textMuted,
                style = MaterialTheme.typography.bodySmall,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onExportBackup,
                    colors = ButtonDefaults.buttonColors(containerColor = palette.primary, contentColor = palette.onPrimary),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Export", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onImportBackup,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Restore", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
