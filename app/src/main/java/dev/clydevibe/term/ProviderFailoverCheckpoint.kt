package dev.clydevibe.term

import dev.clydevibe.ui.DebugAssist

/** In-memory summary from owner-selected notes only. Never supply terminal or screen captures. */
internal class ProviderFailoverCheckpoint private constructor(
    val taskId: String,
    val savedAtMs: Long,
    private val notes: Map<Field, String>,
) {
    enum class Field { GOAL, DIRECTIONS, COMPLETED, FILES, FAILURE, NEXT }

    fun preview(): Map<Field, String> = notes.toMap()

    /** Omitted fields are removed. Reviewing a stale summary cannot refresh its age. */
    fun revise(fields: Map<Field, String>) = create(taskId, savedAtMs, fields)

    fun isCurrent(activeTaskId: String, nowMs: Long, maxAgeMs: Long): Boolean =
        taskId == activeTaskId && nowMs >= savedAtMs && nowMs - savedAtMs < maxAgeMs

    companion object {
        const val MAX_BYTES = 8192

        // Notes may contain database connection strings or token-only Git URLs.
        private val quotedSecret = Regex("""(?i)["'][^"'\r\n]*(?:token|password|secret|credential|authorization|api[_-]?key|private[_-]?key|access[_-]?key)["']\s*:""")
        private val userInfo = Regex("""([a-zA-Z][a-zA-Z0-9+.-]*://)[^/\s?#]+@""")
        private val bidiFormattingControls = setOf(
            0x061C, 0x200E, 0x200F, 0x202A, 0x202B, 0x202C, 0x202D, 0x202E,
            0x2066, 0x2067, 0x2068, 0x2069, 0x206A, 0x206B, 0x206C, 0x206D, 0x206E, 0x206F,
        )

        fun create(taskId: String, savedAtMs: Long, fields: Map<Field, String>): ProviderFailoverCheckpoint {
            require(taskId.isNotBlank() && taskId.length <= 128 && savedAtMs >= 0)
            val notes = mutableMapOf<Field, String>()
            var remaining = MAX_BYTES
            for (field in Field.values()) {
                val raw = fields[field] ?: continue
                // Reject oversized notes intact so completed work and safety constraints aren't lost.
                require(raw.length <= MAX_BYTES)
                require(raw.none { it.code in bidiFormattingControls }) {
                    "Checkpoint text contains bidirectional formatting controls."
                }
                val withoutUserInfo = userInfo.replace(raw) { it.groupValues[1] + "[REDACTED]@" }
                val safe = if (quotedSecret.containsMatchIn(raw)) "[REDACTED]"
                    else DebugAssist.redact(withoutUserInfo).trim()
                if (safe.isEmpty()) continue
                remaining -= safe.toByteArray().size
                require(remaining >= 0)
                notes[field] = safe
            }
            require(notes.isNotEmpty())
            return ProviderFailoverCheckpoint(taskId, savedAtMs, notes)
        }
    }
}
