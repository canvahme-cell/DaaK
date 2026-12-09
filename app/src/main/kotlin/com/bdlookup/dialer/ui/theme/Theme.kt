package com.bdlookup.dialer.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.bdlookup.dialer.domain.ThemeMode

/** App colour tokens. Screens read these via [LocalBdPalette] (Material components use the scheme). */
@Immutable
data class BdPalette(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val primary: Color,
    /** Text / icon colour on top of [primary] backgrounds. */
    val onPrimary: Color,
    val secondary: Color,
    val textPrimary: Color,
    val textMuted: Color,
    val border: Color,
    val danger: Color = BdDanger,
    val warning: Color = BdWarning,
    val success: Color = BdSuccess,
    /** Third tonal level (pressed keys, chips on surfaceVariant). Separation is tonal, not bordered. */
    val surfaceHigh: Color = surfaceVariant,
)

/** Midnight: AMOLED true-black night theme. */
val MidnightPalette = BdPalette(
    isDark = true,
    background = NightBackground,
    surface = NightSurface,
    surfaceVariant = NightSurfaceVariant,
    primary = NightPrimary,
    onPrimary = NightOnPrimary,
    secondary = NightSecondary,
    textPrimary = NightTextPrimary,
    textMuted = NightTextMuted,
    border = NightBorder,
    surfaceHigh = NightSurfaceHigh,
)

/** Paper: warm, low-glare day theme. */
val PaperPalette = BdPalette(
    isDark = false,
    background = DayBackground,
    surface = DaySurface,
    surfaceVariant = DaySurfaceVariant,
    primary = DayPrimary,
    onPrimary = DayOnPrimary,
    secondary = DaySecondary,
    textPrimary = DayTextPrimary,
    textMuted = DayTextMuted,
    border = DayBorder,
    surfaceHigh = DaySurfaceHigh,
)

val LocalBdPalette = staticCompositionLocalOf { MidnightPalette }

private fun BdPalette.toColorScheme(): ColorScheme = if (isDark) {
    darkColorScheme(
        primary = primary, onPrimary = onPrimary,
        secondary = secondary, onSecondary = NightOnPrimary,
        background = background, onBackground = textPrimary,
        surface = surface, onSurface = textPrimary,
        surfaceVariant = surfaceVariant, onSurfaceVariant = textMuted,
        outline = textMuted, outlineVariant = border,
        error = danger,
    )
} else {
    lightColorScheme(
        primary = primary, onPrimary = onPrimary,
        secondary = secondary, onSecondary = Color.White,
        background = background, onBackground = textPrimary,
        surface = surface, onSurface = textPrimary,
        surfaceVariant = surfaceVariant, onSurfaceVariant = textMuted,
        outline = textMuted, outlineVariant = border,
        error = danger,
    )
}

/** Material You: build the app tokens from the wallpaper-derived scheme (Android 12+). */
private fun ColorScheme.toPalette(isDark: Boolean): BdPalette = BdPalette(
    isDark = isDark,
    background = if (isDark) Color.Black else background,
    surface = surface,
    surfaceVariant = surfaceVariant,
    primary = primary,
    onPrimary = onPrimary,
    secondary = secondary,
    textPrimary = onSurface,
    textMuted = onSurfaceVariant,
    border = outlineVariant.copy(alpha = 0.6f),
    surfaceHigh = surfaceContainerHigh,
)

@Composable
fun BDDialerProTheme(
    themeMode: ThemeMode = ThemeMode.NIGHT,
    dynamicColor: Boolean = false,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val useDark = when (themeMode) {
        ThemeMode.NIGHT -> true
        ThemeMode.DAY -> false
        ThemeMode.SYSTEM -> darkTheme
    }
    val context = LocalContext.current
    val (palette, colorScheme) = if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val scheme = if (useDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        scheme.toPalette(useDark) to scheme
    } else {
        val p = if (useDark) MidnightPalette else PaperPalette
        p to p.toColorScheme()
    }

    val reduceMotion = remember(context) { BdMotion.isReduceMotion(context) }

    CompositionLocalProvider(LocalBdPalette provides palette, LocalReduceMotion provides reduceMotion) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = BdShapes,
            content = content,
        )
    }
}
