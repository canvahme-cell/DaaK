package com.bdlookup.dialer.data.local

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.CallDirection
import com.bdlookup.dialer.domain.CallLogEntry
import com.bdlookup.dialer.domain.ContactAccountCategory
import com.bdlookup.dialer.domain.ContactAccountSource
import com.bdlookup.dialer.domain.ContactDraft
import com.bdlookup.dialer.domain.ContactEntry
import com.bdlookup.dialer.domain.ContactGroup
import com.bdlookup.dialer.domain.ContactIndex
import com.bdlookup.dialer.domain.HybridContactSearch
import com.bdlookup.dialer.domain.PhoneNumberItem
import com.bdlookup.dialer.domain.SimAccountOption
import com.bdlookup.dialer.domain.SimLabels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ContactsLoadResult(
    val contacts: List<ContactEntry>,
    val accounts: List<ContactAccountSource>,
    val groups: List<ContactGroup>,
)

data class ContactQuickMatch(
    val name: String,
    val photoUri: String?,
    val isStarred: Boolean = false,
) {
    override fun toString(): String = "ContactQuickMatch(starred=$isStarred)"
}

class DeviceContactsAndLogsDataSource(
    private val context: Context,
) {
    fun hasContactsPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasWriteContactsPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_CONTACTS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasCallLogPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CALL_LOG,
        ) == PackageManager.PERMISSION_GRANTED
    }

    suspend fun findContactInfoByNumber(rawNumber: String): ContactQuickMatch? = withContext(Dispatchers.IO) {
        if (!hasContactsPermission() || rawNumber.isBlank()) return@withContext null
        val lookupUri = Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
            Uri.encode(rawNumber),
        )
        runCatching {
            context.contentResolver.query(
                lookupUri,
                arrayOf(
                    ContactsContract.PhoneLookup.DISPLAY_NAME,
                    ContactsContract.PhoneLookup.PHOTO_URI,
                    ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI,
                    ContactsContract.PhoneLookup.STARRED,
                ),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val name = cursor.getString(0)?.trim().orEmpty()
                if (name.isEmpty()) return@use null
                val photo = cursor.getString(1) ?: cursor.getString(2)
                ContactQuickMatch(name = name, photoUri = photo, isStarred = cursor.getInt(3) == 1)
            }
        }.getOrNull()
    }

    /**
     * Loads ALL contacts across all Google accounts, local Phone storage, SIM cards,
     * and messaging apps, along with their profile photos, Contact Groups, and BD metadata.
     */
    suspend fun loadAllContactsWithMetadata(): ContactsLoadResult = withContext(Dispatchers.IO) {
        if (!hasContactsPermission()) {
            return@withContext ContactsLoadResult(emptyList(), emptyList(), emptyList())
        }

        val groupTitleById = loadGroupTitlesMap()
        val groupsByContactId = loadContactGroupsMap(groupTitleById)
        val groupCounts = mutableMapOf<Long, Int>()

        val contactsBuilder = LinkedHashMap<Long, MutableContactBuilder>()
        val discoveredAccounts = LinkedHashMap<String, ContactAccountSource>()

        val projectionWithAccounts = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.STARRED,
            ContactsContract.CommonDataKinds.Phone.TYPE,
            ContactsContract.CommonDataKinds.Phone.LABEL,
            ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI,
            ContactsContract.CommonDataKinds.Phone.PHOTO_URI,
            ContactsContract.RawContacts.ACCOUNT_NAME,
            ContactsContract.RawContacts.ACCOUNT_TYPE,
        )

        val fallbackProjection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.STARRED,
            ContactsContract.CommonDataKinds.Phone.TYPE,
            ContactsContract.CommonDataKinds.Phone.LABEL,
            ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI,
        )

        val cursor = runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projectionWithAccounts,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} COLLATE NOCASE ASC",
            )
        }.getOrNull() ?: runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                fallbackProjection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} COLLATE NOCASE ASC",
            )
        }.getOrNull()

        cursor?.use { c ->
            val idIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
            val lookupIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY)
            val nameIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY)
            val numIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            val starIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.STARRED)
            val typeIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.TYPE)
            val labelIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.LABEL)
            val thumbIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI)
            val photoIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.PHOTO_URI)
            val accNameIdx = c.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_NAME)
            val accTypeIdx = c.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_TYPE)

            while (c.moveToNext()) {
                val contactId = if (idIdx >= 0) c.getLong(idIdx) else continue
                val number = (if (numIdx >= 0) c.getString(numIdx) else null)?.trim().orEmpty()
                if (number.isEmpty()) continue

                val rawName = (if (nameIdx >= 0) c.getString(nameIdx) else null)?.trim().orEmpty()
                val displayName = rawName.ifEmpty { number }
                val lookupKey = if (lookupIdx >= 0) c.getString(lookupIdx) else null
                val starred = starIdx >= 0 && c.getInt(starIdx) == 1
                val phoneType = if (typeIdx >= 0) c.getInt(typeIdx) else ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                val customLabel = if (labelIdx >= 0) c.getString(labelIdx) else null
                val typeLabel = ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                    context.resources,
                    phoneType,
                    customLabel,
                ).toString()

                val thumbUri = if (thumbIdx >= 0) c.getString(thumbIdx) else null
                val fullPhotoUri = if (photoIdx >= 0) c.getString(photoIdx) else null
                val bestPhoto = thumbUri ?: fullPhotoUri

                val accName = (if (accNameIdx >= 0) c.getString(accNameIdx) else null)?.trim().orEmpty()
                val accType = (if (accTypeIdx >= 0) c.getString(accTypeIdx) else null)?.trim().orEmpty()
                val accountSource = classifyAccount(accName, accType)
                discoveredAccounts.putIfAbsent(accountSource.key, accountSource)

                val builder = contactsBuilder.getOrPut(contactId) {
                    val contactGroupIds = groupsByContactId[contactId].orEmpty()
                    contactGroupIds.forEach { gid -> groupCounts[gid] = (groupCounts[gid] ?: 0) + 1 }
                    MutableContactBuilder(
                        id = contactId,
                        lookupKey = lookupKey,
                        name = displayName,
                        photoUri = bestPhoto,
                        isStarred = starred,
                        groups = contactGroupIds.mapNotNull { groupTitleById[it]?.title }.distinct(),
                    )
                }

                if (starred) builder.isStarred = true
                if (builder.photoUri == null && bestPhoto != null) builder.photoUri = bestPhoto
                if (builder.name == number && rawName.isNotEmpty()) builder.name = rawName

                val normalized = BdOperator.normalizeBdNumber(number)
                val dedupKey = "${normalized ?: BdOperator.stripToDigits(number)}|${accountSource.key}"
                if (builder.seenNumbers.add(dedupKey)) {
                    builder.numbers.add(
                        PhoneNumberItem(
                            raw = number,
                            normalized = normalized,
                            label = typeLabel,
                            operator = BdOperator.fromNumber(number),
                            accountSource = accountSource,
                        )
                    )
                }
                builder.accounts[accountSource.key] = accountSource
            }
        }

        // Order matches the fast-scroll index: A–Z, then Bengali অ…হ, then '#'.
        val entries = contactsBuilder.values
            .mapNotNull { it.build() }
            .sortedWith(compareBy<ContactEntry> { ContactIndex.orderOf(it.sortLetter) }.thenBy { it.nameLower })

        val sortedAccounts = discoveredAccounts.values.sortedWith(
            compareBy<ContactAccountSource> { it.category.ordinal }.thenBy { it.displayLabel.lowercase() }
        )

        val groups = groupTitleById.values
            .mapNotNull { info ->
                val count = groupCounts[info.id] ?: 0
                if (count > 0) info.copy(count = count) else null
            }
            .sortedBy { it.title.lowercase() }

        ContactsLoadResult(
            contacts = entries,
            accounts = sortedAccounts,
            groups = groups,
        )
    }

    /**
     * Saves a brand-new contact directly into Android ContactsProvider (Google account, Phone, or SIM)
     * with optional multiple phone numbers, email, note, group membership, and photo.
     */
    suspend fun saveNewContact(draft: ContactDraft): Result<Unit> = withContext(Dispatchers.IO) {
        if (!hasWriteContactsPermission()) {
            return@withContext Result.failure(SecurityException("WRITE_CONTACTS permission is required"))
        }
        val cleanName = draft.name.trim()
        val validPhones = draft.phones.filter { it.number.trim().isNotEmpty() }
        if (cleanName.isEmpty() || validPhones.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Name and at least one phone number are required"))
        }

        return@withContext runCatching {
            val ops = ArrayList<ContentProviderOperation>()
            // SIM accounts can't be written reliably through ContactsProvider (the row often vanishes
            // or never reaches the card) and messaging-app accounts are owned by their sync adapters,
            // so both are saved to the device's local account instead.
            val target = draft.account?.takeIf {
                it.accountType != "local" &&
                    it.category != ContactAccountCategory.SIM &&
                    it.category != ContactAccountCategory.MESSAGING
            }
            val rawAccountName = target?.accountName
            val rawAccountType = target?.accountType

            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, rawAccountName)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, rawAccountType)
                    .build()
            )

            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE,
                    )
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, cleanName)
                    .build()
            )

            for (phone in validPhones) {
                ops.add(
                    ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                        .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                        .withValue(
                            ContactsContract.Data.MIMETYPE,
                            ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE,
                        )
                        .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, phone.number.trim())
                        .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, phone.type.androidType)
                        .build()
                )
            }

            if (draft.email.isNotBlank()) {
                ops.add(
                    ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                        .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                        .withValue(
                            ContactsContract.Data.MIMETYPE,
                            ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE,
                        )
                        .withValue(ContactsContract.CommonDataKinds.Email.ADDRESS, draft.email.trim())
                        .withValue(
                            ContactsContract.CommonDataKinds.Email.TYPE,
                            ContactsContract.CommonDataKinds.Email.TYPE_MOBILE,
                        )
                        .build()
                )
            }

            if (draft.note.isNotBlank()) {
                ops.add(
                    ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                        .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                        .withValue(
                            ContactsContract.Data.MIMETYPE,
                            ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE,
                        )
                        .withValue(ContactsContract.CommonDataKinds.Note.NOTE, draft.note.trim())
                        .build()
                )
            }

            if (draft.groupId != null) {
                ops.add(
                    ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                        .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                        .withValue(
                            ContactsContract.Data.MIMETYPE,
                            ContactsContract.CommonDataKinds.GroupMembership.CONTENT_ITEM_TYPE,
                        )
                        .withValue(ContactsContract.CommonDataKinds.GroupMembership.GROUP_ROW_ID, draft.groupId)
                        .build()
                )
            }

            if (draft.photoBytes != null && draft.photoBytes.isNotEmpty()) {
                ops.add(
                    ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                        .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                        .withValue(
                            ContactsContract.Data.MIMETYPE,
                            ContactsContract.CommonDataKinds.Photo.CONTENT_ITEM_TYPE,
                        )
                        .withValue(ContactsContract.CommonDataKinds.Photo.PHOTO, draft.photoBytes)
                        // Mark it as THE contact photo so the aggregate contact shows it immediately.
                        .withValue(ContactsContract.Data.IS_PRIMARY, 1)
                        .withValue(ContactsContract.Data.IS_SUPER_PRIMARY, 1)
                        .build()
                )
            }

            context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            Unit
        }
    }

    suspend fun toggleStarred(contactId: Long, starred: Boolean): Boolean = withContext(Dispatchers.IO) {
        if (!hasWriteContactsPermission()) return@withContext false
        runCatching {
            val values = ContentValues().apply {
                put(ContactsContract.Contacts.STARRED, if (starred) 1 else 0)
            }
            context.contentResolver.update(
                ContactsContract.Contacts.CONTENT_URI,
                values,
                "${ContactsContract.Contacts._ID} = ?",
                arrayOf(contactId.toString()),
            ) > 0
        }.getOrDefault(false)
    }

    suspend fun loadCallLogs(
        limit: Int = 400,
        photoByNumber: Map<String, String> = emptyMap(),
        sims: List<SimAccountOption> = emptyList(),
        selection: String? = null,
        selectionArgs: Array<String>? = null,
    ): List<CallLogEntry> = withContext(Dispatchers.IO) {
        if (!hasCallLogPermission()) return@withContext emptyList()
        val list = mutableListOf<CallLogEntry>()
        val projection = arrayOf(
            CallLog.Calls._ID,
            CallLog.Calls.NUMBER,
            CallLog.Calls.CACHED_NAME,
            CallLog.Calls.CACHED_PHOTO_URI,
            CallLog.Calls.TYPE,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION,
            CallLog.Calls.PHONE_ACCOUNT_ID,
        )
        runCatching {
            // "limit" is honoured by CallLogProvider and harmlessly ignored elsewhere.
            val uri = CallLog.Calls.CONTENT_URI.buildUpon()
                .appendQueryParameter("limit", limit.toString())
                .build()
            context.contentResolver.query(
                uri,
                projection,
                selection,
                selectionArgs,
                "${CallLog.Calls.DATE} DESC",
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(CallLog.Calls._ID)
                val numIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.NUMBER)
                val nameIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME)
                val photoIdx = cursor.getColumnIndex(CallLog.Calls.CACHED_PHOTO_URI)
                val typeIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.TYPE)
                val dateIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.DATE)
                val durIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.DURATION)
                val simIdx = cursor.getColumnIndex(CallLog.Calls.PHONE_ACCOUNT_ID)
                while (cursor.moveToNext() && list.size < limit) {
                    val number = cursor.getString(numIdx)?.trim().orEmpty()
                    if (number.isEmpty()) continue
                    val normalized = BdOperator.normalizeBdNumber(number)
                    val cachedName = cursor.getString(nameIdx)?.trim()?.takeIf { it.isNotEmpty() }
                    val logPhoto = if (photoIdx >= 0) cursor.getString(photoIdx) else null
                    val photo = logPhoto ?: normalized?.let { photoByNumber[it] } ?: photoByNumber[BdOperator.stripToDigits(number)]
                    val rawAccountId = if (simIdx >= 0) cursor.getString(simIdx)?.trim()?.takeIf { it.isNotEmpty() } else null
                    val matchedSim = SimLabels.resolve(rawAccountId, sims)
                    val direction = when (cursor.getInt(typeIdx)) {
                        CallLog.Calls.INCOMING_TYPE -> CallDirection.INCOMING
                        CallLog.Calls.OUTGOING_TYPE -> CallDirection.OUTGOING
                        CallLog.Calls.MISSED_TYPE -> CallDirection.MISSED
                        CallLog.Calls.REJECTED_TYPE -> CallDirection.REJECTED
                        CallLog.Calls.BLOCKED_TYPE -> CallDirection.BLOCKED
                        else -> CallDirection.INCOMING
                    }
                    list.add(
                        CallLogEntry(
                            id = cursor.getLong(idIdx),
                            number = number,
                            normalizedNumber = normalized,
                            cachedOrContactName = cachedName,
                            photoUri = photo,
                            operator = BdOperator.fromNumber(number),
                            direction = direction,
                            timestampMs = cursor.getLong(dateIdx),
                            durationSeconds = cursor.getLong(durIdx),
                            simAccountId = matchedSim?.id ?: rawAccountId,
                            simSlotLabel = matchedSim?.label,
                        )
                    )
                }
            }
        }
        list
    }

    /**
     * Searches the WHOLE call log (not just the loaded page) by number digits or cached name.
     * Digits use canonical form so "+88017…" also finds "017…".
     */
    suspend fun searchCallLog(
        query: String,
        sims: List<SimAccountOption> = emptyList(),
        limit: Int = 300,
    ): List<CallLogEntry> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val digits = BdOperator.canonicalQueryDigits(trimmed).let { if (it.startsWith("0")) it.drop(1) else it }
        val likeName = "%" + trimmed.replace("%", "").replace("_", "") + "%"
        return if (digits.length >= 3) {
            loadCallLogs(
                limit = limit,
                sims = sims,
                selection = "${CallLog.Calls.NUMBER} LIKE ? OR ${CallLog.Calls.CACHED_NAME} LIKE ?",
                selectionArgs = arrayOf("%$digits%", likeName),
            )
        } else {
            loadCallLogs(
                limit = limit,
                sims = sims,
                selection = "${CallLog.Calls.CACHED_NAME} LIKE ?",
                selectionArgs = arrayOf(likeName),
            )
        }
    }

    /**
     * Full history for one number. The provider pre-filters with a suffix match on the last 8
     * digits (cheap, format-tolerant), then rows are checked exactly against the canonical number.
     */
    suspend fun loadHistoryForNumber(
        rawNumber: String,
        sims: List<SimAccountOption> = emptyList(),
    ): List<CallLogEntry> = withContext(Dispatchers.IO) {
        if (!hasCallLogPermission()) return@withContext emptyList()
        val targetNorm = BdOperator.normalizeBdNumber(rawNumber)
        val targetDigits = BdOperator.stripToDigits(rawNumber)
        if (targetDigits.isEmpty()) return@withContext emptyList()
        val suffix = targetDigits.takeLast(8)
        val candidates = loadCallLogs(
            limit = 500,
            sims = sims,
            selection = "${CallLog.Calls.NUMBER} LIKE ?",
            selectionArgs = arrayOf("%$suffix"),
        )
        candidates.filter { entry ->
            if (targetNorm != null && entry.normalizedNumber != null) {
                entry.normalizedNumber == targetNorm
            } else {
                val entryDigits = BdOperator.stripToDigits(entry.number)
                entryDigits == targetDigits ||
                    (targetDigits.length >= 8 && entryDigits.endsWith(targetDigits.takeLast(8)))
            }
        }
    }

    private fun loadGroupTitlesMap(): Map<Long, ContactGroup> {
        val map = LinkedHashMap<Long, ContactGroup>()
        val projection = arrayOf(
            ContactsContract.Groups._ID,
            ContactsContract.Groups.TITLE,
            ContactsContract.Groups.ACCOUNT_NAME,
            ContactsContract.Groups.DELETED,
        )
        runCatching {
            context.contentResolver.query(
                ContactsContract.Groups.CONTENT_URI,
                projection,
                "${ContactsContract.Groups.DELETED} = 0",
                null,
                null,
            )?.use { c ->
                val idIdx = c.getColumnIndex(ContactsContract.Groups._ID)
                val titleIdx = c.getColumnIndex(ContactsContract.Groups.TITLE)
                val accIdx = c.getColumnIndex(ContactsContract.Groups.ACCOUNT_NAME)
                while (c.moveToNext()) {
                    val id = if (idIdx >= 0) c.getLong(idIdx) else continue
                    val title = (if (titleIdx >= 0) c.getString(titleIdx) else null)?.trim().orEmpty()
                    if (title.isEmpty()) continue
                    val friendly = cleanGroupTitle(title)
                    val acc = if (accIdx >= 0) c.getString(accIdx) else null
                    map[id] = ContactGroup(id = id, title = friendly, accountName = acc, count = 0)
                }
            }
        }
        return map
    }

    private fun loadContactGroupsMap(groups: Map<Long, ContactGroup>): Map<Long, MutableSet<Long>> {
        if (groups.isEmpty()) return emptyMap()
        val result = HashMap<Long, MutableSet<Long>>()
        val projection = arrayOf(
            ContactsContract.Data.CONTACT_ID,
            ContactsContract.CommonDataKinds.GroupMembership.GROUP_ROW_ID,
        )
        runCatching {
            context.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                projection,
                "${ContactsContract.Data.MIMETYPE} = ?",
                arrayOf(ContactsContract.CommonDataKinds.GroupMembership.CONTENT_ITEM_TYPE),
                null,
            )?.use { c ->
                val contactIdx = c.getColumnIndex(ContactsContract.Data.CONTACT_ID)
                val groupIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.GroupMembership.GROUP_ROW_ID)
                while (c.moveToNext()) {
                    val contactId = if (contactIdx >= 0) c.getLong(contactIdx) else continue
                    val groupId = if (groupIdx >= 0) c.getLong(groupIdx) else continue
                    if (groups.containsKey(groupId)) {
                        result.getOrPut(contactId) { LinkedHashSet() }.add(groupId)
                    }
                }
            }
        }
        return result
    }

    private fun cleanGroupTitle(raw: String): String {
        return when {
            raw.equals("System Group: My Contacts", ignoreCase = true) -> "My Contacts"
            raw.equals("System Group: Family", ignoreCase = true) -> "Family"
            raw.equals("System Group: Friends", ignoreCase = true) -> "Friends"
            raw.equals("System Group: Coworkers", ignoreCase = true) -> "Coworkers"
            raw.startsWith("System Group:", ignoreCase = true) -> raw.substringAfter(":").trim()
            else -> raw
        }
    }

    private fun classifyAccount(accountName: String, accountType: String): ContactAccountSource {
        val typeLower = accountType.lowercase()
        val nameLower = accountName.lowercase()
        return when {
            typeLower == "com.google" -> ContactAccountSource(
                accountName = accountName,
                accountType = accountType,
                category = ContactAccountCategory.GOOGLE,
                displayLabel = accountName.ifEmpty { "Google" },
            )
            typeLower.contains("sim") || typeLower.contains("icc") || typeLower.contains("usim") ||
                typeLower.contains("adn") || nameLower.contains("sim") -> ContactAccountSource(
                accountName = accountName.ifEmpty { "SIM" },
                accountType = accountType,
                category = ContactAccountCategory.SIM,
                displayLabel = accountName.ifEmpty { "SIM Card" },
            )
            typeLower.contains("whatsapp") || typeLower.contains("telegram") ||
                typeLower.contains("imo") || typeLower.contains("viber") -> ContactAccountSource(
                accountName = accountName,
                accountType = accountType,
                category = ContactAccountCategory.MESSAGING,
                displayLabel = when {
                    typeLower.contains("whatsapp") -> "WhatsApp"
                    typeLower.contains("telegram") -> "Telegram"
                    else -> accountName.ifEmpty { "App Sync" }
                },
            )
            accountType.isEmpty() || typeLower.contains("local") || typeLower.contains("phone") ||
                typeLower.contains("device") || typeLower.contains("vivo") || typeLower.contains("bbk") ->
                ContactAccountSource(
                    accountName = accountName.ifEmpty { "Phone" },
                    accountType = accountType.ifEmpty { "local" },
                    category = ContactAccountCategory.PHONE,
                    displayLabel = "Phone",
                )
            else -> ContactAccountSource(
                accountName = accountName.ifEmpty { accountType },
                accountType = accountType,
                category = ContactAccountCategory.OTHER,
                displayLabel = accountName.ifEmpty { accountType.substringAfterLast('.') },
            )
        }
    }

    private class MutableContactBuilder(
        val id: Long,
        val lookupKey: String?,
        var name: String,
        var photoUri: String?,
        var isStarred: Boolean,
        val groups: List<String>,
    ) {
        val numbers = mutableListOf<PhoneNumberItem>()
        val seenNumbers = HashSet<String>()
        val accounts = LinkedHashMap<String, ContactAccountSource>()

        fun build(): ContactEntry? {
            val primary = numbers.firstOrNull() ?: return null
            return ContactEntry(
                id = id,
                lookupKey = lookupKey,
                name = name,
                primaryNumber = primary.raw,
                normalizedNumber = primary.normalized,
                operator = primary.operator,
                numbers = numbers.toList(),
                accounts = accounts.values.toList(),
                groups = groups,
                photoUri = photoUri,
                isStarred = isStarred,
            )
        }
    }

    companion object {
        fun matchesT9(contact: ContactEntry, digitsQuery: String): Boolean {
            return HybridContactSearch.scoreDialpadDigits(contact, digitsQuery) > 0
        }
    }
}
