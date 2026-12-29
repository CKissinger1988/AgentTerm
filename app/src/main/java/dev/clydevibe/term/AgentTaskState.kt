package dev.clydevibe.term

/** User-visible task state for a long-running coding-agent terminal session. */
enum class AgentTaskState(val displayLabel: String) {
    IDLE("No task"),
    QUEUED("Queued"),
    IN_PROGRESS("In progress"),
    BLOCKED("Blocked"),
    NEEDS_REVIEW("Needs review"),
    COMPLETE("Complete");

    companion object {
        fun fromStored(value: String?): AgentTaskState =
            entries.firstOrNull { it.name == value } ?: IDLE
    }
}
