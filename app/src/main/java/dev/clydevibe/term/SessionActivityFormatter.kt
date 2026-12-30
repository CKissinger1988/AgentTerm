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

    /** Output and PTY writes are transport observations, not agent thinking or task completion. */
    fun liveSummary(startedAtMs: Long, lastOutputAtMs: Long, lastWriteAtMs: Long,
                    outputBytes: Long, running: Boolean, nowMs: Long): String {
        if (startedAtMs <= 0) return "not started"
        val input = if (lastWriteAtMs <= 0) "no PTY input yet"
            else "PTY input ${formatDuration((nowMs - lastWriteAtMs).coerceAtLeast(0L))} ago"
        val bytes = outputBytes.coerceAtLeast(0)
        val volume = when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024L * 1024 -> "${bytes / 1024} KiB"
            else -> "${bytes / (1024L * 1024)} MiB"
        }
        val activity = when {
            !running -> "PTY ended"
            lastOutputAtMs <= 0 -> "waiting for first output"
            nowMs >= lastOutputAtMs && nowMs - lastOutputAtMs <= 10_000 -> "recent output"
            else -> "no recent output"
        }
        val runtime = if (running) summary(startedAtMs, lastOutputAtMs, nowMs)
            else if (lastOutputAtMs <= 0) "no output" else "last output ${formatDuration((nowMs - lastOutputAtMs).coerceAtLeast(0L))} ago"
        return "$activity · $runtime · $input · $volume output"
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
