package com.bdlookup.dialer.ui.dialer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.bdlookup.dialer.R
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.ContactAccountCategory
import com.bdlookup.dialer.domain.ContactEntry
import com.bdlookup.dialer.domain.ContactIndex
import com.bdlookup.dialer.domain.PhoneFormat
import com.bdlookup.dialer.domain.SimAccountOption
import com.bdlookup.dialer.ui.components.BlurredPhotoBackdrop
import com.bdlookup.dialer.ui.components.ContactAvatar
import com.bdlookup.dialer.ui.components.InfoChip
import com.bdlookup.dialer.ui.components.SectionTitle
import com.bdlookup.dialer.ui.theme.BdCallGreen
import com.bdlookup.dialer.ui.theme.LocalBdPalette
import com.bdlookup.dialer.ui.theme.Spacing
import com.bdlookup.dialer.ui.theme.numberMedium
import com.bdlookup.dialer.ui.theme.numberSmall
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Fast-scroll index: A–Z always, Bengali অ…হ letters that actually have contacts, then '#'.
 * Showing only the Bengali letters in use keeps the bar readable on short screens.
 */
private fun buildIndexLetters(available: Set<Char>): List<Char> =
    ContactIndex.LATIN + ContactIndex.BENGALI.filter { it in available } + ContactIndex.OTHER

