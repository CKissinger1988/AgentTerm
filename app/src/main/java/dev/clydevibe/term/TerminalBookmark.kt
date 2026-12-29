package dev.clydevibe.term

/** A label and stable scrollback line reference; terminal output itself is never persisted. */
data class TerminalBookmark(
    val id: String,
    val label: String,
    val absoluteLine: Int,
    val lineSerial: Long,
    val createdAtMs: Long,
    val sessionStartedAtMs: Long,
)
