package com.bdlookup.dialer.ui.dialer

import android.media.AudioManager
import android.media.ToneGenerator
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.AnimatedContent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.Layout
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bdlookup.dialer.R
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.DialerSuggestion
import com.bdlookup.dialer.domain.PhoneFormat
import com.bdlookup.dialer.domain.SimAccountOption
import com.bdlookup.dialer.domain.SuggestionOrigin
import com.bdlookup.dialer.ui.components.ContactAvatar
import com.bdlookup.dialer.ui.components.InfoChip
import com.bdlookup.dialer.ui.theme.BdCallGreen
import com.bdlookup.dialer.ui.theme.BdMotion
import com.bdlookup.dialer.ui.theme.LocalBdPalette
import com.bdlookup.dialer.ui.theme.LocalReduceMotion
import com.bdlookup.dialer.ui.theme.Spacing
import com.bdlookup.dialer.ui.theme.dialNumber
import com.bdlookup.dialer.ui.theme.glass
import com.bdlookup.dialer.ui.theme.numberSmall

const val KEYPAD_SHEET_TAG = "keypad_sheet"
const val CALL_PILL_TAG = "call_pill"

/** Keypad tab: suggestions above, formatted number, and a frosted dialpad sheet that collapses to a pill. */
@Composable
internal fun KeypadTab(state: KeypadUiState, actions: DialerActions) {
    val palette = LocalBdPalette.current
    val context = LocalContext.current
    val reduceMotion = LocalReduceMotion.current

    val toneGenerator = remember { runCatching { ToneGenerator(AudioManager.STREAM_DTMF, 65) }.getOrNull() }
    DisposableEffect(Unit) { onDispose { runCatching { toneGenerator?.release() } } }

    var padExpanded by rememberSaveable { mutableStateOf(true) }
    var tagDialogNumber by rememberSaveable { mutableStateOf<String?>(null) }
    var tagInitialName by rememberSaveable { mutableStateOf("") }

    tagDialogNumber?.let { number ->
        CustomTagDialog(
            number = number,
            initialName = tagInitialName,
            onDismiss = { tagDialogNumber = null },
            onSave = { name, isSpam ->
                actions.saveCustomTag(number, name, isSpam)
                tagDialogNumber = null
            },
        )
    }

    val hasNumber = state.dialedNumber.isNotEmpty()
    val selectedSim = state.simAccounts.firstOrNull { it.id == state.selectedSimId } ?: state.simAccounts.singleOrNull()

    Column(modifier = Modifier.fillMaxSize()) {
        // ---- Upper zone: banners, favourites / suggestions, lookup card, number ----
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Spacing.gutter),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                AnimatedVisibility(visible = state.showFullScreenIntentWarning && !hasNumber) {
                    FullScreenIntentWarning(
                        onFix = { openFullScreenIntentSettings(context) },
                        onDismiss = actions::dismissFullScreenIntentWarning,
                    )
                }
                AnimatedVisibility(visible = !state.isDefaultDialer && !hasNumber) {
                    DefaultDialerBanner(onEnable = actions::requestDefaultDialer)
                }
                AnimatedVisibility(visible = !hasNumber && state.favorites.isNotEmpty()) {
                    FavoritesCarousel(favorites = state.favorites, onCall = { number, name -> actions.smartCall(number, name) })
                }
                AnimatedVisibility(visible = !hasNumber && state.favorites.isEmpty() && state.isDefaultDialer) {
                    KeypadEmptyHint()
                }
                AnimatedVisibility(visible = state.suggestions.isNotEmpty()) {
                    SuggestionCarousel(
                        suggestions = state.suggestions,
                        typed = state.dialedNumber,
                        onCall = { s -> actions.smartCall(s.number, s.displayName) },
                        onPick = { s -> actions.pickNumber(s.number) },
                    )
                }
                if (state.autoLookup !is AutoLookupUiState.Idle) {
                    AutoLookupCard(
                        autoState = state.autoLookup,
                        onRetry = actions::retryLookup,
                        onCopy = { text -> copyToClipboard(context, text) },
                        onWhatsApp = { num -> openWhatsApp(context, num) },
                        onSaveContact = { num, name -> actions.openAddContact(name, num) },
                        onTagNumber = { num, currentName ->
                            tagInitialName = currentName
                            tagDialogNumber = num
                        },
                        onToggleBlock = actions::toggleBlock,
                    )
                }
            }
        }

        // The number stays outside the scrolling zone so it is always visible (even at 200% font).
        NumberDisplay(
            number = state.dialedNumber,
            operator = state.detectedOperator,
            routeLabel = routeLabel(state, selectedSim),
            onTap = { padExpanded = true },
            modifier = Modifier.padding(horizontal = Spacing.gutter),
        )

        // ---- Floating frosted dialpad sheet ----
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.xs)
                .glass(palette, RoundedCornerShape(28.dp))
                .animateContentSize(BdMotion.sheet(reduceMotion))
                .testTag(KEYPAD_SHEET_TAG)
                .padding(horizontal = Spacing.s),
        ) {
            SheetHandle(
                expanded = padExpanded,
                onToggle = { padExpanded = !padExpanded },
                onDrag = { up -> padExpanded = up },
            )
            AnimatedVisibility(
                visible = padExpanded,
                enter = expandVertically(BdMotion.sheet(reduceMotion)) + fadeIn(BdMotion.fade(reduceMotion)),
                exit = shrinkVertically(BdMotion.sheet(reduceMotion)) + fadeOut(BdMotion.fade(reduceMotion, BdMotion.SHORT_MS)),
            ) {
                DialpadGrid(
                    state = state,
                    toneGenerator = toneGenerator,
                    actions = actions,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = Spacing.xs, bottom = Spacing.s),
                horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (padExpanded) {
                    RoundKeyButton(
                        icon = Icons.Filled.PersonAdd,
                        contentDescription = stringResource(R.string.keypad_save_contact),
                        enabled = hasNumber,
                        onClick = { actions.openAddContact("", state.dialedNumber) },
                    )
                } else {
                    RoundKeyButton(
                        icon = Icons.Filled.Dialpad,
                        contentDescription = stringResource(R.string.keypad_show),
                        enabled = true,
                        onClick = { padExpanded = true },
                    )
                }
                CallPill(
                    enabled = hasNumber,
                    sims = state.simAccounts,
                    selectedSim = selectedSim,
                    onCall = { actions.callFromKeypad(state.dialedNumber) },
                    onChooseSim = { actions.chooseSimAndCall(state.dialedNumber) },
                    onToggleSim = { next -> actions.selectSim(next.id) },
                    modifier = Modifier.weight(1f),
                )
                BackspaceButton(
                    enabled = hasNumber,
                    onBackspace = actions::backspace,
                    onClear = actions::clearNumber,
                )
            }
        }
        Spacer(modifier = Modifier.height(Spacing.xs))
    }
}

