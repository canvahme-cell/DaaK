package com.bdlookup.dialer

import com.bdlookup.dialer.R
import androidx.core.net.toUri
import android.Manifest
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.app.NotificationManagerCompat
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.bdlookup.dialer.data.local.DeviceDataObserver
import com.bdlookup.dialer.telecom.CallManager
import com.bdlookup.dialer.ui.dialer.DialerHost
import com.bdlookup.dialer.ui.dialer.DialerRoute
import com.bdlookup.dialer.ui.dialer.DialerTab
import com.bdlookup.dialer.ui.dialer.DialerViewModel
import com.bdlookup.dialer.ui.theme.BDDialerProTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val viewModel: DialerViewModel by viewModels {
        val container = (application as BDDialerApp).container
        DialerViewModel.factory(
            repository = container.lookupRepository,
            contactsAndLogs = container.contactsAndLogs,
            preferences = container.preferences,
            networkObserver = container.networkObserver,
            deviceDataChanges = DeviceDataObserver(applicationContext).changes(),
        )
    }

    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshAllState()
    }

    /** Single runtime permission requested lazily (e.g. WRITE_CONTACTS on first save). */
    private val singlePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        refreshAllState()
    }

    /** Password chosen in the export dialog; consumed by the SAF callback. Never persisted. */
    private var pendingExportPassword: String? = null

    private val roleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        refreshAllState()
    }

    @Suppress("DEPRECATION")
    private val ringtonePickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            } else {
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            }
            viewModel.setCustomRingtoneUri(uri?.toString())
            Toast.makeText(
                this,
                if (uri != null) "Custom ringtone updated" else "Using silent / default",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val password = pendingExportPassword
        pendingExportPassword = null
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            runCatching {
                val json = viewModel.exportBackupJson(password)
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                    }
                }
            }.onSuccess {
                val kind = if (password.isNullOrEmpty()) "Shield backup exported (not encrypted)" else "Encrypted Shield backup exported"
                Toast.makeText(this@MainActivity, kind, Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(this@MainActivity, err.message ?: "Export failed", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            runCatching {
                val raw = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        // Hard cap before reading into memory; the codec re-checks the size.
                        val bytes = stream.readNBytesCompat(MAX_BACKUP_BYTES + 1)
                        require(bytes.size <= MAX_BACKUP_BYTES) { "Backup file is larger than 2 MB" }
                        String(bytes, Charsets.UTF_8)
                    }
                } ?: error("Empty backup file")
                viewModel.importBackup(raw)
            }.onFailure { err ->
                Toast.makeText(this@MainActivity, err.message ?: "Import failed", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleDialIntent(intent)
        requestCorePermissions()

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            BDDialerProTheme(themeMode = settings.themeMode, dynamicColor = settings.dynamicColor) {
                DialerRoute(viewModel = viewModel, host = dialerHost)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshAllState()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleDialIntent(intent)
    }

    /** Activity-only operations the screen can ask for (placing calls, system pickers, permissions). */
    private val dialerHost = object : DialerHost {
        override fun placeCall(number: String, simId: String?) = CallManager.placeCall(this@MainActivity, number, simId)
        override fun requestDefaultDialer() = requestDefaultDialerRole()
        override fun requestCallScreening() = requestCallScreeningRole()
        override fun openSystemDefaultApps() = this@MainActivity.openSystemDefaultApps()
        override fun pickRingtone() = launchRingtonePicker()
        override fun exportBackup(password: String?) {
            pendingExportPassword = password
            val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
            exportBackupLauncher.launch("bd_shield_backup_$stamp.json")
        }
        override fun importBackup() = importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        override fun requestPermissions() = requestCorePermissions()
        override fun requestPermission(permission: String) {
            runCatching { singlePermissionLauncher.launch(permission) }
        }
    }

    private fun refreshAllState() {
        // H-1: re-check on every resume; the user may have just granted it in Settings.
        viewModel.setFullScreenIntentAllowed(NotificationManagerCompat.from(this).canUseFullScreenIntent())
        viewModel.refreshDeviceData(
            isDefaultDialer = CallManager.isDefaultDialer(this),
            isCallScreeningHeld = CallManager.isCallScreeningHeld(this),
            simAccounts = CallManager.getSimAccounts(this),
        )
    }

    private fun handleDialIntent(intent: Intent?) {
        val numberFromUri = intent?.data?.takeIf { it.scheme == "tel" }?.schemeSpecificPart
        if (!numberFromUri.isNullOrBlank()) {
            viewModel.setDialedNumber(numberFromUri)
            viewModel.selectTab(DialerTab.KEYPAD)
        }
    }

    private fun requestCorePermissions() {
        val perms = buildList {
            // Write permissions (WRITE_CONTACTS) are requested lazily, when the user first saves/stars.
            add(Manifest.permission.READ_CONTACTS)
            add(Manifest.permission.READ_CALL_LOG)
            add(Manifest.permission.CALL_PHONE)
            add(Manifest.permission.READ_PHONE_STATE)
            add(Manifest.permission.READ_PHONE_NUMBERS)
            add(Manifest.permission.ANSWER_PHONE_CALLS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
        permissionsLauncher.launch(perms)
    }

    private fun requestDefaultDialerRole() {
        val intent = CallManager.buildDefaultDialerIntent(this)
        if (intent != null) {
            runCatching { roleLauncher.launch(intent) }.onFailure { openSystemDefaultApps() }
        } else if (!CallManager.isDefaultDialer(this)) {
            openSystemDefaultApps()
        } else {
            Toast.makeText(this, getString(R.string.toast_already_default, getString(R.string.app_name)), Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestCallScreeningRole() {
        val intent = CallManager.buildCallScreeningIntent(this)
        if (intent != null) {
            runCatching { roleLauncher.launch(intent) }.onFailure { openSystemDefaultApps() }
        } else {
            Toast.makeText(this, "Caller ID Screening is already enabled", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openSystemDefaultApps() {
        val intent = Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(intent) }
    }

    private fun launchRingtonePicker() {
        val currentUri = viewModel.customRingtoneUri.value?.let { runCatching { it.toUri() }.getOrNull() }
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE)
            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Select Incoming Call Ringtone")
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
            putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, currentUri)
        }
        runCatching { ringtonePickerLauncher.launch(intent) }
    }

    private companion object {
        const val MAX_BACKUP_BYTES = 2 * 1024 * 1024
    }
}

/** InputStream.readNBytes is API 33+; this bounded read works on every supported version. */
private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    var total = 0
    while (total < limit) {
        val read = read(buffer, 0, minOf(buffer.size, limit - total))
        if (read < 0) break
        out.write(buffer, 0, read)
        total += read
    }
    return out.toByteArray()
}
