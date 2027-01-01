package dev.clydevibe.env

/** What a new tab runs. [initCmd] is typed into the login shell once the environment is ready. */
enum class SessionKind(val label: String, val initCmd: String?) {
    SHELL("shell", null),
    CODEX("codex", "codex"),
    CLAUDE("claude", "claude"),
    OPENCODE("opencode", "opencode"),
    GROK("grok", "grok"),
    FREEBUFF("freebuff", "freebuff"),
}