private sealed interface ContactListRow {
    data class Header(val letter: Char) : ContactListRow
    data class Item(val contact: ContactEntry) : ContactListRow
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactsTabContent(
    state: ContactsUiState,
    actions: DialerActions,
) {
    val palette = LocalBdPalette.current
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    // Saved by id so the open contact sheet survives rotation / process death (M-4).
    var selectedContactId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showFilterSheet by rememberSaveable { mutableStateOf(false) }
    val selectedContact = selectedContactId?.let { id -> state.contacts.firstOrNull { it.id == id } }
    var activeScrubLetter by remember { mutableStateOf<Char?>(null) }
    var isDraggingBar by remember { mutableStateOf(false) }
    var interactionTick by remember { mutableIntStateOf(0) }

    // Auto-hide the scrub bubble ~900ms after a tap or drag end.
    LaunchedEffect(activeScrubLetter, isDraggingBar, interactionTick) {
        if (activeScrubLetter != null && !isDraggingBar) {
            delay(900L)
            activeScrubLetter = null
        }
    }

    if (!state.hasContactsPermission) {
        PermissionEmptyCard(
            title = stringResource(R.string.contacts_permission_title),
            subtitle = stringResource(R.string.contacts_permission_body),
            buttonLabel = stringResource(R.string.action_grant),
            onAction = actions::requestPermissions,
        )
        return
    }

    val isSearching = state.contactSearchQuery.isNotBlank()
    val favorites = remember(state.contacts) { state.contacts.filter { it.isStarred } }
    val filterActive = state.contactsFilter != ContactsFilterSelection.All || state.selectedGroupTitle != null

    val (rows, letterToRowIndex) = remember(state.filteredContacts, isSearching) {
        if (isSearching) {
            state.filteredContacts.map { ContactListRow.Item(it) } to emptyMap<Char, Int>()
        } else {
            val built = mutableListOf<ContactListRow>()
            val indexMap = HashMap<Char, Int>()
            var lastLetter: Char? = null
            for (c in state.filteredContacts) {
                val letter = c.sortLetter
                if (letter != lastLetter) {
                    indexMap[letter] = built.size
                    built.add(ContactListRow.Header(letter))
                    lastLetter = letter
                }
                built.add(ContactListRow.Item(c))
            }
            built to indexMap
        }
    }
    val showFavorites = !isSearching && favorites.isNotEmpty() && !filterActive
    // The favourites carousel is list item 0, so letter jumps are offset by one.
    val listOffset = if (showFavorites) 1 else 0

    val currentVisibleLetter by remember(rows, listOffset) {
        derivedStateOf {
            val idx = (listState.firstVisibleItemIndex - listOffset).coerceIn(0, (rows.size - 1).coerceAtLeast(0))
            when (val row = rows.getOrNull(idx)) {
                is ContactListRow.Header -> row.letter
                is ContactListRow.Item -> row.contact.sortLetter
                null -> null
            }
        }
    }

    selectedContact?.let { contact ->
        ContactDetailBottomSheet(
            contact = contact,
            simAccounts = state.simAccounts,
            simPins = state.simPins,
            onDismiss = { selectedContactId = null },
            onCall = { num ->
                selectedContactId = null
                actions.smartCall(num, contact.name)
            },
            onSendToDialpad = { num ->
                selectedContactId = null
                actions.pickNumber(num)
            },
            onToggleStarred = { actions.toggleContactStarred(contact) },
            onToggleBlock = actions::toggleBlock,
            onPinSim = actions::pinSim,
        )
    }

    if (showFilterSheet) {
        ContactsFilterSheet(
            state = state,
            favoritesCount = favorites.size,
            onSelectFilter = actions::selectContactsFilter,
            onSelectGroup = actions::selectContactsGroup,
            onDismiss = { showFilterSheet = false },
        )
    }

    FloatingDockScaffold(
        query = state.contactSearchQuery,
        onQueryChange = actions::searchContacts,
        placeholder = stringResource(R.string.contacts_search_hint),
        onOpenDialpad = { actions.selectTab(DialerTab.KEYPAD) },
        actions = {
            BadgedBox(badge = { if (filterActive) Badge(containerColor = palette.primary) }) {
                IconButton(onClick = { showFilterSheet = true }) {
                    Icon(Icons.Filled.FilterList, contentDescription = stringResource(R.string.contacts_filter), tint = palette.textPrimary)
                }
            }
            IconButton(onClick = { actions.openAddContact("", "") }) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.contacts_add), tint = palette.primary)
            }
        },
    ) { bottomPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            if (rows.isEmpty()) {
                Text(
                    text = stringResource(if (isSearching) R.string.contacts_no_match else R.string.contacts_empty_filter),
                    color = palette.textMuted,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).padding(Spacing.xl),
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = Spacing.gutter, end = 44.dp, bottom = bottomPadding),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (showFavorites) {
                        item(key = "favorites") {
                            FavoritesCarousel(
                                favorites = favorites,
                                onCall = { number, _ ->
                                    favorites.firstOrNull { it.primaryNumber == number }?.let { selectedContactId = it.id }
                                },
                                onClickLabel = "Open",
                            )
                        }
                    }
                    items(
                        items = rows,
                        key = { row ->
                            when (row) {
                                is ContactListRow.Header -> "hdr_${row.letter}"
                                is ContactListRow.Item -> "cnt_${row.contact.id}"
                            }
                        },
                    ) { row ->
                        when (row) {
                            is ContactListRow.Header -> Text(
                                text = row.letter.toString(),
                                color = palette.primary,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(start = Spacing.xxs, top = Spacing.s, bottom = 2.dp),
                            )
                            is ContactListRow.Item -> ContactListCard(
                                contact = row.contact,
                                onClick = { selectedContactId = row.contact.id },
                                onCall = { actions.smartCall(row.contact.primaryNumber, row.contact.name) },
                            )
                        }
                    }
                }
            }

            if (!isSearching && rows.isNotEmpty()) {
                AlphabetScrollerBar(
                    availableLetters = letterToRowIndex.keys,
                    activeLetter = activeScrubLetter ?: currentVisibleLetter,
                    onLetterSelected = { letter, dragging ->
                        isDraggingBar = dragging
                        activeScrubLetter = letter
                        interactionTick++
                        val targetIdx = letterToRowIndex[letter] ?: findNearestIndex(letter, letterToRowIndex)
                        if (targetIdx != null) coroutineScope.launch { listState.scrollToItem(targetIdx + listOffset) }
                    },
                    onDragEnd = {
                        isDraggingBar = false
                        interactionTick++
                    },
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 4.dp, top = 4.dp, bottom = bottomPadding),
                )
            }

            // Scrub bubble in the theme's primary container colours.
            androidx.compose.animation.AnimatedVisibility(
                visible = activeScrubLetter != null,
                enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.72f, animationSpec = tween(150)),
                exit = fadeOut(tween(260)) + scaleOut(targetScale = 0.75f, animationSpec = tween(260)),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Box(
                    modifier = Modifier
                        .size(88.dp)
                        .clip(RoundedCornerShape(28.dp))
                        .background(palette.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = activeScrubLetter?.toString().orEmpty(),
                        color = palette.onPrimary,
                        style = MaterialTheme.typography.displaySmall,
                    )
                }
            }
                }
    }
}

