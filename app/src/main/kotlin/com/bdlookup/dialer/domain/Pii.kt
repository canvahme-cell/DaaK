package com.bdlookup.dialer.domain

/**
 * Redaction helpers so phone numbers and names never reach logcat or crash reports through
 * an accidental `"$identity"` string template.
 */
object Pii {
    /** `01715049481` → `********481`. Keeps the last 3 digits for debugging correlation. */
    fun maskNumber(raw: String?): String {
        if (raw.isNullOrEmpty()) return "<none>"
        val visible = 3
        if (raw.length <= visible) return "*".repeat(raw.length)
        return "*".repeat(raw.length - visible) + raw.takeLast(visible)
    }

    /** `Abdur Rahman` → `A…(12)` */
    fun maskName(raw: String?): String {
        if (raw.isNullOrEmpty()) return "<none>"
        return "${raw.first()}…(${raw.length})"
    }
}
