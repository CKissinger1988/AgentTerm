package dev.clydevibe.term

/** Bounded observations from the local activity journal. */
internal object TaskTimeSummary {
    data class Summary(val observations: Int, val sessions: Int, val recordedRuntimeMs: Long,
                       val missingRuntime: Int, val providerUsage: String = "Unavailable")
    fun summarize(events: List<AgentActivityJournal.Event>, lineage: String): Summary? {
        if (AgentTaskIdentity.validLineage(lineage) == null) return null
        val matching = events.filter { it.taskLink?.lineageId == lineage }
        val ended = matching.filter { it.type == AgentActivityJournal.Type.EXITED ||
            it.type == AgentActivityJournal.Type.CLOSED }
        val total = ended.mapNotNull { it.runtimeMs?.takeIf { ms -> ms >= 0 } }
            .fold(0L) { sum, ms -> if (Long.MAX_VALUE - sum < ms) Long.MAX_VALUE else sum + ms }
        return Summary(matching.size, matching.mapNotNull { it.profileId }.distinct().size,
            total, ended.count { it.runtimeMs == null })
    }
    fun describe(summary: Summary): String =
        "Linked observations: ${summary.observations}\nSession profiles: ${summary.sessions}\n" +
        "Recorded ended-session runtime: ${summary.recordedRuntimeMs / 1000}s\n" +
        "Ended events without runtime: ${summary.missingRuntime}\nProvider usage: ${summary.providerUsage}\n" +
        "Runtime covers whole sessions and may overlap. The bounded journal may omit older events."
}
