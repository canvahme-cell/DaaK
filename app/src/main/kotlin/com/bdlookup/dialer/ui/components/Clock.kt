package com.bdlookup.dialer.ui.components

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * "Now" for UI that shows relative times (day separators, "missed 2h ago"). Production uses the
 * system clock; screenshot tests provide a fixed instant so images are deterministic.
 */
val LocalClock = staticCompositionLocalOf<() -> Long> { { System.currentTimeMillis() } }
