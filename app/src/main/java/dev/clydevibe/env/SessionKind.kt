package dev.clydevibe.env

/** What a new tab runs. [initCmd] replaces the login shell after provisioning. */
enum class SessionKind(val label: String, val initCmd: String?) {
    SHELL("shell", null),
    CODEX("codex", "codex"),
    CLAUDE("claude", "claude"),
    OPENCODE("opencode", "opencode"),
    GROK("grok", "grok"),
    FREEBUFF("freebuff", "freebuff");

    val displayName: String get() = when (this) {
        OPENCODE -> "OpenCode"
        CODEX -> "Codex"
        CLAUDE -> "Claude Code"
        GROK -> "Grok"
        FREEBUFF -> "FreeBuff"
        SHELL -> "Shell"
    }

    val supportsModelFlag get() = this == OPENCODE || this == CODEX || this == CLAUDE

    companion object {
        val menuOrder = listOf(OPENCODE, CODEX, CLAUDE, GROK, FREEBUFF, SHELL)
        fun fromPreference(name: String) = entries.find { it.name == name } ?: OPENCODE
    }
}
