package com.bdlookup.dialer.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * App type scale (Material 3 roles). Every Text uses one of these roles, so the whole app scales
 * together with the system font size. Nothing goes below 11sp.
 *
 * Phase 2c hierarchy: display (caller name, dialled number) / headline / title / body / label.
 * Weights are SemiBold–Bold rather than Black: hierarchy comes from size and tonal colour.
 */
private val Sans = FontFamily.Default

val Typography = Typography(
    displayLarge = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 52.sp, lineHeight = 60.sp, letterSpacing = (-0.5).sp),
    displayMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 40.sp, lineHeight = 48.sp, letterSpacing = (-0.25).sp),
    displaySmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 34.sp, lineHeight = 42.sp),
    headlineLarge = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 38.sp),
    headlineMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 34.sp),
    headlineSmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 30.sp),
    titleLarge = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp, letterSpacing = 0.1.sp),
    titleSmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp),
    bodyLarge = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.3.sp),
    bodyMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.2.sp),
    bodySmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.2.sp),
    labelLarge = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp),
    labelMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.3.sp),
    labelSmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 16.sp, letterSpacing = 0.4.sp),
)

/** OpenType tabular figures: digits keep a fixed width, so timers and numbers don't jitter. */
private const val TABULAR = "tnum"

/** Big live-formatted dialled number on the keypad. */
val Typography.dialNumber: TextStyle
    get() = displaySmall.copy(fontWeight = FontWeight.Normal, fontFeatureSettings = TABULAR, letterSpacing = 0.5.sp)

/** In-call timer (mm:ss / h:mm:ss). */
val Typography.callTimer: TextStyle
    get() = titleMedium.copy(fontFeatureSettings = TABULAR, letterSpacing = 1.sp)

/** Phone numbers in rows, sheets and the in-call screen. */
val Typography.numberMedium: TextStyle
    get() = bodyLarge.copy(fontFeatureSettings = TABULAR, letterSpacing = 0.4.sp)

val Typography.numberSmall: TextStyle
    get() = bodySmall.copy(fontFeatureSettings = TABULAR, letterSpacing = 0.3.sp)

/** Counters / scores on dashboards. */
val Typography.statValue: TextStyle
    get() = headlineMedium.copy(fontFeatureSettings = TABULAR)

/** Caller name on the incoming / in-call screen. */
val Typography.callerName: TextStyle
    get() = displayMedium

/** Shape tokens: chips 14dp, cards 20dp, sheets 28dp. */
val BdShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp),
)
