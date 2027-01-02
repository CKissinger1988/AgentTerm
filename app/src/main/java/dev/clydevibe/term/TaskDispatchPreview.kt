package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/** Read-only view of a queued request; deliberately never allocates an attempt or prepares a PTY. */
internal object TaskDispatchPreview {
    data class Plan(
        val exactText: String,
        val destinations: List<SessionKind>,
        val blockers: Set<String>,
        val timing: TaskWorkWindow.Review,
        val requiredArtifacts: Int?,
        val templateReady: Boolean,
        val overrideHistoryFull: Boolean,
    )

    fun inspect(entries: List<TaskInbox.Entry>, entry: TaskInbox.Entry,
                destinations: List<SessionKind>, now: Long): Plan? {
        if (entry.state != TaskInbox.State.QUEUED) return null
        val blockers = TaskInbox.blockers(entries, entry) ?: return null
        val timing = TaskWorkWindow.review(entry.schedule, entry.updatedAt, now, blockers.isNotEmpty())
        val neededOverrides = (if (blockers.isNotEmpty()) 1 else 0) +
            (if (timing.window != TaskWorkWindow.Window.OPEN) 1 else 0)
        return Plan(entry.text, destinations.filter { it in ProviderOrder.defaults }.distinct(), blockers, timing,
            TaskInbox.artifactRequirements(entries, entry)?.size, TaskTemplates.canPrepare(entry.template),
            entry.overrideHistory.size + neededOverrides > TaskOverrideHistory.MAX_EVENTS)
    }
}
