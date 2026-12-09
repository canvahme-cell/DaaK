package com.bdlookup.dialer.ui.dialer

/** Shield sub-pages (grouped settings). Saved by name, so keep the names stable. */
enum class ShieldPage(val title: String, val subtitle: String) {
    PHONE_SETUP("Phone setup", "Default app, full-screen calls, battery, autostart"),
    SPAM("Spam & blocking", "Spam action, private numbers, prefixes, blocked list"),
    QUIET_HOURS("Quiet Hours & VIP", "Silence the night, VIPs and repeat callers ring"),
    CALLS_SIM("Calls & SIM routing", "Dual-SIM policy, on-net routing, incoming screen, ringtone"),
    APPEARANCE("Appearance & keypad", "Midnight, Paper, Material You, tones, speed dial"),
    QUICK_REPLIES("Quick replies", "Messages to send when you decline a call"),
    DATA("Backup & data", "Export / import, pre-cache, saved lookups"),
}

/** Static, searchable index of every setting (pure; unit-tested). */
object SettingsIndex {
    data class Entry(val title: String, val page: ShieldPage, val keywords: List<String> = emptyList())

    val entries: List<Entry> = listOf(
        Entry("Set as default phone app", ShieldPage.PHONE_SETUP, listOf("default", "dialer", "role")),
        Entry("Caller ID & spam screening", ShieldPage.PHONE_SETUP, listOf("screening", "caller id")),
        Entry("Full-screen incoming calls", ShieldPage.PHONE_SETUP, listOf("fsi", "lock screen", "popup")),
        Entry("Battery optimisation", ShieldPage.PHONE_SETUP, listOf("battery", "background", "sleep")),
        Entry("Autostart & background pop-ups", ShieldPage.PHONE_SETUP, listOf("autostart", "pop-up", "popup", "vivo", "xiaomi", "oppo")),
        Entry("Usage access (Smart mode)", ShieldPage.PHONE_SETUP, listOf("usage", "foreground")),
        Entry("Spam action: off, silence or reject", ShieldPage.SPAM, listOf("spam", "silence", "reject", "block")),
        Entry("Block private / unknown numbers", ShieldPage.SPAM, listOf("private", "hidden", "unknown")),
        Entry("Blocked prefixes", ShieldPage.SPAM, listOf("prefix", "series", "block")),
        Entry("Blocked numbers", ShieldPage.SPAM, listOf("unblock", "blocked")),
        Entry("Quiet Hours schedule", ShieldPage.QUIET_HOURS, listOf("night", "sleep", "dnd", "do not disturb")),
        Entry("VIP numbers always ring", ShieldPage.QUIET_HOURS, listOf("vip", "important", "family")),
        Entry("Repeat callers ring through", ShieldPage.QUIET_HOURS, listOf("repeat", "urgent")),
        Entry("Dual-SIM calling policy", ShieldPage.CALLS_SIM, listOf("sim", "dual", "ask", "always")),
        Entry("Operator-smart (on-net) routing", ShieldPage.CALLS_SIM, listOf("on-net", "operator", "gp", "robi", "banglalink")),
        Entry("Incoming call screen style", ShieldPage.CALLS_SIM, listOf("full screen", "popup", "smart")),
        Entry("Ringtone", ShieldPage.CALLS_SIM, listOf("ringtone", "sound", "tone")),
        Entry("Vibrate on answer & end", ShieldPage.CALLS_SIM, listOf("vibrate", "haptic")),
        Entry("Recents swipe-left action", ShieldPage.CALLS_SIM, listOf("swipe", "whatsapp", "message", "sms")),
        Entry("Theme: Midnight / Paper / Auto", ShieldPage.APPEARANCE, listOf("theme", "dark", "light", "night", "day")),
        Entry("Material You colours", ShieldPage.APPEARANCE, listOf("dynamic", "wallpaper", "material you")),
        Entry("Keypad tones", ShieldPage.APPEARANCE, listOf("dtmf", "tone", "sound")),
        Entry("Speed dial", ShieldPage.APPEARANCE, listOf("speed dial", "shortcut")),
        Entry("Quick reply messages", ShieldPage.QUICK_REPLIES, listOf("sms", "reply", "decline", "message")),
        Entry("Export / import Shield backup", ShieldPage.DATA, listOf("backup", "restore", "export", "import")),
        Entry("Pre-cache unknown callers", ShieldPage.DATA, listOf("pre-sync", "precache", "cache")),
        Entry("Saved lookups & cache", ShieldPage.DATA, listOf("cache", "clear", "offline")),
    )

    /** Case-insensitive match on title, keywords and page name; every word must match. */
    fun search(query: String): List<Entry> {
        val words = query.trim().lowercase().split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        return entries.filter { entry ->
            val haystack = buildString {
                append(entry.title.lowercase()).append(' ')
                append(entry.page.title.lowercase()).append(' ')
                entry.keywords.forEach { append(it.lowercase()).append(' ') }
            }
            words.all { haystack.contains(it) }
        }
    }
}