/** One sheet for all contact filters (replaces the wall of account / group chips). */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ContactsFilterSheet(
    state: ContactsUiState,
    favoritesCount: Int,
    onSelectFilter: (ContactsFilterSelection) -> Unit,
    onSelectGroup: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalBdPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = palette.surface) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.l)
                .padding(bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.contacts_filter), color = palette.textPrimary, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    onSelectFilter(ContactsFilterSelection.All)
                    onSelectGroup(null)
                }) { Text(stringResource(R.string.action_reset)) }
            }
            SectionTitle(stringResource(R.string.contacts_filter_show))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                SheetChip("All (${state.contacts.size})", state.contactsFilter == ContactsFilterSelection.All, null) {
                    onSelectFilter(ContactsFilterSelection.All)
                }
                if (favoritesCount > 0) {
                    SheetChip("Favorites ($favoritesCount)", state.contactsFilter == ContactsFilterSelection.Favorites, Icons.Filled.Star) {
                        onSelectFilter(ContactsFilterSelection.Favorites)
                    }
                }
                val googleAccounts = state.contactAccounts.filter { it.category == ContactAccountCategory.GOOGLE }
                if (googleAccounts.size > 1) {
                    val googleCount = state.contacts.count { c -> c.accounts.any { it.category == ContactAccountCategory.GOOGLE } }
                    val sel = ContactsFilterSelection.Category(ContactAccountCategory.GOOGLE)
                    SheetChip("All Google ($googleCount)", state.contactsFilter == sel, Icons.Filled.AccountCircle) { onSelectFilter(sel) }
                }
            }
            if (state.contactAccounts.isNotEmpty()) {
                SectionTitle(stringResource(R.string.contacts_filter_accounts))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    state.contactAccounts.forEach { acc ->
                        val count = state.contacts.count { c -> c.accounts.any { it.key == acc.key } }
                        val icon = when (acc.category) {
                            ContactAccountCategory.PHONE -> Icons.Filled.PhoneAndroid
                            ContactAccountCategory.SIM -> Icons.Filled.SimCard
                            else -> Icons.Filled.AccountCircle
                        }
                        val sel = ContactsFilterSelection.Account(acc.key, acc.displayLabel)
                        SheetChip("${acc.displayLabel} ($count)", state.contactsFilter == sel, icon) { onSelectFilter(sel) }
                    }
                }
            }
            if (state.contactGroups.isNotEmpty()) {
                SectionTitle(stringResource(R.string.contacts_filter_groups))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    state.contactGroups.forEach { group ->
                        val selected = state.selectedGroupTitle.equals(group.title, ignoreCase = true)
                        SheetChip("${group.title} (${group.count})", selected, Icons.Filled.Group) {
                            onSelectGroup(if (selected) null else group.title)
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.navigationBarsPadding())
        }
    }
}

@Composable
private fun SheetChip(label: String, selected: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector?, onClick: () -> Unit) {
    val palette = LocalBdPalette.current
    FilterChip(
        selected = selected,
        onClick = onClick,
        leadingIcon = icon?.let { { Icon(it, contentDescription = null, modifier = Modifier.size(18.dp)) } },
        label = { Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1) },
        shape = RoundedCornerShape(14.dp),
        border = null,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = palette.surfaceVariant,
            labelColor = palette.textPrimary,
            iconColor = palette.textMuted,
            selectedContainerColor = palette.primary,
            selectedLabelColor = palette.onPrimary,
            selectedLeadingIconColor = palette.onPrimary,
        ),
    )
}

@Composable
private fun ContactListCard(
    contact: ContactEntry,
    onClick: () -> Unit,
    onCall: () -> Unit,
) {
    val palette = LocalBdPalette.current
    val opColor = Color(contact.operator.accentHex)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(palette.surface)
            .clickable(onClickLabel = "Open contact", onClick = onClick)
            .padding(start = Spacing.s, top = 10.dp, bottom = 10.dp, end = Spacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ContactAvatar(name = contact.name, photoUri = contact.photoUri, accentColor = opColor, size = 44.dp, fontSize = 16.sp)
        Spacer(modifier = Modifier.width(Spacing.s))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = contact.name,
                    color = palette.textPrimary,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (contact.isStarred) Icon(Icons.Filled.Star, contentDescription = "Favorite", tint = palette.warning, modifier = Modifier.size(16.dp))
            }
            Text(
                text = buildString {
                    append(PhoneFormat.display(contact.primaryNumber))
                    if (contact.numbers.size > 1) append("  +${contact.numbers.size - 1}")
                    if (contact.operator != BdOperator.UNKNOWN) append(" • ${contact.operator.code}")
                },
                color = palette.textMuted,
                style = MaterialTheme.typography.numberSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onCall) {
            Icon(Icons.Filled.Call, contentDescription = "Call ${contact.name}", tint = palette.success)
        }
    }
}

