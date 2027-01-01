package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class ProviderFailoverSimulationTest {
    private val order = ProviderOrder.defaults
    private val source = SessionKind.OPENCODE

    @Test fun syntheticFailuresFollowDefaultPolicy() {
        ProviderFailoverSimulation.Scenario.entries.forEach {
            val result = ProviderFailoverSimulation.rehearse(order, source, it, false, false, false)
            assertEquals(if (it == ProviderFailoverSimulation.Scenario.QUOTA) SessionKind.CODEX else null, result.candidate)
            assertEquals(it.name, result.failure.name)
        }
    }

    @Test fun quotaSimulationRespectsPauseAttemptsCooldownAndEmptyOrder() {
        fun run(order: List<SessionKind>, paused: Boolean, tried: Boolean, cooling: Boolean) =
            ProviderFailoverSimulation.rehearse(order, source, ProviderFailoverSimulation.Scenario.QUOTA, paused, tried, cooling)
        assertNull(run(order, true, false, false).candidate)
        val result = run(order, false, true, true)
        assertEquals(SessionKind.CODEX, result.tried)
        assertEquals(SessionKind.CLAUDE, result.cooling)
        assertEquals(SessionKind.GROK, result.candidate)
        assertNull(run(listOf(source, SessionKind.CODEX), false, true, true).candidate)
        assertNull(run(emptyList(), false, false, false).candidate)
        assertNull(run(listOf(source, SessionKind.CODEX, SessionKind.CODEX), false, false, false).candidate)
        assertEquals(ProviderOrder.defaults, order)
    }
}