private fun routeLabel(state: KeypadUiState, sim: SimAccountOption?): String? {
    if (state.dialedNumber.isEmpty()) return null
    state.routeHint?.let { return it }
    sim ?: return null
    val network = sim.operator?.takeIf { it != BdOperator.UNKNOWN }?.displayName ?: sim.carrierName
    return if (network.isNullOrBlank()) "via ${sim.shortLabel}" else "via $network SIM • ${sim.shortLabel}"
}

@Composable
private fun DefaultDialerBanner(onEnable: () -> Unit) {
    val palette = LocalBdPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(palette.primary.copy(alpha = 0.12f))
            .clickable(onClick = onEnable)
            .padding(horizontal = Spacing.m, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Icon(Icons.Filled.VerifiedUser, contentDescription = null, tint = palette.primary)
        Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.banner_default_title), color = palette.textPrimary, style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.banner_default_body), color = palette.textMuted, style = MaterialTheme.typography.bodySmall)
        }
        Text(stringResource(R.string.action_enable), color = palette.primary, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun KeypadEmptyHint() {
    val palette = LocalBdPalette.current
    Text(
        text = stringResource(R.string.keypad_hint),
        color = palette.textMuted,
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.m),
    )
}

/** Big live-formatted number, operator chip and the SIM routing pill under it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NumberDisplay(
    number: String,
    operator: BdOperator,
    routeLabel: String?,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalBdPalette.current
    val formatted = remember(number) { PhoneFormat.display(number) }
    val base = MaterialTheme.typography.dialNumber
    val style = when {
        formatted.length > 18 -> MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum")
        formatted.length > 14 -> MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum")
        else -> base
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onTap)
            .padding(vertical = Spacing.s),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Text(
            text = formatted.ifEmpty { stringResource(R.string.keypad_enter_number) },
            color = if (number.isEmpty()) palette.textMuted else palette.textPrimary,
            style = if (number.isEmpty()) MaterialTheme.typography.titleMedium else style,
            maxLines = 1,
            overflow = TextOverflow.StartEllipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = number.ifEmpty { "No number entered" } },
        )
        if (number.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
            ) {
                if (operator != BdOperator.UNKNOWN) {
                    InfoChip(text = operator.displayName, color = Color(operator.accentHex))
                }
                routeLabel?.let { InfoChip(text = it, color = palette.secondary, icon = Icons.Filled.SimCard) }
            }
        }
    }
}

@Composable
private fun SheetHandle(expanded: Boolean, onToggle: () -> Unit, onDrag: (up: Boolean) -> Unit) {
    val palette = LocalBdPalette.current
    val label = stringResource(if (expanded) R.string.keypad_collapse else R.string.keypad_show)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(28.dp)
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .clickable(onClick = onToggle)
            .pointerInput(Unit) {
                var total = 0f
                detectVerticalDragGestures(
                    onDragStart = { total = 0f },
                    onVerticalDrag = { change, dy ->
                        change.consume()
                        total += dy
                    },
                    onDragEnd = { if (total > 24f) onDrag(false) else if (total < -24f) onDrag(true) },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(40.dp)
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(palette.textMuted.copy(alpha = 0.5f)),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DialpadGrid(
    state: KeypadUiState,
    toneGenerator: ToneGenerator?,
    actions: DialerActions,
) {
    val palette = LocalBdPalette.current
    val view = LocalView.current
    val keys = listOf(
        listOf("1" to "", "2" to "ABC", "3" to "DEF"),
        listOf("4" to "GHI", "5" to "JKL", "6" to "MNO"),
        listOf("7" to "PQRS", "8" to "TUV", "9" to "WXYZ"),
        listOf("*" to "", "0" to "+", "#" to ""),
    )
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        keys.forEach { row ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                row.forEach { (digit, letters) ->
                    val speedDial = state.speedDials[digit]
                    val description = when {
                        speedDial != null -> "$digit, speed dial ${speedDial.displayName}"
                        digit == "0" -> "0, long press for plus"
                        else -> digit
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(60.dp)
                            .clip(RoundedCornerShape(30.dp))
                            .background(palette.surfaceVariant)
                            .semantics { contentDescription = description }
                            .combinedClickable(
                                onLongClickLabel = when {
                                    digit == "0" -> "Add plus"
                                    digit in "1".."9" && speedDial != null -> "Call ${speedDial.displayName}"
                                    digit in "1".."9" -> "Assign speed dial"
                                    else -> null
                                },
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    if (state.dialpadTonesEnabled) playDtmfTone(toneGenerator, digit)
                                    actions.digit(digit)
                                },
                                onLongClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                    if (digit == "0") {
                                        actions.appendPlus()
                                    } else if (digit in "1".."9") {
                                        if (speedDial != null) actions.callFromKeypad(speedDial.number) else actions.editSpeedDial(digit)
                                    }
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(digit, color = palette.textPrimary, style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Normal))
                            if (speedDial != null) {
                                // Speed-dial mini avatar instead of the letters.
                                ContactAvatar(
                                    name = speedDial.displayName,
                                    photoUri = null,
                                    accentColor = palette.primary,
                                    size = 22.dp,
                                    fontSize = 11.sp,
                                )
                            } else if (letters.isNotEmpty()) {
                                Text(letters, color = palette.textMuted, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RoundKeyButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalBdPalette.current
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(60.dp)
            .clip(CircleShape)
            .background(palette.surfaceVariant),
    ) {
        Icon(icon, contentDescription = contentDescription, tint = if (enabled) palette.primary else palette.textMuted.copy(alpha = 0.4f))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BackspaceButton(enabled: Boolean, onBackspace: () -> Unit, onClear: () -> Unit) {
    val palette = LocalBdPalette.current
    val view = LocalView.current
    Box(
        modifier = Modifier
            .size(60.dp)
            .clip(CircleShape)
            .background(palette.surfaceVariant)
            .semantics { contentDescription = "Backspace" }
            .combinedClickable(
                enabled = enabled,
                onLongClickLabel = "Clear number",
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onBackspace()
                },
                onLongClick = onClear,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.AutoMirrored.Filled.Backspace,
            contentDescription = null,
            tint = if (enabled) palette.textPrimary else palette.textMuted.copy(alpha = 0.4f),
        )
    }
}

/**
 * Where the Call label starts inside the pill (pure, unit-tested). The label is centred on the
 * WHOLE pill, nudged [opticalShiftPx] left (the handset glyph reads heavier than the text). If
 * that would run into the SIM capsule (big fonts, long labels), it centres in the space that is
 * left to the right of the capsule instead.
 */
