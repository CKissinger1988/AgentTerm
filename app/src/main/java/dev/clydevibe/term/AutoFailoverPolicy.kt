package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/**
 * Pure policy coordinator for user-controlled automatic failover.
 * Defaults: failover only when quota is exhausted (remaining <= 0) AND the model
 * has been rejected by AgentProfileRules (i.e. the agent kind does not support --model).
 * Never auto-sends, never auto-claims, never executes providers, never claims progress.
 */
internal object AutoFailoverPolicy {

    /** Quota state observed by the platform. */
    data class QuotaStatus(val remaining: Int, val unit: String = "tasks")

    /** Model-signals: rejected by profile rules, or supported (not rejected). */
    sealed class ModelSignal {
        /** Model was rejected by AgentProfileRules. */
        data class Rejected(val reason: String?) : ModelSignal()
        /** Model is supported (not rejected). */
        object Supported : ModelSignal()
    }

    /** Result of a failover decision. */
    data class FailoverDecision(
        val eligible: Boolean,
        val nextProvider: SessionKind?,
        val reason: String,
        val shouldPause: Boolean
    )

    /** Human-readable reason string. */
    fun reasonString(signal: ModelSignal, quota: QuotaStatus): String {
        return when {
            quota.remaining > 0 -> "Quota has ${quota.remaining} ${quota.unit} remaining; no failover."
            signal is ModelSignal.Rejected -> signal.reason ?: "Model not supported for this agent kind; failover eligible."
            else -> "Quota exhausted but model is supported; no failover."
        }
    }

    /** Evaluate whether the next provider should be selected automatically.
     *  Does NOT mutate state, does NOT send commands, does NOT claim provider progress.
     *  @param paused current pause flag from preferences (ProviderFailoverState.KEY_PAUSED).
     *  @param currentOrder saved provider order (from ProviderOrder.decode/encode).
     */
    fun decide(
        paused: Boolean,
        currentOrder: List<SessionKind>,
        quota: QuotaStatus,
        model: ModelSignal): FailoverDecision {
        // Fail closed: if paused, no automatic failover.
        if (paused) return FailoverDecision(eligible = false, nextProvider = null,
            reason = "Workspace-wide pause is active; resume before considering failover.", shouldPause = true)

        // Failover only when quota is exhausted AND model is rejected.
        if (quota.remaining <= 0 && model is ModelSignal.Rejected) {
            // The saved order starts with the current provider for this decision.
            val current = currentOrder.firstOrNull()
            val next = if (current == null || current !in ProviderOrder.defaults) null
                else ProviderOrder.targets(currentOrder, current).firstOrNull()
            if (next == null) return FailoverDecision(false, null, "No eligible alternate provider.", true)
            return FailoverDecision(eligible = true, nextProvider = next,
                reason = reasonString(model, quota), shouldPause = false)
        }

        // Otherwise not eligible.
        val r = if (quota.remaining > 0) "Quota has ${quota.remaining} ${quota.unit} remaining."
            else "Model is supported for this agent kind; no failover needed."
        return FailoverDecision(eligible = false, nextProvider = null, reason = r, shouldPause = false)
    }

    /** Encode a decision for persistence (tab-delimited fixed fields). */
    fun encode(decision: FailoverDecision): String {
        require(!decision.reason.contains('\t') && !decision.reason.contains('\n') && !decision.reason.contains('\r'))
        val nextName = decision.nextProvider?.name ?: ""
        return "${decision.eligible}\t$nextName\t${decision.reason.takeIf { it.isNotBlank() } ?: ""}\t${decision.shouldPause}"
    }

    /** Decode a decision from persistence; fail-closed on malformed input. */
    fun decode(text: String?): FailoverDecision? {
        if (text.isNullOrBlank()) return null
        val parts = text.split('\t')
        if (parts.size != 4 || parts[0] !in setOf("true", "false") ||
            parts[3] !in setOf("true", "false")) return null
        val eligible = parts[0] == "true"
        val nextName = parts[1].takeIf { it.isNotBlank() }
        val nextProvider = nextName?.let { SessionKind.entries.find { entry -> entry.name == it } }
        if (nextName != null && nextProvider !in ProviderOrder.defaults) return null
        val reason = parts[2].takeIf { it.isNotBlank() } ?: ""
        val shouldPause = parts[3] == "true"
        if (eligible != (nextProvider != null) || (eligible && shouldPause)) return null
        return FailoverDecision(eligible, nextProvider, reason, shouldPause)
    }
}