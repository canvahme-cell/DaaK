package com.bdlookup.dialer.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Motion tokens. Sheets / the dialpad use a soft spring (damping 0.8, medium-low stiffness);
 * small state changes use short tweens. Everything collapses to instant when the user turned
 * animations off ("Remove animations" / animator duration scale 0).
 */
object BdMotion {
    const val DAMPING = 0.8f
    const val SHORT_MS = 150
    const val MEDIUM_MS = 280
    const val LONG_MS = 350

    fun <T> sheet(reduceMotion: Boolean): FiniteAnimationSpec<T> =
        if (reduceMotion) snap() else spring(dampingRatio = DAMPING, stiffness = Spring.StiffnessMediumLow)

    fun <T> emphasis(reduceMotion: Boolean): FiniteAnimationSpec<T> =
        if (reduceMotion) snap() else spring(dampingRatio = DAMPING, stiffness = Spring.StiffnessMedium)

    fun <T> fade(reduceMotion: Boolean, durationMs: Int = MEDIUM_MS): FiniteAnimationSpec<T> =
        if (reduceMotion) snap() else tween(durationMs)

    fun <T> any(reduceMotion: Boolean, spec: AnimationSpec<T>): AnimationSpec<T> =
        if (reduceMotion) snap() else spec

    /** True when the system animator duration scale is 0 (animations removed). */
    fun isReduceMotion(context: Context): Boolean = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
}

/** Provided by [BDDialerProTheme]; read it before starting any decorative animation. */
val LocalReduceMotion = staticCompositionLocalOf { false }
