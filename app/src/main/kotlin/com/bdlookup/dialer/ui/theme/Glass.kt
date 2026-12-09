package com.bdlookup.dialer.ui.theme

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape

/**
 * Frosted-glass surfaces (overlays only: in-call controls, sheets, the floating dialpad and nav).
 *
 * Compose can't blur what is *behind* a view, so the glass look is built from two parts:
 *  - backdrops we own (caller photo, contact header) are blurred with `Modifier.blur`, which uses a
 *    RenderEffect on Android 12+ ([supportsBlur]);
 *  - the glass panel itself is a translucent tonal fill with a faint top highlight.
 * On Android 8–11 (no RenderEffect) panels fall back to a solid surface-2 fill so text contrast
 * never depends on what is underneath.
 */
val supportsBlur: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

fun BdPalette.glassFill(strong: Boolean = false): Color = when {
    !supportsBlur -> surfaceVariant
    // "strong" panels float over scrolling text (nav bar, search dock): nearly opaque so nothing
    // underneath competes with their labels.
    isDark -> surface.copy(alpha = if (strong) 0.97f else 0.72f)
    else -> surface.copy(alpha = if (strong) 0.98f else 0.80f)
}

/** Translucent panel over a backdrop (in-call screen, sheets). */
fun Modifier.glass(palette: BdPalette, shape: Shape, strong: Boolean = false): Modifier =
    this
        .clip(shape)
        .background(palette.glassFill(strong))
        .background(
            Brush.verticalGradient(
                listOf(Color.White.copy(alpha = if (palette.isDark) 0.07f else 0.45f), Color.Transparent),
            ),
        )

/** Glass on top of a dark photo / aura backdrop (always light-on-dark, whatever the theme). */
fun Modifier.darkGlass(shape: Shape, alpha: Float = 0.16f): Modifier =
    this
        .clip(shape)
        .background(if (supportsBlur) Color.White.copy(alpha = alpha) else Color(0xFF1B222C))
