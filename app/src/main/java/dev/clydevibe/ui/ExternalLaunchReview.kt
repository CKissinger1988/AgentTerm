package dev.clydevibe.ui

/** External launcher requests are untrusted; show the complete text before any terminal write. */
internal object ExternalLaunchReview {
    private const val MAX_COMMAND = 4096
    private const val MAX_SHARED_TEXT = 32_000

    fun command(raw: String): String? =
        raw.takeIf { it.isNotBlank() && it.length <= MAX_COMMAND && safeText(it) }?.replace("\r\n", "\n")?.replace('\r', '\n')

    fun sharedText(raw: String): String? =
        raw.takeIf { it.isNotBlank() && it.length <= MAX_SHARED_TEXT && safeText(it) }?.replace("\r\n", "\n")?.replace('\r', '\n')

    private fun safeText(text: String): Boolean = text.none {
        (it.isISOControl() && it != '\n' && it != '\r' && it != '\t') ||
            Character.getType(it) == Character.FORMAT.toInt()
    }

    // Only presently supported MainActivity voice routes may be reviewed or internally dispatched.
    val voiceActions = setOf(
        "open_ide", "agent_center", "task_board", "task_inbox", "provider_status", "failover_simulation", "linux_desktop", "split_terminal", "database_workbench",
        "open_obd", "external_devices", "settings", "shortcuts", "new_opencode", "new_codex",
        "new_claude", "new_grok", "new_freebuff", "new_shell", "obd_live", "obd_vin", "obd_readiness", "obd_stored",
        "obd_pending", "obd_permanent", "obd_clear", "obd_log", "obd_stoplog", "obd_pids",
        "obd_freeze", "obd_monitor", "obd_stopmonitor", "calibration"
    )

    /** Exact-operation one-time in-process identity for nonexported workbench handoffs. */
    internal class VoiceHandoffs {
        private data class Entry(val action: String, val expiresAt: Long)
        private val entries = linkedMapOf<String, Entry>()

        @Synchronized fun issue(action: String, now: Long): String? {
            if (action !in voiceActions || now < 0 || now > Long.MAX_VALUE - 30_000) return null
            entries.entries.removeAll { it.value.expiresAt < now }
            while (entries.size >= 16) entries.remove(entries.keys.first())
            val token = java.util.UUID.randomUUID().toString()
            entries[token] = Entry(action, now + 30_000)
            return token
        }

        @Synchronized fun consume(token: String?, action: String, now: Long): Boolean {
            val entry = token?.let(entries::remove) ?: return false
            return now >= 0 && now <= entry.expiresAt && action == entry.action
        }
    }

    val voiceHandoffs = VoiceHandoffs()
    const val EXTRA_VOICE_ACTION = "dev.clydevibe.VOICE_ACTION"
    const val EXTRA_INTERNAL_VOICE_TOKEN = "dev.clydevibe.INTERNAL_VOICE_TOKEN"
}
