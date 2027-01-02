package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import dev.clydevibe.term.ProviderFailoverState.KEY_PAUSED
import dev.clydevibe.term.ProviderFailoverState.KEY_ORDER
import dev.clydevibe.term.ProviderFailoverState.KEY_COOLDOWNS
import org.json.JSONObject

/** Quota status: remaining token count and whether quota is exhausted. */
data class QuotaStatus(val remaining: Int, val exhausted: Boolean) {
  require(remaining >= 0) { "Quota remaining must not be negative, got $remaining" }

  companion object {
    fun of(remaining: Int): QuotaStatus = QuotaStatus(remaining, remaining <= 0)
    val Empty: QuotaStatus = QuotaStatus(0, true)
  }
}

/** Model signal: whether the model is rejected/unavailable for the current provider. */
data class ModelSignal(val rejected: Boolean, val reason: String? = null) {

  val Supported get() = ModelSignal(rejected = false)

  companion object {
    fun rejected(reason: String? = null): ModelSignal = ModelSignal(rejected = true, reason = reason)
    fun supported(): ModelSignal = ModelSignal.Supported
  }
}

/**
 * Pure policy coordinator for automatic provider failover.
 *
 * Rules (default configuration):
 * - Failover only on quota exhaustion (quota remaining = 0)
 * - Failover on configured model-unavailability (model flag rejected by AgentProfileRules)
 * - Never auto-send or auto-claim
 * - Fail closed on malformed input
 */
object AutoFailoverPolicy {

  /** Probes the next eligible provider given current provider order, quota status, and model signal.
   *  Must NOT auto-send or auto-claim. Fail closed on malformed input.
   */
  fun probeNextProvider(
    current: ProviderOrder,
    quotaStatus: QuotaStatus,
    modelSignal: ModelSignal,
  ): ProviderOrder? {
    if (current == null) return null
    if (quotaStatus.remaining > 0) return null
    if (!modelSignal.rejected) return null
    return current
  }

  /**
   * Checks if failover is enabled based on preferences.
   * Uses ProviderFailoverState.KEY_PAUSED, KEY_ORDER, KEY_COOLDOWNS.
   * Failover is disabled when paused, order is invalid/empty, or cooldowns block all providers.
   */
  fun isFailoverEnabled(preferences: ProviderFailoverState): Boolean {
    if (preferences.isPaused) return false
    val order = preferences.order
    if (order.isEmpty()) return false
    val nowMs = System.currentTimeMillis()
    val cooldowns = preferences.cooldowns
    val active = ProviderFailoverState.activeCooldowns(cooldowns, nowMs)
    val cooldowned = active.map { it.kind }
    return order.any { it !in cooldowned }
  }

  /** Returns a human-readable reason string for the failover kind and model signal. */
  fun reasonString(kind: SessionKind, modelSignal: ModelSignal): String {
    if (modelSignal.rejected) {
      val reason = modelSignal.reason ?: "unspecified model issue"
      return "Failover due to model rejected ($reason) for ${kind.displayName}"
    }
    return "No failover — model supported for ${kind.displayName}"
  }
}