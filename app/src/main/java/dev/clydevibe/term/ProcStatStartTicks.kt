package dev.clydevibe.term

import java.io.File

/** Reads Linux `/proc/<pid>/stat` starttime (clock ticks after boot) for a local child pid only. */
internal object ProcStatStartTicks {
    fun parseStatContent(content: String): Long? {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return null
        val open = trimmed.indexOf('(')
        val close = trimmed.lastIndexOf(')')
        if (open < 0 || close <= open) return null
        val tail = trimmed.substring(close + 1).trim()
        if (tail.isEmpty()) return null
        val fields = tail.split(Regex("\\s+"))
        // starttime is field 22 overall; fields 3..22 are tail indices 0..19.
        val starttime = fields.getOrNull(19) ?: return null
        val ticks = starttime.toLongOrNull() ?: return null
        return ticks.takeIf { it > 0L }
    }

    fun readForPid(pid: Int): Long? {
        if (pid <= 0) return null
        return runCatching {
            File("/proc/$pid/stat").readText()
        }.getOrNull()?.let(::parseStatContent)
    }
}