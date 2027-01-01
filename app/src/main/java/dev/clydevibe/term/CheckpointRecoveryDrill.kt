package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/** An isolated in-memory review session, never a PTY or a restoration of filesystem state. */
internal object CheckpointRecoveryDrill {
    enum class Age { CURRENT, EXPIRED, CLOCK_UNKNOWN }
    enum class Binding { LIVE_REVISION, SAVED_REVISION, NO_MATCH }
    data class Preview(val savedAtMs: Long, val source: SessionKind?,
                       val notes: Map<ProviderFailoverCheckpoint.Field, String>,
                       val git: HandoffGitSnapshot?, val age: Age, val binding: Binding)

    fun open(selected: ProviderFailoverState.StoredCheckpoint,
             current: ProviderFailoverState.StoredCheckpoint?,
             live: Set<String>, saved: Set<String>, now: Long): Preview? {
        if (current != selected || selected.savedAtMs <= 0L) return null
        val checkpoint = runCatching {
            ProviderFailoverCheckpoint.create(selected.taskId, selected.savedAtMs, selected.fields)
        }.getOrNull() ?: return null
        val age = when {
            now < selected.savedAtMs -> Age.CLOCK_UNKNOWN
            checkpoint.isCurrent(selected.taskId, now, 300_000L) -> Age.CURRENT
            else -> Age.EXPIRED
        }
        val binding = when (selected.taskId) {
            in live -> Binding.LIVE_REVISION
            in saved -> Binding.SAVED_REVISION
            else -> Binding.NO_MATCH
        }
        return Preview(selected.savedAtMs, selected.sourceKind, checkpoint.preview(), selected.snapshot, age, binding)
    }

    fun describe(preview: Preview): String = buildString {
        appendLine("Isolated review session — no terminal, filesystem restore or command replay.")
        appendLine("Source provider: ${preview.source?.displayName ?: "Unknown"}")
        appendLine("Age: " + when (preview.age) {
            Age.CURRENT -> "Within five-minute review window"
            Age.EXPIRED -> "Expired — inspection only"
            Age.CLOCK_UNKNOWN -> "Clock changed — inspection only"
        })
        appendLine("Task binding: " + when (preview.binding) {
            Binding.LIVE_REVISION -> "Exact live metadata revision"
            Binding.SAVED_REVISION -> "Exact saved metadata revision"
            Binding.NO_MATCH -> "No matching current task revision"
        })
        appendLine("Git: " + (preview.git?.describe() ?: "No retained fingerprint"))
        appendLine("Retained Git metadata is not a verification of the current workspace.")
        appendLine()
        preview.notes.forEach { (field, value) ->
            appendLine(field.name.lowercase().replace('_', ' '))
            appendLine(value)
            appendLine()
        }
        append("Close this review to discard the in-memory preview. No task, checkpoint, process or workspace is changed.")
    }
}
