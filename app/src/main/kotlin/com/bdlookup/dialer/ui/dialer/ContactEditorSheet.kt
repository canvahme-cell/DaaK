package com.bdlookup.dialer.ui.dialer

import androidx.core.graphics.scale
import com.bdlookup.dialer.domain.BdOperator
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.rememberCoroutineScope
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bdlookup.dialer.domain.ContactAccountCategory
import com.bdlookup.dialer.domain.ContactAccountSource
import com.bdlookup.dialer.domain.ContactDraft
import com.bdlookup.dialer.domain.ContactGroup
import com.bdlookup.dialer.domain.ContactPhoneDraft
import com.bdlookup.dialer.domain.PhoneFieldType
import com.bdlookup.dialer.ui.theme.LocalBdPalette
import java.io.ByteArrayOutputStream

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ContactEditorSheet(
    initialName: String = "",
    initialNumber: String = "",
    accounts: List<ContactAccountSource>,
    groups: List<ContactGroup>,
    onDismiss: () -> Unit,
    onSave: (ContactDraft) -> Unit,
) {
    val palette = LocalBdPalette.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var name by rememberSaveable { mutableStateOf(initialName) }
    var email by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    val phones = remember {
        mutableStateListOf(ContactPhoneDraft(number = initialNumber, type = PhoneFieldType.MOBILE))
    }

    val writableAccounts = remember(accounts) {
        // SIM cards can't be written reliably through ContactsProvider across OEMs, so they are not
        // offered as a save target (the data layer would store such contacts on the phone anyway).
        val base = accounts.filter {
            it.category == ContactAccountCategory.GOOGLE ||
                it.category == ContactAccountCategory.PHONE
        }.toMutableList()
        if (base.none { it.category == ContactAccountCategory.PHONE }) {
            base.add(ContactAccountSource("Phone", "local", ContactAccountCategory.PHONE, "Phone (Device)"))
        }
        base
    }
    var selectedAccount by remember { mutableStateOf(writableAccounts.firstOrNull()) }
    var selectedGroupId by remember { mutableStateOf<Long?>(null) }
    var photoBytes by remember { mutableStateOf<ByteArray?>(null) }
    var photoPreview by remember { mutableStateOf<Bitmap?>(null) }

    val photoScope = rememberCoroutineScope()
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            // Decode / crop / compress off the main thread: a 20 MP photo used to freeze the sheet.
            photoScope.launch {
                val result = withContext(Dispatchers.IO) { runCatching { preparePhoto(context, uri) }.getOrNull() }
                if (result != null) {
                    photoPreview = result.first
                    photoBytes = result.second
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("New Contact", color = palette.textPrimary, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black)
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Close", tint = palette.textMuted)
                }
            }

            // Profile Photo Picker
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(84.dp)
                        .clip(CircleShape)
                        .background(palette.primary.copy(alpha = 0.14f))
                        .border(1.5.dp, palette.primary.copy(alpha = 0.45f), CircleShape)
                        .clickable {
                            photoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (photoPreview != null) {
                        Image(
                            bitmap = photoPreview!!.asImageBitmap(),
                            contentDescription = "Contact Photo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(84.dp).clip(CircleShape),
                        )
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Filled.CameraAlt, contentDescription = "Pick Photo", tint = palette.primary)
                            Text("Photo", color = palette.primary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Save Destination (Google Account / Phone / SIM)
            Text("SAVE TO ACCOUNT", color = palette.textMuted, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                writableAccounts.forEach { acc ->
                    FilterChip(
                        selected = selectedAccount?.key == acc.key,
                        onClick = { selectedAccount = acc },
                        label = { Text(acc.displayLabel, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold) },
                    )
                }
            }

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Full Name *") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            // Phone Numbers list
            Text("PHONE NUMBERS", color = palette.textMuted, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
            phones.forEachIndexed { idx, phoneDraft ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedTextField(
                            value = phoneDraft.number,
                            onValueChange = { newVal -> phones[idx] = phoneDraft.copy(number = newVal) },
                            label = { Text("Phone #${idx + 1} *") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        if (phones.size > 1) {
                            IconButton(onClick = { phones.removeAt(idx) }) {
                                Icon(Icons.Filled.DeleteOutline, contentDescription = "Remove", tint = palette.danger)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PhoneFieldType.entries.forEach { t ->
                            FilterChip(
                                selected = phoneDraft.type == t,
                                onClick = { phones[idx] = phoneDraft.copy(type = t) },
                                label = { Text(t.label, style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = { phones.add(ContactPhoneDraft("")) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Text(" Add Another Number", style = MaterialTheme.typography.bodySmall)
            }

            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text("Email (Optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("Note / Company (Optional)") },
                modifier = Modifier.fillMaxWidth(),
            )

            if (groups.isNotEmpty()) {
                Text("GROUP (OPTIONAL)", color = palette.textMuted, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    groups.forEach { grp ->
                        FilterChip(
                            selected = selectedGroupId == grp.id,
                            onClick = { selectedGroupId = if (selectedGroupId == grp.id) null else grp.id },
                            label = { Text(grp.title, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Every non-empty number must look like a phone number; "abc" can no longer be saved.
            val filledPhones = phones.filter { it.number.isNotBlank() }
            val phonesValid = filledPhones.isNotEmpty() && filledPhones.all { BdOperator.isPlausiblePhoneNumber(it.number) }
            val emailValid = email.isBlank() || android.util.Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()
            val canSave = name.isNotBlank() && phonesValid && emailValid
            if (!phonesValid && filledPhones.isNotEmpty()) {
                Text("Check the phone number format", color = palette.danger, style = MaterialTheme.typography.labelSmall)
            } else if (!emailValid) {
                Text("Check the email address", color = palette.danger, style = MaterialTheme.typography.labelSmall)
            }
            Button(
                onClick = {
                    onSave(
                        ContactDraft(
                            name = name,
                            phones = phones.toList(),
                            email = email,
                            note = note,
                            account = selectedAccount,
                            groupId = selectedGroupId,
                            photoBytes = photoBytes,
                        )
                    )
                },
                enabled = canSave,
                colors = ButtonDefaults.buttonColors(containerColor = palette.primary, contentColor = palette.onPrimary),
                modifier = Modifier.fillMaxWidth().height(50.dp),
            ) {
                Text("Save Contact", fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

/** Downsampled decode + centre-crop to 320×320 JPEG. Returns preview bitmap and bytes. */
private fun preparePhoto(context: Context, uri: Uri): Pair<Bitmap, ByteArray>? {
    // Read the picked image once (some providers can't be re-opened), capped at 25 MB.
    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > 25 * 1024 * 1024) return null
            out.write(buf, 0, n)
        }
        out.toByteArray()
    } ?: return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PHOTO_PX) sample *= 2
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: return null
    val side = minOf(decoded.width, decoded.height)
    val cropped = Bitmap.createBitmap(decoded, (decoded.width - side) / 2, (decoded.height - side) / 2, side, side)
    val scaled = cropped.scale(PHOTO_PX, PHOTO_PX)
    if (cropped !== decoded) decoded.recycle()
    if (scaled !== cropped) cropped.recycle()
    val out = ByteArrayOutputStream()
    scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
    return scaled to out.toByteArray()
}

private const val PHOTO_PX = 320
