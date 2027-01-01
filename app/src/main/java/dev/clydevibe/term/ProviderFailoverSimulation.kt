package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/** Pure policy rehearsal. No session, network, clock, storage, or workspace dependencies. */
internal object ProviderFailoverSimulation {
    enum class Scenario(val label: String, val sample: String) {
        QUOTA("Usage quota reached", "Usage limit reached"),
        AUTHENTICATION("Sign-in required", "Authentication required"),
        NETWORK("Connection unavailable", "Network unavailable"),
        PROVIDER("Provider unavailable", "Provider unavailable"),
        TOOL("Tool error", "Tool failed"),
        TASK("Build or test failure", "Build failed"),
        UNKNOWN("Unclassified failure", "Unexpected response"),
    }

    data class Result(
        val failure: ProviderFailoverPolicy.FailureClass,
        val candidate: SessionKind?,
        val tried: SessionKind?,
        val cooling: SessionKind?,
        val explanation: String,
    )

    fun rehearse(
        order: List<SessionKind>,
        source: SessionKind,
        scenario: Scenario,
        paused: Boolean,
        skipFirst: Boolean,
        cooldownNext: Boolean,
    ): Result {
        val failure = ProviderFailoverPolicy.classify(scenario.sample)
        val now = 1_000L
        val providers = order.map { ProviderFailoverPolicy.Provider(it) }
        val first = ProviderFailoverPolicy.next(providers, source, now)
        val tried = first.takeIf { skipFirst }
        val attempts = setOfNotNull(tried)
        val cooling = ProviderFailoverPolicy.next(providers, source, now, attempts).takeIf { cooldownNext }
        val simulated = providers.map { provider ->
            if (provider.kind == cooling) provider.copy(cooldownUntilMs = now + 60_000) else provider
        }
        val target = if (ProviderFailoverPolicy.shouldFailOver(failure, !paused))
            ProviderFailoverPolicy.next(simulated, source, now, attempts) else null
        val explanation = when {
            paused -> "Workspace handoffs are paused."
            failure != ProviderFailoverPolicy.FailureClass.QUOTA ->
                "Default policy does not switch for this failure. Review the original problem."
            target == null -> "No eligible remaining provider in the simulated order."
            else -> "Quota policy suggests the next eligible provider. Actual availability and quota are unknown."
        }
        return Result(failure, target, tried, cooling, explanation)
    }
}
