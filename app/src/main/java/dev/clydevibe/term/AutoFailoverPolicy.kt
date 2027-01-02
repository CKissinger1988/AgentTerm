package dev.clydevibe.term

/**
 * Pure policy coordinator for user-controlled automatic failover.
 * Defaults: failover only when quota is exhausted (remaining <= 0) AND the model
 * has been rejected by AgentProfileRules (i.e. the agent kind does not support --model).
 * Never auto-sends, never auto-claims, never executes providers, never claims progress.
 */
internal object AutoFailoverPolicy {

    /** Quota state observed by the platform. */
    data class QuotaStatus(val remaining: Int, val unit: String = "tasks")

    /** Model-signals returned from AgentProfileRules.modelError(). */
    data class ModelSignal(val supported: Boolean, val reason: String?)

    /** Result of a failover decision. */
    data class FailoverDecision(
        val eligible: Boolean,
        val nextProvider: ProviderOrder?,   // null when not eligible
        val reason: String,
        val shouldPause: Boolean            // true if workspace is already paused
    )

    /** Human-readable reason for the decision. */
    fun reasonString(signal: ModelSignal, quota: QuotaStatus): String {
        return when {
            quota.remaining > 0 -> "Quota has ${quota.remaining} ${quota.unit} remaining; no failover."
            !signal.supported -> signal.reason ?: "Model not supported for this agent kind; failover eligible."
            else -> "Quota exhausted and model rejected; failover eligible."
        }
    }

    /** Evaluate whether the next provider should be selected automatically.
     *  Does NOT mutate state, does NOT send commands, does NOT claim provider progress.
     */
    fun decide(
        currentOrder: ProviderOrder,
        quota: QuotaStatus,
        model: ModelSignal,
        state: ProviderFailoverState): FailoverDecision {
        val paused = state.isPaused()
        // Fail closed: if paused, no automatic failover.
        if (paused) return FailoverDecision(eligible = false, nextProvider = null,
            reason = "Workspace-wide pause is active; resume before considering failover.", shouldPause = true)

        // Failover only when quota is exhausted AND model is not supported.
        if (quota.remaining <= 0 && !signal.supported) {
            // Compute the next eligible provider from the saved order.
            val next = currentOrder.nextEligible()
            return FailoverDecision(eligible = true, nextProvider = next,
                reason = reasonString(signal, quota), shouldPause = false)
        }

        // Otherwise not eligible.
        val r = if (quota.remaining > 0) "Quota has ${quota.remaining} ${quota.unit} remaining."
            else "Model is supported for this agent kind; no failover needed."
        return FailoverDecision(eligible = false, nextProvider = null, reason = r, shouldPause = false)
    }

    /** Encode a decision for persistence (tab-delimited fixed fields). */
    fun encode(decision: FailoverDecision): String {
        "${decision.eligible}\t${decision.nextProvider?.ordinal?.takeIf { it >= 0 } ?: -1}\t${decision.reason.takeIf { it.isNotBlank() } ?: ""}\t${decision.shouldPause}"
    }

    /** Decode a decision from persistence; fail-closed on malformed input. */
    fun decode(text: String?): FailoverDecision? {
        if (text.isNullOrBlank()) return null
        val parts = text.split('\t')
        require(parts.size == 4) { "AutoFailoverPolicy encode/decode expected 4 fields, got ${parts.size}" }
        val eligible = parts[0] == "true"
        val nextOrdinal = parts[1].toIntOrNull() ?: -1
        val nextProvider = if (nextOrdinal >= 0) ProviderOrder.values()[nextOrdinal] else null
        val reason = parts[2].takeOrNull("")
        val shouldPause = parts[3] == "true"
        return FailoverDecision(eligible, nextProvider, reason, shouldPause)
    }
}