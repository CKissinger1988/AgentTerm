package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class TaskTimeSummaryTest {
    @Test fun countsOnlyLinkedEndedSessionRuntime() {
        val id = "profile:one:100"
        val event = AgentActivityJournal.Event(200, SessionKind.CODEX, AgentActivityJournal.Type.EXITED,
            1, "one", runtimeMs = 5000, taskLink = AgentActivityJournal.TaskLink(id, id))
        val summary = TaskTimeSummary.summarize(listOf(event, event.copy(runtimeMs = null),
            event.copy(type = AgentActivityJournal.Type.TASK_UPDATED), event.copy(taskLink = null)), id)!!
        assertEquals(3, summary.observations)
        assertEquals(5000L, summary.recordedRuntimeMs)
        assertEquals(1, summary.missingRuntime)
        assertEquals("Unavailable", summary.providerUsage)
        assertNull(TaskTimeSummary.summarize(emptyList(), "invalid"))
    }
}
