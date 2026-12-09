package com.bdlookup.dialer.ui.components

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.bdlookup.dialer.ui.theme.BdMotion
import com.bdlookup.dialer.ui.theme.LocalBdPalette
import com.bdlookup.dialer.ui.theme.LocalReduceMotion
import com.bdlookup.dialer.ui.theme.glass
import com.bdlookup.dialer.ui.theme.supportsBlur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------------------------
// Floating pill navigation bar
// ---------------------------------------------------------------------------------------------

@Immutable
data class PillNavItem(val label: String, val icon: ImageVector)

const val PILL_NAV_TAG = "pill_nav"

/**
 * Floating pill bottom bar with a sliding indicator. Each item is a ≥56dp tall tab
 * (TalkBack: role Tab + selected). Sits above the gesture-navigation inset (caller pads).
 */
@Composable
fun FloatingPillNavBar(
    items: List<PillNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalBdPalette.current
    val reduceMotion = LocalReduceMotion.current
    val shape = RoundedCornerShape(32.dp)
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .shadow(elevation = 12.dp, shape = shape, clip = false, ambientColor = Color.Black.copy(alpha = 0.3f))
            .glass(palette, shape, strong = true)
            .padding(6.dp),
    ) {
        val itemWidth = maxWidth / items.size.coerceAtLeast(1)
        val indicatorOffset by animateDpAsState(
            targetValue = itemWidth * selectedIndex,
            animationSpec = BdMotion.emphasis(reduceMotion),
            label = "navIndicator",
        )
        Box(
            modifier = Modifier
                .offset { IntOffset(indicatorOffset.roundToPx(), 0) }
                .width(itemWidth)
                .height(56.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(palette.primary.copy(alpha = if (palette.isDark) 0.20f else 0.14f)),
        )
        Row(modifier = Modifier.fillMaxWidth()) {
            items.forEachIndexed { index, item ->
                val selected = index == selectedIndex
                val tint = if (selected) palette.primary else palette.textMuted
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .semantics {
                            role = Role.Tab
                            this.selected = selected
                        }
                        .clickable { onSelect(index) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(item.icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
                    Text(
                        text = item.label,
                        color = tint,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Swipe-to-act row (Recents)
// ---------------------------------------------------------------------------------------------

@Immutable
data class SwipeRowAction(
    val label: String,
    val icon: ImageVector,
    val color: Color,
    val onTrigger: () -> Unit,
)

enum class SwipeRowOutcome { START, END, NONE }

/** Fraction of the row width a drag must reach for release to trigger the action. */
const val SWIPE_ROW_THRESHOLD = 0.30f

/** Pure: positive offset = dragged right (start action), negative = left (end action). */
fun swipeRowOutcome(offsetPx: Float, widthPx: Float): SwipeRowOutcome {
    if (widthPx <= 0f) return SwipeRowOutcome.NONE
    val fraction = offsetPx / widthPx
    return when {
        fraction >= SWIPE_ROW_THRESHOLD -> SwipeRowOutcome.START
        fraction <= -SWIPE_ROW_THRESHOLD -> SwipeRowOutcome.END
        else -> SwipeRowOutcome.NONE
    }
}

private fun View.confirmHaptic() {
    performHapticFeedback(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS,
    )
}

/**
 * Row that reveals [startAction] when dragged right and [endAction] when dragged left. The action
 * fires on release past [SWIPE_ROW_THRESHOLD] and the row springs back (it never disappears).
 * A detent tick plays when crossing the threshold. TalkBack gets both as custom actions.
 */
@Composable
fun SwipeActionRow(
    startAction: SwipeRowAction,
    endAction: SwipeRowAction,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(20.dp),
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val reduceMotion = LocalReduceMotion.current
    val offset = remember { Animatable(0f) }
    val currentStart by rememberUpdatedState(startAction)
    val currentEnd by rememberUpdatedState(endAction)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction(currentStart.label) { currentStart.onTrigger(); true },
                    CustomAccessibilityAction(currentEnd.label) { currentEnd.onTrigger(); true },
                )
            },
    ) {
        val widthPx = with(LocalDensity.current) { maxWidth.toPx() }.coerceAtLeast(1f)
        val currentWidth by rememberUpdatedState(widthPx)
        val progress = offset.value / widthPx
        val revealed = if (progress >= 0f) currentStart else currentEnd
        val armed = abs(progress) >= SWIPE_ROW_THRESHOLD

        // Revealed action underneath.
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(shape)
                .background(revealed.color.copy(alpha = if (armed) 1f else 0.55f * (abs(progress) / SWIPE_ROW_THRESHOLD).coerceIn(0f, 1f))),
            contentAlignment = if (progress >= 0f) Alignment.CenterStart else Alignment.CenterEnd,
        ) {
            if (abs(progress) > 0.02f) {
                Row(
                    modifier = Modifier.padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(revealed.icon, contentDescription = null, tint = Color.White)
                    Text(revealed.label, color = Color.White, style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        Box(
            modifier = Modifier
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .pointerInput(Unit) {
                    var wasArmed = false
                    var dragPx = 0f
                    detectHorizontalDragGestures(
                        onDragStart = {
                            wasArmed = false
                            dragPx = offset.value
                        },
                        onHorizontalDrag = { change, delta ->
                            change.consume()
                            dragPx = (dragPx + delta).coerceIn(-currentWidth * 0.6f, currentWidth * 0.6f)
                            val target = dragPx
                            scope.launch { offset.snapTo(target) }
                            val nowArmed = abs(target) / currentWidth >= SWIPE_ROW_THRESHOLD
                            if (nowArmed != wasArmed) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            wasArmed = nowArmed
                        },
                        onDragEnd = {
                            when (swipeRowOutcome(dragPx, currentWidth)) {
                                SwipeRowOutcome.START -> { view.confirmHaptic(); currentStart.onTrigger() }
                                SwipeRowOutcome.END -> { view.confirmHaptic(); currentEnd.onTrigger() }
                                SwipeRowOutcome.NONE -> Unit
                            }
                            scope.launch { offset.animateTo(0f, BdMotion.sheet(reduceMotion)) }
                        },
                        onDragCancel = { scope.launch { offset.animateTo(0f, BdMotion.sheet(reduceMotion)) } },
                    )
                },
        ) {
            content()
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Backdrops for "The Moment" (incoming / in-call) and contact headers
// ---------------------------------------------------------------------------------------------

/**
 * Full-bleed caller photo, blurred with RenderEffect on Android 12+. Below that the photo is
 * shown unblurred under a much heavier scrim (solid fallback) so foreground text stays legible.
 * Returns nothing visible when there is no photo; draw an [OperatorAura] underneath as well.
 */
@Composable
fun BlurredPhotoBackdrop(photoUri: String?, modifier: Modifier = Modifier, blurRadius: Dp = 56.dp) {
    if (photoUri.isNullOrBlank()) return
    val context = LocalContext.current
    val bitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(initialValue = null, photoUri) {
        value = withContext(Dispatchers.IO) {
            runCatching { readPhotoBytes(context, photoUri.toUri())?.let { decodeSampled(it, 256) }?.asImageBitmap() }.getOrNull()
        }
    }
    val image = bitmap ?: return
    Box(modifier = modifier.fillMaxSize()) {
        Image(
            bitmap = image,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .then(if (supportsBlur) Modifier.blur(blurRadius) else Modifier),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = if (supportsBlur) 0.45f else 0.78f)),
        )
    }
}

/**
 * Slow radial glow in the caller's operator colour (red for spam). Pulses gently while
 * [animate] is true; static when reduce-motion is on or the call is no longer ringing.
 */
@Composable
fun OperatorAura(color: Color, animate: Boolean, modifier: Modifier = Modifier) {
    val reduceMotion = LocalReduceMotion.current
    val pulse = if (animate && !reduceMotion) {
        val transition = rememberInfiniteTransition(label = "aura")
        transition.animateFloat(
            initialValue = 0.82f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Reverse),
            label = "auraPulse",
        ).value
    } else {
        0.92f
    }
    Canvas(modifier = modifier.fillMaxSize()) {
        val center = Offset(size.width / 2f, size.height * 0.30f)
        val radius = size.maxDimension * 0.62f * pulse
        drawRect(Color(0xFF05070A))
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(color.copy(alpha = 0.55f * pulse), color.copy(alpha = 0.16f), Color.Transparent),
                center = center,
                radius = radius,
            ),
            radius = radius,
            center = center,
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(color.copy(alpha = 0.22f), Color.Transparent),
                center = Offset(size.width * 0.85f, size.height * 0.95f),
                radius = size.maxDimension * 0.5f,
            ),
            radius = size.maxDimension * 0.5f,
            center = Offset(size.width * 0.85f, size.height * 0.95f),
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Small building blocks
// ---------------------------------------------------------------------------------------------

/** Sentence-case section title (replaces the old ALL-CAPS overlines). */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    val palette = LocalBdPalette.current
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 32.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = palette.textMuted, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

/** Compact tonal chip (operator / SIM / status). Colour is for the chip, never body text. */
@Composable
fun InfoChip(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    onDark: Boolean = false,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(color.copy(alpha = if (onDark) 0.28f else 0.14f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = if (onDark) Color.White else color, modifier = Modifier.size(14.dp))
        Text(
            text = text,
            color = if (onDark) Color.White else LocalBdPalette.current.textPrimary,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
    }
}

/** Small coloured dot (trust level / unread). */
@Composable
fun StatusDot(color: Color, modifier: Modifier = Modifier, size: Dp = 8.dp) {
    Box(modifier = modifier.size(size).clip(CircleShape).background(color))
}

@Composable
fun VSpace(height: Dp) = Spacer(modifier = Modifier.height(height))
