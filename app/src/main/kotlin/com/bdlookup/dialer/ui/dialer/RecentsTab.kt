package com.bdlookup.dialer.ui.dialer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import com.bdlookup.dialer.domain.CallBackFilter
import com.bdlookup.dialer.ui.theme.BdMotion
import com.bdlookup.dialer.ui.theme.LocalReduceMotion
import com.bdlookup.dialer.ui.theme.glass
import kotlinx.coroutines.delay
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.bdlookup.dialer.R
import com.bdlookup.dialer.domain.CallDirection
import com.bdlookup.dialer.domain.CallLogEntry
import com.bdlookup.dialer.domain.RecentCallGroup
import com.bdlookup.dialer.domain.RecentsGrouping
import com.bdlookup.dialer.domain.RecentsSections
import com.bdlookup.dialer.domain.SwipeLeftAction
import com.bdlookup.dialer.domain.TrustLevel
import com.bdlookup.dialer.domain.UnreturnedCalls
import com.bdlookup.dialer.ui.components.ContactAvatar
import com.bdlookup.dialer.ui.components.LocalClock
import com.bdlookup.dialer.ui.components.StatusDot
import com.bdlookup.dialer.ui.components.SwipeActionRow
import com.bdlookup.dialer.ui.components.SwipeRowAction
import com.bdlookup.dialer.ui.theme.BdCallGreen
import com.bdlookup.dialer.ui.theme.LocalBdPalette
import com.bdlookup.dialer.ui.theme.Spacing
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed interface RecentsRow {
    data class Day(val label: String) : RecentsRow
    data class Call(val group: RecentCallGroup) : RecentsRow
}

