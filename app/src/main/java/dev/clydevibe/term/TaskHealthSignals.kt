package dev.clydevibe.term

/**
 * Task-level health classifier based purely on bounded task metadata.
 *
 * Design constraints (Phase 16):
 * - No terminal output, no command text, no UI, no Android/device dependencies.
 * - Terminal output volume never counts as agent progress (this classifier does not
 *   observe output volume at all).
 * - Stalled-session detection is distinct from provider quota exhaustion: a stall is
 *   purely "no useful activity for >30 minutes", while quota exhaustion requires an
 *   explicit provider signal (quotaRemaining == 0) and is never inferred from output.
 * - Fail closed on negative/invalid timestamps: report UNKNOWN rather than guessing.
 */
internal object TaskHealthSignals {

    /** A stale-task update prompts review but does not establish a stall, quota exhaustion or progress. */
    private val STALL_GRACE_MS: Long = AgentTaskHealth.REVIEW_AFTER_MS // 30 * 60_000L

    /** Small allowance for device clock skew when treating an activity timestamp as "now or earlier". */
    private val CLOCK_SKEW_MS: Long = 60_000L

    enum class HealthSignal(val label: String) {
        ACTIVE("Active"),
        STALE("Stale (no recent useful activity)"),
        IDLE("Idle"),
        BLOCKED("Blocked"),
        QUOTA_EXHAUSTED("Provider quota exhausted"),
        UNKNOWN("Unknown"),
    }

    /**
     * Bounded metadata-only health report for a single task session.
     *
     * @param revisionId bounded derived revision identifier (empty when metadata is invalid)
     * @param lastUsefulActivityMs last observed useful-activity timestamp (epoch ms)
     * @param state classified health signal
     * @param stalledSession true when a session expected to be active has had no useful
     *   activity for longer than [STALL_GRACE_MS]; distinct from quota exhaustion
     * @param quotaExhausted true only when the provider explicitly reports quotaRemaining == 0
     * @param confidence qualitative confidence label ("high", "medium", "low")
     */
    data class TaskHealthReport(
        val revisionId: String,
        val lastUsefulActivityMs: Long,
        val state: HealthSignal,
        val stalledSession: Boolean,
        val quotaExhausted: Boolean,
        val confidence: String,
    )

    /**
     * Classify a task session from metadata only.
     *
     * @param lastActivityMs epoch ms of the last useful activity
     * @param lastCommandMs epoch ms of the last command (may be 0 when none issued)
     * @param taskState owner-declared task state
     * @param isRunning whether the session process is currently observed running
     * @param quotaRemaining provider-reported remaining quota; zero means explicitly exhausted, null or negative means unavailable
     */
    fun classifySession(
        lastActivityMs: Long,
        lastCommandMs: Long,
        taskState: AgentTaskState,
        isRunning: Boolean,
        quotaRemaining: Int?,
        now: Long = System.currentTimeMillis(),
    ): TaskHealthReport {
        val quotaExhausted = quotaRemaining == 0

        val valid = lastActivityMs > 0 && lastCommandMs >= 0 &&
            now > 0 && lastActivityMs - now <= CLOCK_SKEW_MS && lastCommandMs - now <= CLOCK_SKEW_MS

        if (!valid) {
            // Fail closed: do not invent activity, stall or progress from bad timestamps.
            return TaskHealthReport(
                revisionId = "",
                lastUsefulActivityMs = lastActivityMs,
                state = HealthSignal.UNKNOWN,
                stalledSession = false,
                quotaExhausted = quotaExhausted,
                confidence = "low",
            )
        }

        val idleMs = now - lastActivityMs
        val stalled = idleMs > STALL_GRACE_MS
        // A suspected stall only applies to a session expected to be progressing.
        val stalledSession = stalled && taskState == AgentTaskState.IN_PROGRESS && isRunning

        val state = when {
            // Explicit quota signal is authoritative and independent of stall detection.
            quotaExhausted -> HealthSignal.QUOTA_EXHAUSTED
            taskState == AgentTaskState.BLOCKED -> HealthSignal.BLOCKED
            stalledSession -> HealthSignal.STALE
            taskState == AgentTaskState.IDLE || taskState == AgentTaskState.COMPLETE -> HealthSignal.IDLE
            taskState == AgentTaskState.QUEUED || taskState == AgentTaskState.NEEDS_REVIEW -> HealthSignal.IDLE
            taskState == AgentTaskState.IN_PROGRESS -> if (isRunning) HealthSignal.ACTIVE else HealthSignal.UNKNOWN
            else -> if (stalled) HealthSignal.STALE else HealthSignal.UNKNOWN
        }

        val confidence = when (state) {
            HealthSignal.QUOTA_EXHAUSTED -> "high"
            HealthSignal.BLOCKED -> "high"
            HealthSignal.ACTIVE -> if (isRunning) "high" else "medium"
            HealthSignal.STALE -> "medium"
            HealthSignal.IDLE -> "high"
            HealthSignal.UNKNOWN -> "low"
        }

        return TaskHealthReport(
            revisionId = java.lang.Long.toHexString(lastActivityMs).take(16),
            lastUsefulActivityMs = lastActivityMs,
            state = state,
            stalledSession = stalledSession,
            quotaExhausted = quotaExhausted,
            confidence = confidence,
        )
    }
}
