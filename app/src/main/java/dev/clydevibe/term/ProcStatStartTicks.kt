package dev.clydevibe.term

import java.io.File

/** Reads Linux `/proc/<pid>/stat` starttime (clock ticks after boot) for a local child pid only. */
internal object ProcStatStartTicks {
    private const val maxStatChars = 4096

    fun parseStatContent(content: String, expectedPid: Int? = null): Long? {
        if (content.length > maxStatChars) return null
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return null
        val open = trimmed.indexOf('(')
        val close = trimmed.lastIndexOf(')')
        if (open < 0 || close <= open) return null
        val pid = trimmed.substring(0, open).trim().toIntOrNull() ?: return null
        if (pid <= 0 || (expectedPid != null && pid != expectedPid)) return null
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
            File("/proc/$pid/stat").bufferedReader().use { reader ->
                val buffer = CharArray(maxStatChars + 1)
                var offset = 0
                while (offset < buffer.size) {
                    val read = reader.read(buffer, offset, buffer.size - offset)
                    if (read < 0) break
                    offset += read
                }
                if (offset <= 0 || offset > maxStatChars) null
                else String(buffer, 0, offset)
            }
        }.getOrNull()?.let { parseStatContent(it, pid) }
    }
}
