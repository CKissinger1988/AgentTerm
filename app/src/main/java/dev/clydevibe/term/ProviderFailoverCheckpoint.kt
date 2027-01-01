package dev.clydevibe.term

import dev.clydevibe.ui.DebugAssist

/** In-memory summary from owner-selected notes only. Never supply terminal or screen captures. */
internal class ProviderFailoverCheckpoint private constructor(
    private val taskId: String,
    private val savedAtMs: Long,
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
        private val userInfo = Regex("""([a-zA-Z][a-zA-Z0-9+.-]*://)[^/\s?#]+@""")

        fun create(taskId: String, savedAtMs: Long, fields: Map<Field, String>): ProviderFailoverCheckpoint {
            require(taskId.isNotBlank() && taskId.length <= 128 && savedAtMs >= 0)
            val notes = mutableMapOf<Field, String>()
            var remaining = MAX_BYTES
            for (field in Field.values()) {
                val raw = fields[field] ?: continue
                // Reject oversized notes intact so completed work and safety constraints aren't lost.
                require(raw.length <= MAX_BYTES)
                val withoutUserInfo = userInfo.replace(raw) { it.groupValues[1] + "[REDACTED]@" }
                val safe = DebugAssist.redact(withoutUserInfo).trim()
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
