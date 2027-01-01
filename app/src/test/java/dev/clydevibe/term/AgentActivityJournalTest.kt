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

    @Test fun filtersByAgentTypeAndSessionOrProfilePrefix() {
        val first = event(3).copy(sessionId = 12, profileId = "profile-Alpha")
        val second = event(2, SessionKind.OPENCODE).copy(sessionId = 2, type = AgentActivityJournal.Type.EXITED)
        val third = event(1).copy(sessionId = 1, profileId = "profile-Beta")
        val history = listOf(first, second, third)
        assertEquals(history, AgentActivityJournal.filter(history, null, null, ""))
        assertEquals(listOf(first, third), AgentActivityJournal.filter(history, SessionKind.CODEX, null, ""))
        assertEquals(listOf(second), AgentActivityJournal.filter(history, null, AgentActivityJournal.Type.EXITED, ""))
        assertEquals(listOf(first), AgentActivityJournal.filter(history, null, null, "#12"))
        assertEquals(listOf(first), AgentActivityJournal.filter(history, SessionKind.CODEX, AgentActivityJournal.Type.TASK_UPDATED, "PROFILE-A"))
        assertTrue(AgentActivityJournal.filter(history, SessionKind.OPENCODE, null, "profile-beta").isEmpty())
        assertTrue(AgentActivityJournal.filter(history, null, null, "0").isEmpty())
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

    @Test fun grokAndFreebuffEventsAreRetainedEncodedAndFilterable() {
        val grok = event(7, SessionKind.GROK).copy(sessionId = 7, profileId = "grok-main")
        val freebuff = event(6, SessionKind.FREEBUFF).copy(
            sessionId = 6,
            profileId = "freebuff-main",
            type = AgentActivityJournal.Type.STARTED,
        )
        val history = listOf(grok, freebuff)

        assertTrue(AgentActivityJournal.isAgent(SessionKind.GROK))
        assertTrue(AgentActivityJournal.isAgent(SessionKind.FREEBUFF))
        assertEquals(history, AgentActivityJournal.decode(AgentActivityJournal.encode(history)))
        assertEquals(listOf(grok), AgentActivityJournal.filter(history, SessionKind.GROK, null, ""))
        assertEquals(listOf(freebuff), AgentActivityJournal.filter(history, null, null, "freebuff"))
    }

    @Test fun recordsProcessObservationAndStillReadsLegacyRows() {
        val observed = event(9).copy(processId = 4321, processRunning = true)
        val ended = event(8).copy(type = AgentActivityJournal.Type.EXITED, exitCode = 0, processId = 4321, processRunning = false)
        val encoded = AgentActivityJournal.encode(listOf(observed, ended))
        assertEquals(listOf(observed, ended), AgentActivityJournal.decode(encoded))
        assertTrue(encoded.contains("4321"))
        val legacy = "7\tCODEX\tSTARTED\t1\tprofile-1\t-\t-\t-"
        val loaded = AgentActivityJournal.decode(legacy)
        assertEquals(1, loaded.size)
        assertNull(loaded.first().processId)
        assertNull(loaded.first().processRunning)
        val dropped = AgentActivityJournal.append(emptyList(), event(3).copy(processId = 0, processRunning = true))
        assertNull(dropped.first().processId)
        assertNull(dropped.first().processRunning)
        assertTrue(AgentActivityJournal.decode("7\tCODEX\tSTARTED\t1\tprofile-1\t-\t-\t-\t-\t1").isEmpty())
        assertTrue(AgentActivityJournal.decode("7\tCODEX\tSTARTED\t1\tprofile-1\t-\t-\t-\t12\tmaybe").isEmpty())
    }

    @Test fun encodesDecodesStartTicksAndDropsMalformedEleventhField() {
        val withTicks = event(10).copy(processId = 77, processRunning = true, processStartTicks = 4242L)
        val encoded = AgentActivityJournal.encode(listOf(withTicks))
        assertEquals(listOf(withTicks), AgentActivityJournal.decode(encoded))
        assertTrue(encoded.endsWith("4242"))
        val tenField = "8\tCODEX\tEXITED\t1\tprofile-1\t-\t0\t1000\t77\t0"
        assertNull(AgentActivityJournal.decode(tenField).first().processStartTicks)
        val validNeighbor = event(11)
        val badTicks = "9\tCODEX\tSTARTED\t1\tprofile-1\t-\t-\t-\t77\t1\t0"
        val good = AgentActivityJournal.encode(listOf(validNeighbor))
        assertEquals(listOf(validNeighbor), AgentActivityJournal.decode("$badTicks\n$good"))
        val noPidTicks = AgentActivityJournal.append(
            emptyList(), event(4).copy(processId = null, processStartTicks = 99L),
        )
        assertNull(noPidTicks.first().processStartTicks)
        val ticksWithoutPid = AgentActivityJournal.encode(
            listOf(event(12).copy(processStartTicks = 99L)),
        )
        assertTrue(ticksWithoutPid.endsWith("-\t-\t-"))
        assertNull(AgentActivityJournal.decode(ticksWithoutPid).first().processStartTicks)
        val dashTicks = "13\tCODEX\tSTARTED\t1\tprofile-1\t-\t-\t-\t77\t1\t-"
        assertNull(AgentActivityJournal.decode(dashTicks).first().processStartTicks)
    }

    @Test fun handoffOutcomesKeepOnlyReviewTabAndCooldownEvents() {
        val approved = event(5).copy(type = AgentActivityJournal.Type.HANDOFF_APPROVED)
        val opened = event(4).copy(type = AgentActivityJournal.Type.HANDOFF_OPENED)
        val failed = event(3).copy(type = AgentActivityJournal.Type.HANDOFF_FAILED)
        val received = event(2).copy(type = AgentActivityJournal.Type.HANDOFF_RECEIVED)
        val cooldown = event(1).copy(type = AgentActivityJournal.Type.COOLDOWN_RECORDED)
        val history = listOf(approved, event(9), opened, event(8).copy(type = AgentActivityJournal.Type.CHECKPOINT_SAVED),
            failed, event(7).copy(type = AgentActivityJournal.Type.STARTED), received, cooldown,
            event(6).copy(type = AgentActivityJournal.Type.EXITED))
        val outcomes = listOf(approved, opened, failed, received, cooldown)
        assertEquals(outcomes, AgentActivityJournal.handoffOutcomes(history))
        assertEquals(outcomes, AgentActivityJournal.decode(AgentActivityJournal.encode(history))
            .let(AgentActivityJournal::handoffOutcomes))
        assertEquals(listOf(failed), AgentActivityJournal.filter(
            AgentActivityJournal.handoffOutcomes(history), null, AgentActivityJournal.Type.HANDOFF_FAILED, ""))
    }

    @Test fun linkedHandoffEventsRoundTripFilterAndRejectMalformedLinks() {
        val lineage = "profile:profile-1:100"
        val link = AgentActivityJournal.TaskLink("profile:profile-2:101", lineage, SessionKind.OPENCODE,
            ProviderFailoverPolicy.FailureClass.QUOTA)
        val first = event(120).copy(type = AgentActivityJournal.Type.HANDOFF_APPROVED, taskLink = link)
        val second = event(119).copy(type = AgentActivityJournal.Type.CHECKPOINT_SAVED, taskLink = link)
        val ordinary = event(118)
        val history = listOf(first, second, ordinary)
        assertEquals(history, AgentActivityJournal.decode(AgentActivityJournal.encode(history)))
        assertEquals(listOf(first, second), AgentActivityJournal.filter(history, null, null, lineage))
        assertEquals(listOf(first, second), AgentActivityJournal.filter(history, SessionKind.OPENCODE, null, ""))
        assertEquals(listOf(first), AgentActivityJournal.filter(history, null, AgentActivityJournal.Type.HANDOFF_APPROVED, lineage))
        val malformed = AgentActivityJournal.encode(listOf(first)).replace(lineage, "not-a-lineage")
        assertTrue(AgentActivityJournal.decode(malformed).isEmpty())
        val unsafe = first.copy(taskLink = link.copy(peer = SessionKind.SHELL))
        assertNull(AgentActivityJournal.append(emptyList(), unsafe).first().taskLink)
        assertFalse(AgentActivityJournal.encode(listOf(unsafe)).contains("SHELL"))
        assertEquals(ordinary, AgentActivityJournal.decode(AgentActivityJournal.encode(listOf(ordinary))).single())
    }
}