@Composable
internal fun RecentsTab(state: RecentsUiState, actions: DialerActions) {
    val palette = LocalBdPalette.current
    val context = LocalContext.current

    if (!state.hasCallLogPermission) {
        PermissionEmptyCard(
            title = stringResource(R.string.recents_permission_title),
            subtitle = stringResource(R.string.recents_permission_body),
            buttonLabel = stringResource(R.string.action_grant),
            onAction = actions::requestPermissions,
        )
        return
    }

    val clock = LocalClock.current
    val source = state.recentsSearchResults ?: state.recents
    val isSearching = state.recentsSearchResults != null
    val unreturned = remember(state.recents, state.handledMissed, state.blockedNumbers) {
        UnreturnedCalls.compute(state.recents, state.handledMissed, clock(), state.blockedNumbers)
    }
    val rows = remember(source, state.recentsFilter, state.resolvedRecentsMap, unreturned) {
        val filtered = when (state.recentsFilter) {
            RecentsFilter.CALL_BACK -> CallBackFilter.apply(source, unreturned)
            else -> source.filter { entry ->
                when (state.recentsFilter) {
                    RecentsFilter.MISSED -> entry.direction == CallDirection.MISSED || entry.direction == CallDirection.REJECTED
                    RecentsFilter.INCOMING -> entry.direction == CallDirection.INCOMING
                    RecentsFilter.OUTGOING -> entry.direction == CallDirection.OUTGOING
                    RecentsFilter.UNKNOWN -> {
                        val cached = entry.normalizedNumber?.let { state.resolvedRecentsMap[it] }
                        entry.cachedOrContactName == null && cached == null
                    }
                    else -> true
                }
            }
        }
        RecentsSections.sectionize(RecentsGrouping.group(filtered), { it.latest.timestampMs }, clock())
            .flatMap { (label, groups) -> listOf(RecentsRow.Day(label)) + groups.map { RecentsRow.Call(it) } }
    }
    val showStrip = !isSearching && unreturned.isNotEmpty() &&
        (state.recentsFilter == RecentsFilter.ALL || state.recentsFilter == RecentsFilter.MISSED)
    var stripExpanded by rememberSaveable { mutableStateOf(false) }
    var undoCount by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(undoCount) {
        if (undoCount > 0) {
            delay(5_000L)
            undoCount = 0
        }
    }
    val timeFormat = remember { SimpleDateFormat("h:mm a", Locale.getDefault()) }

    fun nameOf(entry: CallLogEntry): String =
        entry.cachedOrContactName ?: entry.normalizedNumber?.let { state.resolvedRecentsMap[it]?.name } ?: entry.number

    // Filter chips; "Call back · N" appears while there is anything to call back (or it is selected).
    val chipFilters = buildList {
        add(RecentsFilter.ALL)
        if (unreturned.isNotEmpty() || state.recentsFilter == RecentsFilter.CALL_BACK) add(RecentsFilter.CALL_BACK)
        addAll(listOf(RecentsFilter.MISSED, RecentsFilter.INCOMING, RecentsFilter.OUTGOING, RecentsFilter.UNKNOWN))
    }

    FloatingDockScaffold(
        query = state.recentsSearchQuery,
        onQueryChange = actions::searchRecents,
        placeholder = stringResource(R.string.recents_search_hint),
        onOpenDialpad = { actions.selectTab(DialerTab.KEYPAD) },
        chips = {
            chipFilters.forEach { filter ->
                DockChip(
                    label = if (filter == RecentsFilter.CALL_BACK) "Call back \u00b7 ${unreturned.size}" else filter.label,
                    selected = state.recentsFilter == filter,
                    onClick = { actions.setRecentsFilter(filter) },
                )
            }
        },
    ) { bottomPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = Spacing.gutter, end = Spacing.gutter, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            if (undoCount > 0) {
                item(key = "undo_handled") {
                    UndoBar(
                        text = if (undoCount == 1) "Marked 1 as handled" else "Marked $undoCount as handled",
                        onUndo = {
                            actions.undoMarkAllHandled()
                            undoCount = 0
                        },
                    )
                }
            }
            if (showStrip) {
                item(key = "needs_call_back") {
                    NeedsCallBackLane(
                        items = unreturned,
                        nameFor = ::nameOf,
                        expanded = stripExpanded,
                        onToggleExpanded = { stripExpanded = !stripExpanded },
                        onCall = { entry, name -> actions.smartCall(entry.number, name) },
                        onDone = actions::markMissedHandled,
                        onDoneAll = {
                            undoCount = unreturned.size
                            actions.markAllMissedHandled(unreturned.map { it.latestMissed.number })
                            stripExpanded = false
                        },
                    )
                }
            }
            items(
                items = rows,
                key = { row ->
                    when (row) {
                        is RecentsRow.Day -> "day_${row.label}"
                        is RecentsRow.Call -> row.group.key
                    }
                },
            ) { row ->
                when (row) {
                    is RecentsRow.Day -> Text(
                        text = row.label,
                        color = palette.textMuted,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(start = Spacing.xxs, top = Spacing.s, bottom = Spacing.xxs),
                    )
                    is RecentsRow.Call -> RecentCallRow(
                        group = row.group,
                        state = state,
                        displayName = nameOf(row.group.latest),
                        timeLabel = timeFormat.format(Date(row.group.latest.timestampMs)),
                        onCall = actions::smartCall,
                        onSwipeLeft = { number ->
                            when (state.swipeLeftAction) {
                                SwipeLeftAction.WHATSAPP -> openWhatsApp(context, number)
                                SwipeLeftAction.MESSAGE -> openSms(context, number)
                            }
                        },
                        onIdentify = actions::identifyRecent,
                        onOpen = actions::openNumberHistory,
                    )
                }
            }
            if (!isSearching && state.canLoadMoreRecents && state.recentsFilter != RecentsFilter.CALL_BACK) {
                item(key = "load_more") {
                    OutlinedButton(
                        onClick = actions::loadMoreRecents,
                        enabled = !state.isLoadingMoreRecents,
                        modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.xs),
                    ) {
                        if (state.isLoadingMoreRecents) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Text(stringResource(R.string.recents_load_older))
                        }
                    }
                }
            }
            if (rows.isEmpty()) {
                item(key = "empty") {
                    Text(
                        text = if (isSearching) "No calls match \"${state.recentsSearchQuery}\"" else stringResource(R.string.recents_empty),
                        color = palette.textMuted,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(Spacing.xl),
                    )
                }
            }
        }
    }
}

@Composable
private fun UndoBar(text: String, onUndo: () -> Unit) {
    val palette = LocalBdPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(palette.textPrimary)
            .padding(start = Spacing.m, end = Spacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = palette.background, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        TextButton(onClick = onUndo) { Text("Undo", color = palette.primary.takeIf { !palette.isDark } ?: palette.background, style = MaterialTheme.typography.labelLarge) }
    }
}

