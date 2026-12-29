package dev.clydevibe.term

/** A label and scrollback line reference; terminal output itself is never persisted. */
data class TerminalBookmark(
    val id: String,
    val label: String,
    val absoluteLine: Int,
    val createdAtMs: Long,
    val sessionStartedAtMs: Long,
)
