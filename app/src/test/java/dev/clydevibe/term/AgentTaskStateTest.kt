package dev.clydevibe.term

import org.junit.Assert.assertEquals
import org.junit.Test

class AgentTaskStateTest {
    @Test fun restoresKnownTaskStates() {
        AgentTaskState.values().forEach { state ->
            assertEquals(state, AgentTaskState.fromStored(state.name))
        }
    }

    @Test fun unknownOrMissingStoredStateFallsBackToIdle() {
        assertEquals(AgentTaskState.IDLE, AgentTaskState.fromStored(null))
        assertEquals(AgentTaskState.IDLE, AgentTaskState.fromStored(""))
        assertEquals(AgentTaskState.IDLE, AgentTaskState.fromStored("NOT_A_REAL_STATE"))
    }
}