/**
 * Right-edge A–Z + অ–হ scroller. Letters are ≥11sp; when the bar is too short to show every
 * letter, it shows evenly spaced letters with dots between (dragging still reaches every letter).
 */
@Composable
private fun AlphabetScrollerBar(
    availableLetters: Set<Char>,
    activeLetter: Char?,
    onLetterSelected: (letter: Char, isDragging: Boolean) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalBdPalette.current
    val density = LocalDensity.current
    var barHeightPx by remember { mutableIntStateOf(1) }
    val indexLetters = remember(availableLetters) { buildIndexLetters(availableLetters) }
    val slotPx = with(density) { 17.dp.toPx() }
    val maxSlots = (barHeightPx / slotPx).toInt().coerceAtLeast(5)
    val shown: List<Char?> = remember(indexLetters, maxSlots) {
        if (indexLetters.size <= maxSlots) {
            indexLetters
        } else {
            // Alternate letter / dot so the column stays readable at 11sp.
            val letterSlots = (maxSlots + 1) / 2
            val step = indexLetters.size.toFloat() / letterSlots
            buildList {
                for (i in 0 until letterSlots) {
                    if (i > 0) add(null)
                    add(indexLetters[(i * step).toInt().coerceAtMost(indexLetters.lastIndex)])
                }
            }
        }
    }

    fun letterAt(y: Float): Char {
        val ratio = (y / barHeightPx.toFloat()).coerceIn(0f, 0.999f)
        return indexLetters[(ratio * indexLetters.size).toInt().coerceIn(0, indexLetters.lastIndex)]
    }

    Column(
        modifier = modifier
            .width(32.dp)
            .fillMaxHeight()
            .clip(RoundedCornerShape(16.dp))
            .background(palette.surface.copy(alpha = 0.9f))
            .onSizeChanged { barHeightPx = it.height.coerceAtLeast(1) }
            .semantics { contentDescription = "Alphabet index. Drag to jump through contacts." }
            .pointerInput(availableLetters) {
                detectTapGestures { offset -> onLetterSelected(letterAt(offset.y), false) }
            }
            .pointerInput(availableLetters) {
                detectVerticalDragGestures(
                    onDragStart = { offset -> onLetterSelected(letterAt(offset.y), true) },
                    onVerticalDrag = { change, _ ->
                        change.consume()
                        onLetterSelected(letterAt(change.position.y), true)
                    },
                    onDragEnd = onDragEnd,
                    onDragCancel = onDragEnd,
                )
            }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceEvenly,
    ) {
        shown.forEach { letter ->
            if (letter == null) {
                Box(modifier = Modifier.size(4.dp).clip(CircleShape).background(palette.textMuted.copy(alpha = 0.5f)))
            } else {
                val isActive = letter == activeLetter
                Text(
                    text = letter.toString(),
                    color = when {
                        isActive -> palette.primary
                        letter in availableLetters -> palette.textPrimary
                        else -> palette.textMuted.copy(alpha = 0.45f)
                    },
                    style = if (isActive) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

private fun findNearestIndex(target: Char, map: Map<Char, Int>): Int? {
    val order = ContactIndex.FULL_INDEX
    val startIdx = order.indexOf(target).coerceAtLeast(0)
    for (i in startIdx until order.size) map[order[i]]?.let { return it }
    for (i in startIdx downTo 0) map[order[i]]?.let { return it }
    return null
}

/** Contact sheet: full-bleed blurred photo header, numbers with operator chip + per-number SIM pin. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ContactDetailBottomSheet(
    contact: ContactEntry,
    simAccounts: List<SimAccountOption>,
    simPins: Map<String, Int>,
    onDismiss: () -> Unit,
    onCall: (String) -> Unit,
    onSendToDialpad: (String) -> Unit,
    onToggleStarred: () -> Unit,
    onToggleBlock: (String) -> Unit,
    onPinSim: (number: String, slot: Int?) -> Unit,
) {
    val palette = LocalBdPalette.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val opColor = Color(contact.operator.accentHex)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surface,
        dragHandle = null,
    ) {
        // Header: blurred photo (Android 12+) or an operator-tinted gradient.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(240.dp)
                .background(Brush.verticalGradient(listOf(opColor.copy(alpha = 0.55f), palette.surface))),
        ) {
            BlurredPhotoBackdrop(photoUri = contact.photoUri)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, palette.surface))),
            )
            Row(modifier = Modifier.align(Alignment.TopEnd).padding(Spacing.xs)) {
                IconButton(onClick = onToggleStarred) {
                    Icon(
                        imageVector = if (contact.isStarred) Icons.Filled.Star else Icons.Filled.StarBorder,
                        contentDescription = if (contact.isStarred) "Remove from favorites" else "Add to favorites",
                        tint = if (contact.isStarred) palette.warning else palette.textPrimary,
                    )
                }
                IconButton(onClick = { openSystemEditContact(context, contact) }) {
                    Icon(Icons.Filled.Edit, contentDescription = "Edit in Contacts", tint = palette.textPrimary)
                }
            }
            Column(
                modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = Spacing.l),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ContactAvatar(name = contact.name, photoUri = contact.photoUri, accentColor = opColor, size = 96.dp, fontSize = 36.sp, borderWidth = 0.dp)
                Spacer(modifier = Modifier.height(Spacing.s))
                Text(
                    contact.name,
                    color = palette.textPrimary,
                    style = MaterialTheme.typography.headlineMedium,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.l)
                .padding(top = Spacing.xs, bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            if (contact.accounts.isNotEmpty() || contact.groups.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    contact.accounts.forEach { acc -> InfoChip(text = acc.displayLabel, color = palette.primary) }
                    contact.groups.forEach { grp -> InfoChip(text = grp, color = palette.secondary, icon = Icons.Filled.Group) }
                }
            }

            contact.numbers.forEach { item ->
                val itemOp = item.operator
                val canonical = item.normalized ?: BdOperator.stripToDigits(item.raw)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(palette.surfaceVariant)
                        .padding(Spacing.s),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(PhoneFormat.display(item.raw), color = palette.textPrimary, style = MaterialTheme.typography.numberMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(item.label, color = palette.textMuted, style = MaterialTheme.typography.bodySmall)
                                if (itemOp != BdOperator.UNKNOWN) InfoChip(text = itemOp.displayName, color = Color(itemOp.accentHex))
                            }
                        }
                        IconButton(
                            onClick = { onCall(item.raw) },
                            modifier = Modifier.clip(CircleShape).background(BdCallGreen),
                        ) {
                            Icon(Icons.Filled.Call, contentDescription = "Call ${item.raw}", tint = Color.White)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                        DetailAction(Icons.Filled.Dialpad, "Keypad") { onSendToDialpad(item.raw) }
                        DetailAction(Icons.AutoMirrored.Filled.Chat, "WhatsApp") {
                            val i = Intent(Intent.ACTION_VIEW, "https://wa.me/${BdOperator.toInternationalDigits(canonical)}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { context.startActivity(i) }
                        }
                        DetailAction(Icons.Filled.Sms, "Message") { openSms(context, item.raw) }
                        DetailAction(Icons.Filled.ContentCopy, "Copy") {
                            val cm = context.getSystemService(ClipboardManager::class.java)
                            cm?.setPrimaryClip(ClipData.newPlainText("Number", item.raw))
                            Toast.makeText(context, "Copied ${item.raw}", Toast.LENGTH_SHORT).show()
                        }
                    }
                    if (simAccounts.size > 1) {
                        Text(stringResource(R.string.contacts_sim_pin), color = palette.textMuted, style = MaterialTheme.typography.labelMedium)
                        SegmentedChoice(
                            options = listOf<Int?>(null) + simAccounts.map { it.slotIndex },
                            selected = simPins[BdOperator.canonicalKey(item.raw)],
                            label = { slot -> if (slot == null) "Auto" else "SIM $slot" },
                            onSelect = { slot -> onPinSim(item.raw, slot) },
                        )
                    }
                }
            }

            TextButton(
                onClick = {
                    onToggleBlock(contact.primaryNumber)
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                Icon(Icons.Filled.Block, contentDescription = null, tint = palette.danger, modifier = Modifier.size(18.dp))
                Text("  Block or unblock ${PhoneFormat.display(contact.primaryNumber)}", color = palette.danger, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.DetailAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val palette = LocalBdPalette.current
    Column(
        modifier = Modifier
            .weight(1f)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = palette.primary, modifier = Modifier.size(20.dp))
        Text(label, color = palette.textPrimary, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

private fun openSystemEditContact(context: Context, contact: ContactEntry) {
    val uri = if (!contact.lookupKey.isNullOrBlank()) {
        ContactsContract.Contacts.getLookupUri(contact.id, contact.lookupKey)
    } else {
        Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_URI, contact.id.toString())
    }
    val intent = Intent(Intent.ACTION_EDIT).apply {
        setDataAndType(uri, ContactsContract.Contacts.CONTENT_ITEM_TYPE)
        putExtra("finishActivityOnSaveCompleted", true)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}
