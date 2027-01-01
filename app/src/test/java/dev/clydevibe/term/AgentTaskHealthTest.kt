package dev.clydevibe.term

import org.junit.Assert.*
import org.junit.Test

class AgentTaskHealthTest {
    @Test fun ownerMetadataAgeDoesNotPretendToEstablishProgressOrQuota() {
        val updated = 1000L
        val threshold = AgentTaskHealth.REVIEW_AFTER_MS
        fun signal(now: Long, process: Boolean = true) =
            AgentTaskHealth.evaluate(AgentTaskState.IN_PROGRESS, process, updated, now)
        assertEquals(AgentTaskHealth.Signal.ACTIVE, signal(updated + threshold - 1))
        assertEquals(AgentTaskHealth.Signal.REVIEW_STALE, signal(updated + threshold))
        assertEquals(AgentTaskHealth.Signal.REVIEW_TIME, signal(updated - 1))
        assertEquals(AgentTaskHealth.Signal.PROCESS_UNAVAILABLE, signal(updated, false))
    }

    @Test fun preservesDeclaredStatesRegardlessOfProcessOrTimestamp() {
        val cases = mapOf(
            AgentTaskState.IDLE to AgentTaskHealth.Signal.IDLE,
            AgentTaskState.QUEUED to AgentTaskHealth.Signal.QUEUED,
            AgentTaskState.BLOCKED to AgentTaskHealth.Signal.BLOCKED,
            AgentTaskState.NEEDS_REVIEW to AgentTaskHealth.Signal.NEEDS_REVIEW,
            AgentTaskState.COMPLETE to AgentTaskHealth.Signal.COMPLETE,
        )
        cases.forEach { (state, signal) ->
            assertEquals(signal, AgentTaskHealth.evaluate(state, false, 0, 100))
            assertEquals(signal, AgentTaskHealth.evaluate(state, true, 100, 100))
        }
        assertNull(AgentTaskHealth.age(0, 100))
        assertEquals("unknown", AgentTaskHealth.labelAge(200, 100))
        assertEquals("1m ago", AgentTaskHealth.labelAge(1000, 61000))
    }
}
