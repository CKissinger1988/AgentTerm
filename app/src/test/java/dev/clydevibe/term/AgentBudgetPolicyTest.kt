package dev.clydevibe.term

import dev.clydevibe.ui.WorkflowChangeBudget
import org.junit.Assert.*
import org.junit.Test

class AgentBudgetPolicyTest {
    private val repo = "a".repeat(64)
    private val head = "b".repeat(40)
    private val fingerprint = "c".repeat(64)
    private val config = WorkflowChangeBudget.Config(2, 10, listOf("src"))
    private val id = AgentBudgetPolicy.Identity("profile", 123L, "/root/project")
    private fun output() = "CV_AGENT_BUDGET_1 $repo $head 2 3 0 1 $fingerprint"

    @Test fun parsesOnlyBoundedCompleteSamples() {
        assertNotNull(AgentBudgetPolicy.parse(output()))
        assertNull(AgentBudgetPolicy.parse(output() + " extra"))
        assertNull(AgentBudgetPolicy.parse(output().replace(repo, "wrong")))
        assertNull(AgentBudgetPolicy.parse(output().replace("2 3 0 1", "2 3 3 1")))
    }

    @Test fun reviewBindsExactRepositoryFingerprintAndConfiguration() {
        val sample = AgentBudgetPolicy.parse(output())!!
        val observation = AgentBudgetPolicy.observe(id, config, 1L, sample, repo)
        assertEquals(2, observation.reasons.size)
        val token = AgentBudgetPolicy.token(observation)!!
        assertFalse(AgentBudgetPolicy.needsReview(observation, token))
        val changed = observation.copy(sample = sample.copy(measurement =
            sample.measurement.copy(fingerprint = "d".repeat(64))))
        assertTrue(AgentBudgetPolicy.needsReview(changed, token))
        assertTrue(AgentBudgetPolicy.needsReview(observation.copy(config = config.copy(files = 1)), token))
        val rebound = AgentBudgetPolicy.observe(id, config, 2L, sample, "e".repeat(64))
        assertNull(AgentBudgetPolicy.token(rebound))
        assertTrue(AgentBudgetPolicy.needsReview(rebound, token))
        val unavailable = AgentBudgetPolicy.observe(id, config, 3L, null, repo)
        assertNull(AgentBudgetPolicy.token(unavailable))
        assertTrue(AgentBudgetPolicy.needsReview(unavailable, token))
    }

    @Test fun unknownLinesRequireReviewWhenLineLimitConfigured() {
        val sample = AgentBudgetPolicy.parse(output())!!
        val unknown = sample.copy(measurement = sample.measurement.copy(files = 1, unknown = 1, protectedHits = 0))
        assertTrue(AgentBudgetPolicy.observe(id, config, 1L, unknown, repo).reasons.any { it.contains("not measurable") })
    }
}
