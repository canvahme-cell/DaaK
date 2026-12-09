package com.bdlookup.dialer.telecom

import android.view.HapticFeedbackConstants
import androidx.compose.material3.MaterialTheme
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Outcome of releasing the swipe thumb. Pure function so it is unit-testable. */
enum class SwipeOutcome { ANSWER, DECLINE, SPRING_BACK }

/** Fraction of the half-track the thumb must travel before release commits the action. */
const val COMMIT_FRACTION = 0.75f

fun swipeOutcome(offsetPx: Float, maxTravelPx: Float): SwipeOutcome {
    if (maxTravelPx <= 0f) return SwipeOutcome.SPRING_BACK
    val fraction = offsetPx / maxTravelPx
    return when {
        fraction >= COMMIT_FRACTION -> SwipeOutcome.ANSWER
        fraction <= -COMMIT_FRACTION -> SwipeOutcome.DECLINE
        else -> SwipeOutcome.SPRING_BACK
    }
}

const val SWIPE_TRACK_TAG = "swipe_answer_track"

/**
 * Pocket-safe incoming call control: drag right to Answer, left to Decline.
 *
 * The drag gesture lives on the *stationary* track, so it keeps tracking while the thumb moves
 * (putting the gesture on the offset thumb made its coordinate frame shift under the finger and
 * the drag was lost). A drag can start anywhere on the track. The action fires the moment the
 * finger is released past [COMMIT_FRACTION] — before any animation, so nothing can cancel it.
 * TalkBack users get "Answer call" / "Decline call" accessibility actions.
 */
@Composable
fun SwipeAnswerControl(
    onAnswer: () -> Unit,
    onDecline: () -> Unit,
    answerColor: Color,
    declineColor: Color,
    trackColor: Color,
    hintColor: Color,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val offset = remember { Animatable(0f) }
    var lastDetent by remember { mutableIntStateOf(0) }
    var committed by remember { mutableStateOf(false) }
    val currentOnAnswer by rememberUpdatedState(onAnswer)
    val currentOnDecline by rememberUpdatedState(onDecline)
    val thumbSize = 72.dp

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(88.dp),
        contentAlignment = Alignment.Center,
    ) {
        val maxTravelPx = with(density) { ((maxWidth - thumbSize) / 2).toPx() }.coerceAtLeast(1f)
        val progress = (offset.value / maxTravelPx).coerceIn(-1f, 1f)

        // Stationary track: owns the gesture and the accessibility actions.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(88.dp)
                .testTag(SWIPE_TRACK_TAG)
                .semantics(mergeDescendants = true) {
                    contentDescription = "Incoming call. Swipe right to answer, swipe left to decline."
                    customActions = listOf(
                        CustomAccessibilityAction("Answer call") { currentOnAnswer(); true },
                        CustomAccessibilityAction("Decline call") { currentOnDecline(); true },
                    )
                }
                .pointerInput(maxTravelPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (committed) return@awaitEachGesture
                        val slopChange = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                            ?: return@awaitEachGesture
                        scope.launch { offset.stop() }
                        // Thumb follows the finger's absolute distance from touch-down (touch slop
                        // included), tracked synchronously instead of reading Animatable back.
                        val baseOffset = offset.value
                        var dragPx = baseOffset
                        lastDetent = 0

                        fun moveTo(fingerX: Float) {
                            dragPx = (baseOffset + fingerX - down.position.x).coerceIn(-maxTravelPx, maxTravelPx)
                            val target = dragPx
                            scope.launch { offset.snapTo(target) }
                            val detent = (abs(target) / maxTravelPx * 4).toInt().coerceAtMost(3)
                            if (detent > lastDetent) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            lastDetent = detent
                        }

                        moveTo(slopChange.position.x)
                        val completed = horizontalDrag(slopChange.id) { change ->
                            change.consume()
                            moveTo(change.position.x)
                        }
                        lastDetent = 0
                        if (!completed) {
                            scope.launch { offset.animateTo(0f) }
                            return@awaitEachGesture
                        }
                        when (swipeOutcome(dragPx, maxTravelPx)) {
                            SwipeOutcome.ANSWER -> {
                                committed = true
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                currentOnAnswer() // fire first: the animation below is cosmetic
                                scope.launch { offset.animateTo(maxTravelPx, spring(stiffness = Spring.StiffnessMedium)) }
                            }
                            SwipeOutcome.DECLINE -> {
                                committed = true
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                currentOnDecline()
                                scope.launch { offset.animateTo(-maxTravelPx, spring(stiffness = Spring.StiffnessMedium)) }
                            }
                            SwipeOutcome.SPRING_BACK -> scope.launch {
                                offset.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow))
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(76.dp)
                    .clip(RoundedCornerShape(38.dp))
                    .background(trackColor)
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f).graphicsLayer { alpha = 1f - progress.coerceAtLeast(0f) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = declineColor, modifier = Modifier.size(18.dp))
                    Text(" Decline", color = declineColor, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                Row(
                    modifier = Modifier.weight(1f).graphicsLayer { alpha = 1f + progress.coerceAtMost(0f) },
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Answer ", color = answerColor, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = answerColor, modifier = Modifier.size(18.dp))
                }
            }

            // Purely visual thumb: offset is applied only for drawing, it handles no input.
            val thumbColor = when {
                progress > 0.05f -> answerColor
                progress < -0.05f -> declineColor
                else -> Color.White
            }
            Box(
                modifier = Modifier
                    .offset { IntOffset(offset.value.roundToInt(), 0) }
                    .size(thumbSize)
                    .clip(CircleShape)
                    .background(thumbColor),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (progress < -0.05f) Icons.Filled.CallEnd else Icons.Filled.Call,
                    contentDescription = null,
                    tint = if (progress > 0.05f || progress < -0.05f) Color.White else Color(0xFF0B0F14),
                    modifier = Modifier.size(30.dp),
                )
            }
        }
    }
}
