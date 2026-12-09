package com.bdlookup.dialer

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the real Daak icon resources (not a copy of the artwork):
 *  - daak_icon_play_512.png: full-bleed 512×512 for the Play listing (visible 72/108 of the layers);
 *  - daak_icon_previews.png: circle / squircle masks, Android 13 themed icon, 24dp status-bar icon.
 * Both are verified like the other goldens, so an accidental icon change fails the build.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h400dp-xhdpi")
class DaakIconScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    /** The adaptive icon's two layers, scaled so the 72dp safe viewport fills [size]. */
    @Composable
    private fun IconLayers(size: Dp, shape: Shape, tag: String? = null) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(shape)
                .then(if (tag != null) Modifier.testTag(tag) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            val full = size * 1.5f
            Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.requiredSize(full))
            Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.requiredSize(full))
        }
    }

    @Test
    fun playStoreIcon512() {
        // 256dp at xhdpi = 512px.
        compose.setContent { IconLayers(256.dp, RoundedCornerShape(0.dp), tag = "play") }
        compose.onNodeWithTag("play").captureRoboImage("src/test/screenshots/daak_icon_play_512.png")
    }

    @Test
    fun launcherPreviews() {
        compose.setContent {
            Column(
                modifier = Modifier.testTag("previews").background(Color(0xFF1B2735)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconLayers(96.dp, CircleShape)
                    IconLayers(96.dp, RoundedCornerShape(32.dp))
                    // Android 13+ themed icon: system-tinted monochrome layer on a tonal disc.
                    Box(
                        modifier = Modifier.size(96.dp).clip(CircleShape).background(Color(0xFFD6E4EE)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            painterResource(R.drawable.ic_launcher_monochrome),
                            null,
                            Modifier.requiredSize(144.dp),
                            colorFilter = ColorFilter.tint(Color(0xFF0B3A57)),
                        )
                    }
                }
                Row(
                    modifier = Modifier.background(Color.Black).padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Status bar: the notification small icon at its real 24dp size, and 2x.
                    Image(painterResource(R.drawable.ic_stat_daak), null, Modifier.size(24.dp))
                    Image(painterResource(R.drawable.ic_stat_daak), null, Modifier.size(48.dp))
                    IconLayers(48.dp, CircleShape)
                    IconLayers(32.dp, CircleShape)
                    Box(Modifier.fillMaxSize())
                }
            }
        }
        compose.onNodeWithTag("previews").captureRoboImage("src/test/screenshots/daak_icon_previews.png")
    }
}
