package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/** Records owner intent only. A review revision identifies a decision, never a process or task outcome. */
internal object RecoveryChoiceHistory {
    fun record(
        encoded: String?,
        taskLineage: String?,
        profileId: String,
        source: SessionKind,
        choice: RecoveryChoicePolicy.Choice,
        nowMs: Long,
    ): String? {
        val lineage = AgentTaskIdentity.validLineage(taskLineage) ?: return null
        if (!AgentActivityJournal.isAgent(source) || nowMs <= 0) return null
        val history = RecoveryChoicePolicy.decode(encoded.orEmpty())
        var revisionMs = nowMs
        var revision = AgentTaskIdentity.create(profileId, revisionMs) ?: return null
        while (history.any { it.attemptRevision == revision }) {
            if (revisionMs == Long.MAX_VALUE) return null
            revision = AgentTaskIdentity.create(profileId, ++revisionMs) ?: return null
        }
        val attempt = RecoveryChoicePolicy.Attempt(
            atMs = nowMs,
            taskLineage = lineage,
            attemptRevision = revision,
            source = source,
            choice = choice,
            outcome = RecoveryChoicePolicy.Outcome.OWNER_REVIEWED,
        )
        return RecoveryChoicePolicy.encode(RecoveryChoicePolicy.recordChoice(history, attempt))
    }
}