@Composable
private fun RecentCallRow(
    group: RecentCallGroup,
    state: RecentsUiState,
    displayName: String,
    timeLabel: String,
    onCall: (number: String, displayName: String?) -> Unit,
    onSwipeLeft: (number: String) -> Unit,
    onIdentify: (String) -> Unit,
    onOpen: (number: String, displayName: String, photoUri: String?) -> Unit,
) {
    val palette = LocalBdPalette.current
    val entry = group.latest
    val cachedIdentity = entry.normalizedNumber?.let { state.resolvedRecentsMap[it] }
    val photo = entry.photoUri ?: cachedIdentity?.photoUri
    val isUnidentified = entry.cachedOrContactName == null && cachedIdentity == null && entry.normalizedNumber != null
    val isResolving = entry.normalizedNumber != null && state.resolvingRecentNumber == entry.normalizedNumber
    val operator = cachedIdentity?.operator ?: entry.operator
    val missed = entry.direction == CallDirection.MISSED || entry.direction == CallDirection.REJECTED || entry.direction == CallDirection.BLOCKED
    val (dirIcon, dirColor, dirLabel) = when (entry.direction) {
        CallDirection.INCOMING -> Triple(Icons.AutoMirrored.Filled.CallReceived, palette.secondary, "Incoming")
        CallDirection.OUTGOING -> Triple(Icons.AutoMirrored.Filled.CallMade, palette.primary, "Outgoing")
        CallDirection.MISSED -> Triple(Icons.AutoMirrored.Filled.CallMissed, palette.danger, "Missed")
        CallDirection.REJECTED -> Triple(Icons.AutoMirrored.Filled.CallMissed, palette.danger, "Declined")
        CallDirection.BLOCKED -> Triple(Icons.AutoMirrored.Filled.CallMissed, palette.danger, "Blocked")
    }
    val trustColor = when (cachedIdentity?.trustLevel) {
        TrustLevel.TRUSTWORTHY -> palette.success
        TrustLevel.SUSPICIOUS -> palette.warning
        TrustLevel.HIGH_RISK, TrustLevel.BLOCKED -> palette.danger
        null -> null
    }
    val leftAction = when (state.swipeLeftAction) {
        SwipeLeftAction.WHATSAPP -> SwipeRowAction("WhatsApp ${displayName}", Icons.AutoMirrored.Filled.Chat, Color(0xFF128C7E)) { onSwipeLeft(entry.number) }
        SwipeLeftAction.MESSAGE -> SwipeRowAction("Message ${displayName}", Icons.Filled.Sms, palette.primary) { onSwipeLeft(entry.number) }
    }

    SwipeActionRow(
        startAction = SwipeRowAction("Call $displayName", Icons.Filled.Call, BdCallGreen) { onCall(entry.number, displayName) },
        endAction = leftAction,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(palette.surface)
                .clickable(onClickLabel = "Open call history") { onOpen(entry.number, displayName, photo) }
                .padding(start = Spacing.s, top = Spacing.s, bottom = Spacing.s, end = Spacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.size(46.dp)) {
                ContactAvatar(name = displayName, photoUri = photo, accentColor = Color(operator.accentHex), size = 44.dp)
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(palette.surface),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(dirIcon, contentDescription = dirLabel, tint = dirColor, modifier = Modifier.size(13.dp))
                }
            }
            Spacer(modifier = Modifier.width(Spacing.s))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = displayName,
                        color = if (missed) palette.danger else palette.textPrimary,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (group.count > 1) {
                        Text("(${group.count})", color = palette.textMuted, style = MaterialTheme.typography.titleSmall)
                    }
                    trustColor?.let {
                        StatusDot(color = it, modifier = Modifier.semantics { contentDescription = cachedIdentity?.trustLevel?.label ?: "" })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (operator.code.isNotBlank() && operator != com.bdlookup.dialer.domain.BdOperator.UNKNOWN) {
                        StatusDot(color = Color(operator.accentHex), size = 6.dp)
                        Text(operator.code, color = palette.textMuted, style = MaterialTheme.typography.bodySmall)
                    }
                    entry.simSlotLabel?.takeIf { it.isNotBlank() }?.let {
                        Text("• $it", color = palette.textMuted, style = MaterialTheme.typography.bodySmall)
                    }
                    Text(
                        text = "• $timeLabel",
                        color = palette.textMuted,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                    )
                }
            }
            when {
                isResolving -> CircularProgressIndicator(
                    modifier = Modifier.padding(horizontal = Spacing.s).size(20.dp),
                    strokeWidth = 2.dp,
                    color = palette.primary,
                )
                isUnidentified -> Text(
                    text = stringResource(R.string.recents_identify),
                    color = palette.primary,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onIdentify(entry.number) }
                        .padding(horizontal = Spacing.s, vertical = 14.dp),
                )
            }
            IconButton(onClick = { onCall(entry.number, displayName) }) {
                Icon(Icons.Filled.Call, contentDescription = "Call $displayName", tint = palette.success)
            }
        }
    }
}

const val SEARCH_DOCK_TAG = "search_dock"
const val DOCK_FAB_TAG = "dock_dialpad"

/** 36dp-tall tonal filter chip (48dp touch target) used inside the floating dock. */
@Composable
internal fun DockChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalBdPalette.current
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .semantics { this.selected = selected; role = Role.Tab }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) palette.onPrimary else palette.textPrimary,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(18.dp))
                .background(if (selected) palette.primary else palette.surfaceVariant)
                .padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

/**
 * Recents / Contacts layout with a floating glass dock at the bottom: optional chips row, a slim
 * 48dp search pill, and the 56dp dialpad button floating over the dock's top-right corner.
 * Scrolling down shrinks the dock to just the dialpad button; scrolling up brings it back.
 * Tapping search hides the chips and shows Cancel. [content] gets the bottom padding to use.
 */