internal fun callLabelStartX(pillWidth: Int, labelWidth: Int, capsuleEnd: Int, gap: Int, opticalShiftPx: Int): Int {
    val centred = (pillWidth - labelWidth) / 2 - opticalShiftPx
    if (capsuleEnd <= 0 || centred >= capsuleEnd + gap) return centred.coerceAtLeast(0)
    val free = pillWidth - capsuleEnd - gap
    return (capsuleEnd + gap + (free - labelWidth) / 2).coerceAtLeast(capsuleEnd + gap)
}

/**
 * Wide call pill: one green button with the Call label optically centred on the whole pill, and
 * (dual SIM) an inset darker capsule on the left that switches SIM. Tap = call (Smart routing /
 * the highlighted SIM), long-press = pick the SIM for this call.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CallPill(
    enabled: Boolean,
    sims: List<SimAccountOption>,
    selectedSim: SimAccountOption?,
    onCall: () -> Unit,
    onChooseSim: () -> Unit,
    onToggleSim: (SimAccountOption) -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val reduceMotion = LocalReduceMotion.current
    val fill = if (enabled) BdCallGreen else BdCallGreen.copy(alpha = 0.45f)
    val callLabel = stringResource(R.string.action_call)
    val density = LocalDensity.current
    val inset = with(density) { 8.dp.roundToPx() }
    val gap = with(density) { 8.dp.roundToPx() }
    val optical = with(density) { 2.dp.roundToPx() }
    val dualSim = sims.size > 1

    Layout(
        modifier = modifier
            .height(60.dp)
            .clip(RoundedCornerShape(30.dp))
            .background(fill)
            .testTag(CALL_PILL_TAG)
            .combinedClickable(
                enabled = enabled,
                onClickLabel = callLabel,
                onLongClickLabel = "Choose SIM",
                onClick = onCall,
                onLongClick = onChooseSim,
            ),
        content = {
            if (dualSim) {
                val current = selectedSim ?: sims.first()
                val next = sims[(sims.indexOf(current) + 1).mod(sims.size)]
                Row(
                    modifier = Modifier
                        .height(44.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color.Black.copy(alpha = 0.22f))
                        .semantics {
                            role = Role.Button
                            contentDescription = "Calling from ${current.shortLabel}"
                            stateDescription = current.label
                        }
                        .clickable(onClickLabel = "Switch to ${next.shortLabel}") {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onToggleSim(next)
                        }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    // Compact on purpose (SIM glyph + slot digit) so the Call label can stay
                    // centred on the whole pill on normal-width phones.
                    Icon(Icons.Filled.SimCard, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    AnimatedContent(
                        targetState = current.slotIndex.toString(),
                        transitionSpec = {
                            if (reduceMotion) {
                                EnterTransition.None togetherWith ExitTransition.None
                            } else {
                                (slideInVertically { it / 2 } + fadeIn()) togetherWith (slideOutVertically { -it / 2 } + fadeOut())
                            }
                        },
                        label = "simLabel",
                    ) { label ->
                        Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Call, contentDescription = null, tint = Color.White)
                Spacer(modifier = Modifier.width(10.dp))
                Text(callLabel, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val capsule = if (dualSim) measurables[0].measure(loose.copy(maxWidth = width / 2)) else null
        val capsuleEnd = capsule?.let { inset + it.width } ?: 0
        val label = measurables.last().measure(loose.copy(maxWidth = (width - capsuleEnd - gap).coerceAtLeast(0)))
        layout(width, height) {
            capsule?.place(inset, (height - capsule.height) / 2)
            label.place(callLabelStartX(width, label.width, capsuleEnd, gap, optical), (height - label.height) / 2)
        }
    }
}

/** Horizontal big-avatar suggestions with the typed digits highlighted. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SuggestionCarousel(
    suggestions: List<DialerSuggestion>,
    typed: String,
    onCall: (DialerSuggestion) -> Unit,
    onPick: (DialerSuggestion) -> Unit,
) {
    val palette = LocalBdPalette.current
    val typedDigits = remember(typed) { typed.filter { it.isDigit() } }
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        contentPadding = PaddingValues(vertical = Spacing.xxs),
    ) {
        items(suggestions, key = { "${it.origin.name}_${it.number}" }) { s ->
            val opColor = Color(s.operator.accentHex)
            val isBangla = remember(s.displayName) { s.displayName.any { it in 'ঀ'..'৿' } }
            val origin = when (s.origin) {
                SuggestionOrigin.CONTACT -> "Contact"
                SuggestionOrigin.CACHE -> "Identified"
                SuggestionOrigin.RECENT -> "Recent"
            }
            Column(
                modifier = Modifier
                    .width(124.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (isBangla) palette.primary.copy(alpha = 0.10f) else palette.surface)
                    .semantics(mergeDescendants = true) {}
                    .combinedClickable(
                        onClickLabel = "Call ${s.displayName}",
                        onLongClickLabel = "Put number on keypad",
                        onClick = { onCall(s) },
                        onLongClick = { onPick(s) },
                    )
                    .padding(Spacing.s),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
            ) {
                ContactAvatar(
                    name = s.displayName,
                    photoUri = s.photoUri,
                    size = 56.dp,
                    fontSize = 20.sp,
                    accentColor = if (s.isSpam) palette.danger else opColor,
                )
                Text(
                    text = s.displayName,
                    color = if (s.isSpam) palette.danger else palette.textPrimary,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = highlightDigits(PhoneFormat.display(s.number), typedDigits, palette.primary),
                    color = palette.textMuted,
                    style = MaterialTheme.typography.numberSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (isBangla) {
                        Icon(Icons.Filled.Translate, contentDescription = "Bangla name match", tint = palette.primary, modifier = Modifier.size(14.dp))
                    }
                    Text(origin, color = palette.textMuted, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Bolds + tints the digits of [formatted] that match the typed digit run (spaces skipped). */
internal fun highlightDigits(formatted: String, typedDigits: String, color: Color): AnnotatedString {
    if (typedDigits.isEmpty()) return AnnotatedString(formatted)
    val digitsOnly = formatted.filter { it.isDigit() }
    var start = digitsOnly.indexOf(typedDigits)
    if (start < 0 && typedDigits.startsWith("880")) start = digitsOnly.indexOf("0" + typedDigits.drop(3))
    if (start < 0 && typedDigits.startsWith("0")) start = digitsOnly.indexOf("880" + typedDigits.drop(1)).let { if (it >= 0) it + 3 else -1 }
    if (start < 0) return AnnotatedString(formatted)
    val end = start + typedDigits.length
    return buildAnnotatedString {
        var digitIndex = 0
        for (ch in formatted) {
            val inMatch = ch.isDigit() && digitIndex in start until end
            if (inMatch) withStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold)) { append(ch) } else append(ch)
            if (ch.isDigit()) digitIndex++
        }
    }
}
