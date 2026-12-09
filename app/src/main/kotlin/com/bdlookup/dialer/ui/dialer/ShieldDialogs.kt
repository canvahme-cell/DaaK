package com.bdlookup.dialer.ui.dialer

import androidx.compose.ui.res.stringResource
import com.bdlookup.dialer.R
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bdlookup.dialer.data.backup.ShieldBackupCodec
import androidx.core.app.NotificationManagerCompat
import com.bdlookup.dialer.telecom.ForegroundAppDetector
import com.bdlookup.dialer.ui.theme.LocalBdPalette

/** Optional password for the Shield backup export. Empty = unencrypted (with a warning). */
@Composable
fun ExportBackupDialog(
    onDismiss: () -> Unit,
    onExport: (password: String?) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val tooShort = password.isNotEmpty() && password.length < ShieldBackupCodec.MIN_PASSWORD_CHARS
    val mismatch = password.isNotEmpty() && confirm != password

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export Shield Backup", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Set a password to encrypt the file (recommended). Leave it empty to export unencrypted " +
                        "— then anyone who gets the file can read your call notes.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password (optional)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    isError = tooShort,
                    supportingText = { if (tooShort) Text("At least ${ShieldBackupCodec.MIN_PASSWORD_CHARS} characters") },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (password.isNotEmpty()) {
                    OutlinedTextField(
                        value = confirm,
                        onValueChange = { confirm = it },
                        label = { Text("Confirm password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        isError = mismatch && confirm.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("There is no way to recover a forgotten password.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !tooShort && !mismatch,
                onClick = { onExport(password.ifEmpty { null }) },
            ) { Text(if (password.isEmpty()) "Export unencrypted" else "Export encrypted") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun BackupPasswordDialog(
    prompt: BackupPasswordPrompt,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Encrypted Backup", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Enter the password used when this backup was exported.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    isError = prompt.wrongPasswordAttempt,
                    supportingText = { if (prompt.wrongPasswordAttempt) Text("Wrong password, or the file is damaged") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(enabled = password.isNotEmpty(), onClick = { onSubmit(password) }) { Text("Restore") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Disclosure shown before background pre-sync is enabled (it sends call-log numbers off the device). */
@Composable
fun PreSyncConsentDialog(
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
) {
    val appName = stringResource(R.string.app_name)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pre-identify unknown callers?", fontWeight = FontWeight.Bold) },
        text = {
            Text(
                "When enabled, $appName sends up to 6 recent phone numbers from your call log that are " +
                    "NOT in your contacts to the online caller-lookup service, so their names are ready before " +
                    "they call again.\n\n" +
                    "• Only the phone number is sent — never your contacts, notes or call times.\n" +
                    "• Saved contacts are never sent.\n" +
                    "• You can turn this off at any time in Shield & Settings.",
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = { Button(onClick = onAccept) { Text("I agree, enable") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Not now") } },
    )
}

/**
 * Manufacturer-specific setup that Android itself can't grant: autostart, background pop-ups,
 * full-screen call screen (Android 14+), battery optimisation. Each button opens the closest
 * settings page; vendor screens are best-effort and fall back to the app's details page.
 */
@Composable
fun SetupHealthCard(fullScreenIntentBlocked: Boolean, modifier: Modifier = Modifier) {
    val appName = stringResource(R.string.app_name)
    val palette = LocalBdPalette.current
    val context = LocalContext.current
    val maker = Build.MANUFACTURER.lowercase()
    // Re-evaluated whenever the screen resumes (fullScreenIntentBlocked is refreshed on resume).
    val canFsi = !fullScreenIntentBlocked
    val hasUsageAccess = remember(fullScreenIntentBlocked) { ForegroundAppDetector.hasUsageAccess(context) }
    val ignoringBattery = remember(fullScreenIntentBlocked) {
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
    }
    val notificationsOn = remember(fullScreenIntentBlocked) {
        NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
    val checks = listOf(canFsi, ignoringBattery, notificationsOn)
    val score = checks.count { it }
    val vendorTip = when {
        maker.contains("xiaomi") || maker.contains("redmi") || maker.contains("poco") ->
            "Xiaomi / Redmi / POCO: enable Autostart, and in Other permissions allow \"Display pop-up windows while running in background\" and \"Show on Lock screen\"."
        maker.contains("vivo") || maker.contains("iqoo") ->
            "Vivo / iQOO: allow Autostart and \"Display pop-up windows\" / \"Background pop-ups\" in i Manager → App manager."
        maker.contains("oppo") || maker.contains("realme") || maker.contains("oneplus") ->
            "OPPO / realme / OnePlus: allow Auto launch, and \"Display over other apps\" / floating windows for $appName."
        maker.contains("samsung") ->
            "Samsung: put $appName under \"Never sleeping apps\" (Battery → Background usage limits)."
        maker.contains("huawei") || maker.contains("honor") ->
            "Huawei / Honor: set App launch to \"Manage manually\" and allow all three toggles."
        else -> "Most phones work out of the box. If calls don't show the full screen, check the items below."
    }

    Surface(
        color = palette.surface,
        shape = RoundedCornerShape(20.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Phone-specific tips",
                color = palette.textPrimary,
                style = MaterialTheme.typography.titleMedium,
            )
            if (!notificationsOn) {
                Text("⚠ Notifications are off: incoming calls can't show a popup.", color = palette.danger, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                OutlinedButton(onClick = { openAppDetails(context) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Turn on notifications", style = MaterialTheme.typography.bodySmall)
                }
            }
            Text(vendorTip, color = palette.textMuted, style = MaterialTheme.typography.bodySmall)
            if (!canFsi) {
                Text("⚠ Full-screen incoming call screen is blocked by Android.", color = palette.danger, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                OutlinedButton(onClick = { openFullScreenIntentSettings(context) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Allow full-screen call screen", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (!hasUsageAccess) {
                Text(
                    "Optional (Smart mode only): allow Usage access so incoming calls open full screen on the Home screen. " +
                        "Not needed for Popup or Full Screen mode.",
                    color = palette.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = { openUsageAccessSettings(context) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Allow usage access", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (!ignoringBattery) {
                OutlinedButton(onClick = { openBatterySettings(context) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Battery: don't restrict $appName", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (maker.contains("xiaomi") || maker.contains("redmi") || maker.contains("poco") ||
                maker.contains("vivo") || maker.contains("iqoo") || maker.contains("oppo") ||
                maker.contains("realme") || maker.contains("huawei") || maker.contains("honor")
            ) {
                OutlinedButton(onClick = { openVendorAutostart(context, maker) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Open Autostart / background settings", style = MaterialTheme.typography.bodySmall)
                }
            }
            OutlinedButton(onClick = { openAppDetails(context) }, modifier = Modifier.fillMaxWidth()) {
                Text("App info & permissions", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun Context.startSafely(intent: Intent): Boolean = try {
    startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

internal fun openAppDetails(context: Context) {
    context.startSafely(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
}

fun openFullScreenIntentSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val intent = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.fromParts("package", context.packageName, null))
        if (context.startSafely(intent)) return
    }
    openAppDetails(context)
}

internal fun openUsageAccessSettings(context: Context) {
    val perApp = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.fromParts("package", context.packageName, null))
    if (!context.startSafely(perApp) && !context.startSafely(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))) {
        openAppDetails(context)
    }
}

internal fun openBatterySettings(context: Context) {
    if (!context.startSafely(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) openAppDetails(context)
}

internal fun openVendorAutostart(context: Context, maker: String) {
    val candidates = when {
        maker.contains("xiaomi") || maker.contains("redmi") || maker.contains("poco") -> listOf(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity"),
        )
        maker.contains("vivo") || maker.contains("iqoo") -> listOf(
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
        )
        maker.contains("oppo") || maker.contains("realme") -> listOf(
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
        )
        maker.contains("huawei") || maker.contains("honor") -> listOf(
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        )
        else -> emptyList()
    }
    for (component in candidates) {
        if (context.startSafely(Intent().setComponent(component))) return
    }
    openAppDetails(context)
}

/** Compact, dismissible keypad banner shown while Android blocks the full-screen call screen. */
@Composable
fun FullScreenIntentWarning(onFix: () -> Unit, onDismiss: () -> Unit) {
    val appName = stringResource(R.string.app_name)
    val palette = LocalBdPalette.current
    Surface(
        color = palette.warning.copy(alpha = 0.12f),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .border(1.dp, palette.warning.copy(alpha = 0.4f), RoundedCornerShape(14.dp)),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text("Calls can't appear on your lock screen", color = palette.textPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "Android is blocking the full-screen incoming call screen for $appName.",
                color = palette.textMuted,
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onFix) { Text("Fix now") }
                TextButton(onClick = onDismiss) { Text("Later") }
            }
        }
    }
}