@Composable
internal fun FloatingDockScaffold(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    onOpenDialpad: () -> Unit,
    chips: (@Composable RowScope.() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (bottomPadding: androidx.compose.ui.unit.Dp) -> Unit,
) {
    val palette = LocalBdPalette.current
    val reduceMotion = LocalReduceMotion.current
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    var hidden by remember { mutableStateOf(false) }
    val searching = focused || query.isNotEmpty()
    val collapsed = hidden && !searching

    val scrollWatcher = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -8f) hidden = true else if (available.y > 8f) hidden = false
                return Offset.Zero
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().nestedScroll(scrollWatcher)) {
        // Dialpad FAB floats smoothly above the glass dock and glides in sync as the dock hides/shows on scroll.
        val hasChips = chips != null
        val density = LocalDensity.current
        val initialDockPx = with(density) { (if (hasChips) 108.dp else 64.dp).roundToPx() }
        val gapPx = with(density) { Spacing.s.roundToPx() }
        var dockHeightPx by remember(hasChips) { mutableIntStateOf(initialDockPx) }
        val fabOffsetY by animateIntAsState(
            targetValue = if (collapsed) 0 else -(dockHeightPx + gapPx),
            animationSpec = BdMotion.sheet(reduceMotion),
            label = "DialpadFabOffset",
        )
        content(if (hasChips) 192.dp else 148.dp)

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = Spacing.s, vertical = Spacing.xs),
        ) {
            AnimatedVisibility(
                visible = !collapsed,
                enter = slideInVertically(BdMotion.sheet(reduceMotion)) { it } + fadeIn(BdMotion.fade(reduceMotion)),
                exit = slideOutVertically(BdMotion.sheet(reduceMotion)) { it } + fadeOut(BdMotion.fade(reduceMotion, BdMotion.SHORT_MS)),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onSizeChanged { if (it.height > 0) dockHeightPx = it.height }
                        .shadow(10.dp, RoundedCornerShape(28.dp), clip = false, ambientColor = Color.Black.copy(alpha = 0.25f))
                        .glass(palette, RoundedCornerShape(28.dp), strong = true)
                        .testTag(SEARCH_DOCK_TAG)
                        .padding(Spacing.xs),
                ) {
                    if (chips != null) {
                        AnimatedVisibility(visible = !searching) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = Spacing.xxs),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                content = chips,
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xxs),
                    ) {
                        BasicTextField(
                            value = query,
                            onValueChange = onQueryChange,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = palette.textPrimary),
                            cursorBrush = SolidColor(palette.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                            modifier = Modifier
                                .weight(1f)
                                .onFocusChanged { focused = it.isFocused }
                                .semantics { contentDescription = placeholder },
                            decorationBox = { field ->
                                Row(
                                    modifier = Modifier
                                        .height(48.dp)
                                        .clip(RoundedCornerShape(24.dp))
                                        .background(palette.surfaceVariant.copy(alpha = 0.7f))
                                        .padding(start = 14.dp, end = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Filled.Search, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(20.dp))
                                    Box(modifier = Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                        if (query.isEmpty()) {
                                            Text(placeholder, color = palette.textMuted, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        field()
                                    }
                                    if (query.isNotEmpty()) {
                                        IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(40.dp)) {
                                            Icon(Icons.Filled.Close, contentDescription = "Clear search", tint = palette.textMuted, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            },
                        )
                        if (searching) {
                            TextButton(onClick = {
                                onQueryChange("")
                                focusManager.clearFocus()
                            }) { Text("Cancel") }
                        } else {
                            actions()
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = !searching,
                enter = scaleIn(BdMotion.emphasis(reduceMotion), initialScale = 0.8f) + fadeIn(BdMotion.fade(reduceMotion)),
                exit = scaleOut(BdMotion.fade(reduceMotion, BdMotion.SHORT_MS), targetScale = 0.8f) + fadeOut(BdMotion.fade(reduceMotion, BdMotion.SHORT_MS)),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = Spacing.xs)
                    .offset { IntOffset(0, fabOffsetY) },
            ) {
                FloatingActionButton(
                    onClick = onOpenDialpad,
                    containerColor = palette.primary,
                    contentColor = palette.onPrimary,
                    shape = CircleShape,
                    modifier = Modifier
                        .size(56.dp)
                        .testTag(DOCK_FAB_TAG),
                ) {
                    Icon(Icons.Filled.Dialpad, contentDescription = stringResource(R.string.keypad_open))
                }
            }
        }
    }
}

internal fun openSms(context: Context, rawNumber: String) {
    val intent = Intent(Intent.ACTION_SENDTO, "smsto:$rawNumber".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
