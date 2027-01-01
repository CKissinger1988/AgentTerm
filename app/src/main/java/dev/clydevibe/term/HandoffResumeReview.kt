package dev.clydevibe.term

/**
 * Pure policy for the workspace-wide pause/resume review. It reports whether a resume review
 * is required and bounded, metadata-only reasons. It never creates sessions, sends prompts,
 * triggers retries, mutates checkpoints, or claims provider progress.
 */
internal object HandoffResumeReview {
    const val DEFAULT_STALE_AGE_MS = AgentTaskHealth.REVIEW_AFTER_MS

    enum class Reason {
        PENDING_WORK,
        STALE_CHECKPOINT,
        UNKNOWN_AGE,
        CLOCK_UNCERTAIN,
        NO_RETAINED_CHECKPOINT,
        INVALID_PENDING_REVISION,
    }

    data class PendingTask(val revisionId: String, val updatedAtMs: Long)

    data class Report(
        val reviewRequired: Boolean,
        val reasons: Set<Reason>,
        val pendingCount: Int,
        val validPendingCount: Int,
        val invalidPendingCount: Int,
        val stalePendingCount: Int,
        val unknownAgePendingCount: Int,
    )

    /**
     * @param paused current workspace-wide pause flag (ProviderFailoverState.KEY_PAUSED).
     * @param pending pending task revision IDs with last-updated timestamps (metadata only).
     * @param retainedCheckpoint optional retained checkpoint for the active task lineage.
     * @param nowMs current wall-clock time; negative/rollback values fail closed.
     * @param staleAgeMs stale threshold; defaults to AgentTaskHealth.REVIEW_AFTER_MS (30 min).
     */
    fun evaluate(
        paused: Boolean,
        pending: List<PendingTask>,
        retainedCheckpoint: ProviderFailoverCheckpoint?,
        nowMs: Long,
        staleAgeMs: Long = DEFAULT_STALE_AGE_MS,
    ): Report {
        val safeStaleAgeMs = staleAgeMs.coerceAtLeast(0L)
        val clockCertain = nowMs >= 0L

        var validPending = 0
        var invalidPending = 0
        var stalePending = 0
        var unknownAgePending = 0
        val reasons = linkedSetOf<Reason>()

        for (task in pending) {
            if (AgentTaskIdentity.validLineage(task.revisionId) == null) {
                invalidPending++
                reasons += Reason.INVALID_PENDING_REVISION
                continue
            }
            validPending++
            val age = ageMs(task.updatedAtMs, nowMs)
            when {
                !clockCertain || (age == null && task.updatedAtMs > nowMs) -> {
                    unknownAgePending++
                    reasons += Reason.CLOCK_UNCERTAIN
                }
                age == null -> {
                    unknownAgePending++
                    reasons += Reason.UNKNOWN_AGE
                }
                age >= safeStaleAgeMs -> {
                    stalePending++
                    reasons += Reason.PENDING_WORK
                }
                else -> reasons += Reason.PENDING_WORK
            }
        }

        when {
            retainedCheckpoint == null -> {
                if (validPending > 0) reasons += Reason.NO_RETAINED_CHECKPOINT
            }
            !clockCertain -> reasons += Reason.CLOCK_UNCERTAIN
            nowMs < retainedCheckpoint.savedAtMs -> reasons += Reason.CLOCK_UNCERTAIN
            ageMs(retainedCheckpoint.savedAtMs, nowMs) == null -> reasons += Reason.UNKNOWN_AGE
            ageMs(retainedCheckpoint.savedAtMs, nowMs)!! >= safeStaleAgeMs -> reasons += Reason.STALE_CHECKPOINT
        }

        // Review is required when paused and there is pending work or checkpoint/state uncertainty.
        val reviewRequired = paused && reasons.any {
            it == Reason.PENDING_WORK ||
                it == Reason.STALE_CHECKPOINT ||
                it == Reason.UNKNOWN_AGE ||
                it == Reason.CLOCK_UNCERTAIN ||
                it == Reason.NO_RETAINED_CHECKPOINT ||
                it == Reason.INVALID_PENDING_REVISION
        }
        return Report(
            reviewRequired = reviewRequired,
            reasons = reasons.toSet(),
            pendingCount = pending.size,
            validPendingCount = validPending,
            invalidPendingCount = invalidPending,
            stalePendingCount = stalePending,
            unknownAgePendingCount = unknownAgePending,
        )
    }

    private fun ageMs(atMs: Long, nowMs: Long): Long? {
        if (atMs < 0L || nowMs < 0L) return null
        if (nowMs < atMs) return null
        return nowMs - atMs
    }
}
