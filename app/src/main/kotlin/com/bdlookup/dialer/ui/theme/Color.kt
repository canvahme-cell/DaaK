package com.bdlookup.dialer.ui.theme

import androidx.compose.ui.graphics.Color

// ---------- Midnight (AMOLED true black) ----------
val NightBackground = Color(0xFF000000)
val NightSurface = Color(0xFF0B0F14)
val NightSurfaceVariant = Color(0xFF121821)
val NightPrimary = Color(0xFF5AC8FA)
// Dark ink for text/icons ON the bright night primary (~9:1 contrast).
val NightOnPrimary = Color(0xFF00253A)
val NightSecondary = Color(0xFF2DD4BF)
val NightTextPrimary = Color(0xFFF2F4F7)
val NightTextMuted = Color(0xFF98A2B3)
val NightBorder = Color(0x1AFFFFFF)
val NightSurfaceHigh = Color(0xFF1A222D)

// ---------- Paper (warm day) ----------
val DayBackground = Color(0xFFF7F5F0)
val DaySurface = Color(0xFFFFFFFF)
val DaySurfaceVariant = Color(0xFFEEEBE3)
// Deep sea blue: white text on it is ~7:1 (WCAG AAA).
val DayPrimary = Color(0xFF0A5C8A)
val DayOnPrimary = Color(0xFFFFFFFF)
val DaySecondary = Color(0xFF0F766E)
val DayTextPrimary = Color(0xFF1B1A17)
val DayTextMuted = Color(0xFF5F5B53)
val DayBorder = Color(0x1F1B1A17)
val DaySurfaceHigh = Color(0xFFE4DFD4)

// ---------- Semantic (shared) ----------
val BdDanger = Color(0xFFE5484D)
val BdWarning = Color(0xFFF5A524)
val BdSuccess = Color(0xFF2BB673)

// Call buttons: deeper than the semantic success/danger so white icons/text meet 4.5:1.
val BdCallGreen = Color(0xFF168A50)
val BdEndRed = Color(0xFFC9252C)
