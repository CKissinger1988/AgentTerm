package dev.clydevibe.term

/** Owner-declared metadata is not proof of progress, a stall, or exhausted provider quota. */
internal object AgentTaskHealth {
    const val REVIEW_AFTER_MS = 30 * 60_000L

    enum class Signal(val label: String, val attention: Boolean) {
        IDLE("No task", false),
        QUEUED("Queued", false),
        ACTIVE("In progress (owner-declared)", false),
        REVIEW_STALE("Check in: task update is old; stall not established", true),
        REVIEW_TIME("Check in: task update time unknown", true),
        PROCESS_UNAVAILABLE("Task process unavailable; review before resuming", true),
        BLOCKED("Blocked (owner-declared)", true),
        NEEDS_REVIEW("Needs review", true),
        COMPLETE("Complete (owner-declared)", false),
    }

    fun age(atMs: Long, nowMs: Long): Long? =
        if (atMs > 0 && nowMs >= atMs) nowMs - atMs else null

    fun labelAge(atMs: Long, nowMs: Long): String = age(atMs, nowMs)?.let {
        when {
            it < 60_000 -> "<1m ago"
            it < 60 * 60_000L -> "${it / 60_000}m ago"
            it < 24 * 60 * 60_000L -> "${it / (60 * 60_000L)}h ago"
            else -> "${it / (24 * 60 * 60_000L)}d ago"
        }
    } ?: "unknown"

    fun evaluate(state: AgentTaskState, processAvailable: Boolean, taskUpdatedAtMs: Long, nowMs: Long): Signal =
        when (state) {
            AgentTaskState.IDLE -> Signal.IDLE
            AgentTaskState.QUEUED -> Signal.QUEUED
            AgentTaskState.BLOCKED -> Signal.BLOCKED
            AgentTaskState.NEEDS_REVIEW -> Signal.NEEDS_REVIEW
            AgentTaskState.COMPLETE -> Signal.COMPLETE
            AgentTaskState.IN_PROGRESS -> when {
                !processAvailable -> Signal.PROCESS_UNAVAILABLE
                age(taskUpdatedAtMs, nowMs) == null -> Signal.REVIEW_TIME
                nowMs - taskUpdatedAtMs >= REVIEW_AFTER_MS -> Signal.REVIEW_STALE
                else -> Signal.ACTIVE
            }
        }
}
