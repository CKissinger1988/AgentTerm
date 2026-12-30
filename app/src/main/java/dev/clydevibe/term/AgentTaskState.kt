package dev.clydevibe.term

/** User-visible task state for a long-running coding-agent terminal session. */
enum class AgentTaskState(val displayLabel: String) {
    IDLE("No task"),
    QUEUED("Queued"),
    IN_PROGRESS("In progress"),
    BLOCKED("Blocked"),
    NEEDS_REVIEW("Needs review"),
    COMPLETE("Complete");

    /** A new process cannot truthfully claim the previous task is still executing. */
    fun afterProcessRecovery(): AgentTaskState = if (this == IN_PROGRESS) NEEDS_REVIEW else this

    companion object {
        fun fromStored(value: String?): AgentTaskState =
            entries.firstOrNull { it.name == value } ?: IDLE
    }
}
