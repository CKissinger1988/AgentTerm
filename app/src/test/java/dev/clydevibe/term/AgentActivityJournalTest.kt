package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class AgentActivityJournalTest {
    private fun event(time: Long, kind: SessionKind = SessionKind.CODEX) = AgentActivityJournal.Event(
        time, kind, AgentActivityJournal.Type.TASK_UPDATED, 1, "profile-1", AgentTaskState.NEEDS_REVIEW, null, null,
    )

    @Test fun boundedNewestFirstRoundTrip() {
        var history = emptyList<AgentActivityJournal.Event>()
        for (time in 1L..150L) history = AgentActivityJournal.append(history, event(time))
        assertEquals(120, history.size)
        assertEquals(150L, history.first().atMs)
        assertEquals(31L, history.last().atMs)
        assertEquals(history, AgentActivityJournal.decode(AgentActivityJournal.encode(history)))
    }

    @Test fun rejectsShellAndMalformedEntriesAndDoesNotEncodeFreeFormIds() {
        assertTrue(AgentActivityJournal.append(emptyList(), event(1, SessionKind.SHELL)).isEmpty())
        assertTrue(AgentActivityJournal.decode("bad record").isEmpty())
        val unsafe = event(2).copy(profileId = "secret\tfield\n")
        val sanitized = AgentActivityJournal.append(emptyList(), unsafe)
        assertNull(sanitized.first().profileId)
        assertFalse(AgentActivityJournal.encode(sanitized).contains("secret"))
        val valid = AgentActivityJournal.encode(listOf(event(5)))
        assertEquals(listOf(event(5)), AgentActivityJournal.decode("bad\n$valid"))
    }
}
