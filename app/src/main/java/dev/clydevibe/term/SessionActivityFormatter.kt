package dev.clydevibe.term

/** Compact, deterministic activity text for terminal and agent session lists. */
object SessionActivityFormatter {
    fun summary(startedAtMs: Long, lastOutputAtMs: Long, nowMs: Long): String {
        if (startedAtMs <= 0L) return "not started"
        val elapsed = formatDuration((nowMs - startedAtMs).coerceAtLeast(0L))
        val output = if (lastOutputAtMs <= 0L) "no output yet"
            else "output ${formatDuration((nowMs - lastOutputAtMs).coerceAtLeast(0L))} ago"
        return "up $elapsed · $output"
    }

    private fun formatDuration(milliseconds: Long): String {
        val seconds = milliseconds / 1000L
        return when {
            seconds < 60 -> "${seconds}s"
            seconds < 3600 -> "${seconds / 60}m ${seconds % 60}s"
            seconds < 86400 -> "${seconds / 3600}h ${seconds / 60 % 60}m"
            else -> "${seconds / 86400}d ${seconds / 3600 % 24}h"
        }
    }
}
