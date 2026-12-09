package com.bdlookup.dialer

import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.bdlookup.dialer.telecom.COMMIT_FRACTION
import com.bdlookup.dialer.telecom.SWIPE_TRACK_TAG
import com.bdlookup.dialer.telecom.SwipeAnswerControl
import com.bdlookup.dialer.telecom.SwipeOutcome
import com.bdlookup.dialer.telecom.swipeOutcome
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Drives the real SwipeAnswerControl with synthetic touch input (Robolectric + Compose test).
 * Track is 360dp wide, thumb 72dp → max travel = 144dp each way from the centre.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-xhdpi")
class SwipeAnswerControlTest {
    @get:Rule
    val compose = createComposeRule()

    private var answers = 0
    private var declines = 0

    private fun setUp() {
        compose.setContent {
            SwipeAnswerControl(
                onAnswer = { answers++ },
                onDecline = { declines++ },
                answerColor = Color.Green,
                declineColor = Color.Red,
                trackColor = Color.DarkGray,
                hintColor = Color.Gray,
                modifier = Modifier.width(360.dp),
            )
        }
    }

    /** Swipes from the track centre by [fraction] of the max travel (negative = left). */
    private fun swipeBy(fraction: Float) {
        compose.onNodeWithTag(SWIPE_TRACK_TAG).performTouchInput {
            val maxTravel = (width - 72.dp.toPx()) / 2f
            val start = center
            val end = center.copy(x = center.x + maxTravel * fraction)
            swipe(start, end, durationMillis = 400)
        }
        compose.waitForIdle()
    }

    @Test
    fun swipeRight80Percent_answers() {
        setUp()
        swipeBy(0.80f)
        assertEquals(1, answers)
        assertEquals(0, declines)
    }

    @Test
    fun swipeLeft80Percent_declines() {
        setUp()
        swipeBy(-0.80f)
        assertEquals(0, answers)
        assertEquals(1, declines)
    }

    @Test
    fun shortSwipeSpringsBackWithoutAction() {
        setUp()
        swipeBy(0.45f)
        swipeBy(-0.45f)
        assertEquals(0, answers)
        assertEquals(0, declines)
    }

    @Test
    fun dragStartedAwayFromThumbStillWorks() {
        setUp()
        compose.onNodeWithTag(SWIPE_TRACK_TAG).performTouchInput {
            val maxTravel = (width - 72.dp.toPx()) / 2f
            // Start 30dp left of the thumb, on the track itself.
            val start = center.copy(x = center.x - 30.dp.toPx())
            swipe(start, start.copy(x = start.x + maxTravel * 0.95f + 30.dp.toPx()), durationMillis = 400)
        }
        compose.waitForIdle()
        assertEquals(1, answers)
    }

    @Test
    fun answerFiresOnlyOnce() {
        setUp()
        swipeBy(0.9f)
        swipeBy(0.9f)
        assertEquals(1, answers)
    }

    @Test
    fun outcomeThresholds() {
        assertEquals(SwipeOutcome.ANSWER, swipeOutcome(COMMIT_FRACTION * 100f, 100f))
        assertEquals(SwipeOutcome.DECLINE, swipeOutcome(-COMMIT_FRACTION * 100f, 100f))
        assertEquals(SwipeOutcome.SPRING_BACK, swipeOutcome(49f, 100f))
        assertEquals(SwipeOutcome.SPRING_BACK, swipeOutcome(-49f, 100f))
        assertEquals(SwipeOutcome.SPRING_BACK, swipeOutcome(10f, 0f))
    }
}
