package dev.clydevibe.ui

/** Triggers create review reminders only. They never run commands or resume a workflow. */
internal object WorkflowReviewTrigger {
    enum class Kind(val label: String) {
        SCHEDULED("Scheduled review"), BUILD_SUCCESS("After standalone successful build"),
        BUILD_FAILURE("After standalone failed build"), TEST_SUCCESS("After standalone successful test"),
        TEST_FAILURE("After standalone failed test"), TASK_FAILURE("After any standalone task failure"),
        TASK_SUCCESS("After any standalone task success")
    }
    data class Trigger(val kind: Kind, val dueAt: Long? = null) {
        fun isDue(now: Long): Boolean = dueAt?.let { it > 0 && now >= it } == true
        fun afterTask(task: String, exitCode: Int?, error: String?, standalone: Boolean, now: Long): Trigger {
            if (!standalone || error != null || exitCode == null || dueAt != null || now <= 0) return this
            val matched = when (kind) {
                Kind.SCHEDULED -> false
                Kind.BUILD_SUCCESS -> task == "build" && exitCode == 0
                Kind.BUILD_FAILURE -> task == "build" && exitCode != 0
                Kind.TEST_SUCCESS -> task == "test" && exitCode == 0
                Kind.TEST_FAILURE -> task == "test" && exitCode != 0
                Kind.TASK_FAILURE -> task in WorkflowRecipe.allowed && exitCode != 0
                Kind.TASK_SUCCESS -> task in WorkflowRecipe.allowed && exitCode == 0
            }
            return if (matched) copy(dueAt = now) else this
        }
        /** A schedule is one-shot; event triggers rearm after a review is acknowledged. */
        fun acknowledge(): Trigger? = if (kind == Kind.SCHEDULED) null else copy(dueAt = null)
    }

    fun restore(kind: String, dueAt: Long?): Trigger? {
        val parsed = Kind.entries.firstOrNull { it.name == kind } ?: return null
        if (dueAt != null && dueAt <= 0 || parsed == Kind.SCHEDULED && dueAt == null) return null
        return Trigger(parsed, dueAt)
    }

    fun schedule(now: Long, minutes: Int): Trigger? {
        if (now <= 0 || minutes !in 1..10080) return null
        val delay = minutes * 60_000L
        if (now > Long.MAX_VALUE - delay) return null
        return Trigger(Kind.SCHEDULED, now + delay)
    }
}
