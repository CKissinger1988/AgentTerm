package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/** Quota status with remaining count and unit label. */
internal data class QuotaStatus(val remaining: Int, val unit: String)

/** Model availability signal from AgentProfileRules validation. */
internal data class ModelSignal(val supported: Boolean, val reason: String?)

/** Decision result from the auto-failover policy coordinator. */
internal data class FailoverDecision(
    val eligible: ProviderOrder?,
    val reason: String,
    val shouldPause: Boolean
)

/**
 * Pure policy coordinator for automatic failover.
 *
 * Failover triggers when:
 *   - quota.remaining <= 0 (quota exhausted)
 *   - model.supported == false (AgentProfileRules rejected the model)
 *
 * Cooldown: if the last failover occurred within cooldownMs of now,
 * the decision is eligible = false.
 *
 * Never auto-sends, auto-claims, executes providers, or claims progress.
 * Fail-closed on malformed input.
 *
 * Persist format (tab-delimited, 8 fixed fields):
 *   field 0: encoded ProviderOrder (comma-separated SessionKind names, or "null")
 *   field 1: reason string (no tabs)
 *   field 2: shouldPause ("1" = true, "0" = false)
 *   field 3: quotaRemaining (decimal integer)
 *   field 4: quotaUnit (short string, no tabs)
 *   field 5: modelSupported ("1" = true, "0" = false)
 *   field 6: modelReason (no tabs, may be empty)
 *   field 7: nowMsLastFailover (decimal long, for cooldown check)
 */
internal object AutoFailoverPolicy {

    private const val COOLDOWN_MS = 15 * 60_000L  // 15 minutes

    /** Encode a FailoverDecision + quota + model + lastFailover into a tab-delimited string. */
    fun encode(
        decision: FailoverDecision,
        quota: QuotaStatus,
        model: ModelSignal,
        nowMsLastFailover: Long
    ): String {
        val eligibleStr = decision.eligible?.encode() ?: "null"
        val reason = decision.reason.replace("\t", " ")  // sanitize embedded tabs
        val shouldPause = if (decision.shouldPause) "1" else "0"
        val quotaRem = quota.remaining.toString()
        val quotaUnit = quota.unit.replace("\t", " ")  // sanitize embedded tabs
        val modelSup = if (model.supported) "1" else "0"
        val modelReason = model.reason?.replace("\t", " ") ?: ""
        val nowF = nowMsLastFailover.toString()
        "$eligibleStr\t$reason\t$shouldPause\t$quotaRem\t$quotaUnit\t$modelSup\t$modelReason\t$nowF"
    }

    /** Decode a tab-delimited persisted string into a FailoverDecision. Returns fail-closed on bad input. */
    fun decode(value: String?): FailoverDecision {
        if (value == null || value.isBlank()) {
            return FailoverDecision(eligible = null, reason = "empty_input", shouldPause = true)
        }
        val fields = value.split('\t')
        if (fields.size != 8) {
            return FailoverDecision(eligible = null, reason = "malformed_field_count", shouldPause = true)
        }
        // Decode eligible ProviderOrder
        val eligible = try {
            ProviderOrder.decode(fields[0])
        } catch (e: Exception) {
            null
        }
        val reason = safeString(fields[1], "malformed_reason")
        val shouldPause = try { fields[2].toInt() != 0 } catch (e: Exception) { true }
        val quotaRemaining = try { fields[3].toInt() } catch (e: Exception) { -1 }
        val quotaUnit = safeString(fields[4], "unknown_unit")
        val modelSupported = try { fields[5].toInt() != 0 } catch (e: Exception) { false }
        val modelReason = safeString(fields[6], "")
        // nowMsLastFailover is fields[7] - stored for cooldown logic; caller uses nowMs + this
        return FailoverDecision(eligible = eligible, reason = reason, shouldPause = shouldPause)
    }

    private fun safeString(field: String, default: String): String {
        return field.isNotBlank() ? field : default
    }

    /**
     * Compute the last failover timestamp (cooldown end) for a given kind from state.
     * @param cooldowns optional pre-computed cooldowns; if null, decodes from state prefs
     */
    private fun lastFailoverTimestamp(
        state: ProviderFailoverState,
        nowMs: Long,
        kind: SessionKind?,
        cooldowns: List<ProviderFailoverState.Cooldown>? = null
    ): Long {
        if (kind == null) return 0L
        val cooldownList = cooldowns ?: state.decodeCooldowns(null)
        val active = state.activeCooldowns(cooldownList, nowMs)
        val matching = active.firstOrNull { it.kind == kind }
        return matching?.untilMs ?: 0L
    }

    /**
     * Compute the current auto-failover decision given the current provider order,
     * quota status, model signal, and persisted failover state.
     *
     * @param currentOrder the ordered list of providers available
     * @param quota current quota status (remaining, unit)
     * @param model model availability signal (supported, reason)
     * @param state persisted failover state (cooldown timestamps, paused flag)
     * @param nowMs current monotonic time in milliseconds
     * @return a FailoverDecision describing eligibility, reason, and whether to pause
     */
    fun decide(
        currentOrder: ProviderOrder,
        quota: QuotaStatus,
        model: ModelSignal,
        state: ProviderFailoverState,
        nowMs: Long
    ): FailoverDecision {
        // Fail-closed: if any input is null or malformed, return non-eligible decision
        if (currentOrder == null || quota == null || model == null || state == null) {
            return FailoverDecision(
                eligible = null,
                reason = "null_input",
                shouldPause = true
            )
        }

        // Compute last failover time from state cooldowns
        val kind = currentOrder.defaults.headOrNull() ?: SessionKind.OPENCODE
        val lastFailoverMs = lastFailoverTimestamp(state, nowMs, kind)

        // Check cooldown: if last failover was within cooldown window, not eligible
        if (nowMs - lastFailoverMs < COOLDOWN_MS) {
            return FailoverDecision(
                eligible = null,
                reason = "cooldown_active",
                shouldPause = true
            )
        }

        // Failover only when quota is exhausted AND model is not supported
        if (quota.remaining > 0) {
            return FailoverDecision(
                eligible = currentOrder,
                reason = "quota_available",
                shouldPause = false
            )
        }

        if (model.supported) {
            return FailoverDecision(
                eligible = currentOrder,
                reason = "model_supported",
                shouldPause = false
            )
        }

        // Quota exhausted and model rejected -> trigger failover
        val reason = model.reason ?: "model_rejected_by_profile_rules"
        return FailoverDecision(
            eligible = currentOrder,
            reason = reason,
            shouldPause = false
        )
    }
}