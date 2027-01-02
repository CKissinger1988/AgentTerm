package dev.clydevibe.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeadlinePolicyTest {

    @Test fun deadline_evaluation_onTrack() {
        val deadline = DeadlinePolicy.Deadline(
            taskRevisionId = "rev-001",
            deadlineInstantMs = 20000L,
            priority = null,
            description = "Complete feature X",
            blockedAtMs = null
        )
        val eval = DeadlinePolicy.evaluate(deadline, 15000L)
        assertFalse(eval.isPassed)
        assertEquals(5000L, eval.timeRemainingMs)
        assertEquals(DeadlinePolicy.Status.ON_TRACK, eval.status)
        assertTrue(eval.reason.contains("on track"))
    }

    @Test fun deadline_evaluation_passed() {
        val deadline = DeadlinePolicy.Deadline(
            taskRevisionId = "rev-001",
            deadlineInstantMs = 1000L,
            priority = null,
            description = "Complete feature X",
            blockedAtMs = null
        )
        val eval = DeadlinePolicy.evaluate(deadline, 2000L)
        assertTrue(eval.isPassed)
        assertNull(eval.timeRemainingMs)
        assertEquals(DeadlinePolicy.Status.PASSED, eval.status)
        assertTrue(eval.reason.contains("passed"))
    }

    @Test fun deadline_evaluation_atRisk() {
        val deadline = DeadlinePolicy.Deadline(
            taskRevisionId = "rev-001",
            deadlineInstantMs = 20000L,
            priority = null,
            description = "Complete feature X",
            blockedAtMs = null
        )
        val eval = DeadlinePolicy.evaluate(deadline, 18000L) // 2 min remaining, < 5 min threshold
        assertFalse(eval.isPassed)
        assertEquals(2000L, eval.timeRemainingMs)
        assertEquals(DeadlinePolicy.Status.AT_RISK, eval.status)
        assertTrue(eval.reason.contains("approaching"))
    }

    @Test fun deadline_evaluation_blocked() {
        val deadline = DeadlinePolicy.Deadline(
            taskRevisionId = "rev-001",
            deadlineInstantMs = 20000L,
            priority = null,
            description = "Complete feature X",
            blockedAtMs = 1000L
        )
        val eval = DeadlinePolicy.evaluate(deadline, 3000L) // blocked 2 min ago, now > 10 min staleness
        assertFalse(eval.isPassed)
        assertEquals(DeadlinePolicy.Status.BLOCKED, eval.status)
        assertTrue(eval.reason.contains("blocked"))
    }

    @Test fun deadlineResult_creation() {
        val result = DeadlinePolicy.DeadlineResult(
            isPassed = false,
            timeRemainingMs = 300000L,
            message = "Approaching in 5 min"
        )
        assertFalse(result.isPassed)
        assertEquals(300000L, result.timeRemainingMs)
        assertTrue(result.message.contains("Approaching"))
    }
}