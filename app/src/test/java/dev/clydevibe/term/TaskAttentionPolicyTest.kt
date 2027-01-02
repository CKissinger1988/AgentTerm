package dev.clydevibe.term

import org.junit.Assert.*
import org.junit.Test

class TaskAttentionPolicyTest {
    @Test fun optInAndMetadataOnly() {
        assertTrue(TaskAttentionPolicy.Settings().events.isEmpty())
        assertNull(TaskAttentionPolicy.event(AgentTaskHealth.Signal.ACTIVE))
        assertNull(TaskAttentionPolicy.event(AgentTaskHealth.Signal.COMPLETE))
        assertEquals(TaskAttentionPolicy.Event.STALE, TaskAttentionPolicy.event(AgentTaskHealth.Signal.REVIEW_STALE))
        assertEquals(TaskAttentionPolicy.Event.UNAVAILABLE, TaskAttentionPolicy.event(AgentTaskHealth.Signal.PROCESS_UNAVAILABLE))
        assertEquals(TaskAttentionPolicy.Event.BLOCKED, TaskAttentionPolicy.event(AgentTaskHealth.Signal.BLOCKED))
        assertEquals(TaskAttentionPolicy.Event.REVIEW, TaskAttentionPolicy.event(AgentTaskHealth.Signal.NEEDS_REVIEW))
    }

    @Test fun localWindowBoundariesAndOvernight() {
        val night = TaskAttentionPolicy.Settings(quietStart = 22 * 60, quietEnd = 7 * 60)
        assertFalse(night.quiet(21 * 60 + 59))
        assertTrue(night.quiet(22 * 60))
        assertTrue(night.quiet(0))
        assertTrue(night.quiet(6 * 60 + 59))
        assertFalse(night.quiet(7 * 60))
        val day = night.copy(quietStart = 8 * 60, quietEnd = 10 * 60)
        assertTrue(day.quiet(8 * 60))
        assertFalse(day.quiet(10 * 60))
        assertFalse(day.copy(quietEnd = 8 * 60).quiet(8 * 60))
        assertEquals(23 * 60 + 59, TaskAttentionPolicy.parseMinute("23:59"))
        assertNull(TaskAttentionPolicy.parseMinute("24:00"))
        assertNull(TaskAttentionPolicy.parseMinute("09:60"))
        assertNull(TaskAttentionPolicy.parseMinute("9:00"))
        assertEquals("00:05", TaskAttentionPolicy.formatMinute(5))
    }

    @Test fun quietDefersNewAlertsAndRepeatedPollingDoesNotRepost() {
        val first = TaskAttentionPolicy.transition(setOf("a"), emptySet(), false)
        assertFalse(first.post)
        assertTrue(first.cancel)
        assertTrue(first.retained.isEmpty())
        val posted = TaskAttentionPolicy.transition(setOf("a"), first.retained, true)
        assertTrue(posted.post)
        assertEquals(setOf("a"), posted.retained)
        assertFalse(TaskAttentionPolicy.transition(setOf("a"), posted.retained, true).post)
        val second = TaskAttentionPolicy.transition(setOf("a", "b"), posted.retained, false)
        assertEquals(setOf("a"), second.retained)
        assertTrue(TaskAttentionPolicy.transition(setOf("a", "b"), second.retained, true).post)
        val resolved = TaskAttentionPolicy.transition(emptySet(), setOf("a", "b"), true)
        assertTrue(resolved.cancel)
        assertTrue(resolved.retained.isEmpty())
        assertFalse(resolved.post)
    }
    @Test fun onlyPreparedOrUnconfirmedRequestsNeedOwnerDecision() {
        assertTrue(TaskAttentionPolicy.awaitsDecision(TaskInbox.State.PREPARED))
        assertTrue(TaskAttentionPolicy.awaitsDecision(TaskInbox.State.UNCONFIRMED))
        assertFalse(TaskAttentionPolicy.awaitsDecision(TaskInbox.State.QUEUED))
        assertFalse(TaskAttentionPolicy.awaitsDecision(TaskInbox.State.PREPARING))
        assertFalse(TaskAttentionPolicy.awaitsDecision(TaskInbox.State.COMPLETE))
    }
    @Test fun routesPreserveLegacyAndroidAndCountVisibleIdentitiesOnce() {
        val blocked = TaskAttentionPolicy.Event.BLOCKED
        val review = TaskAttentionPolicy.Event.REVIEW
        val decision = TaskAttentionPolicy.Event.DECISION
        val android = TaskAttentionPolicy.Surface.ANDROID
        val inApp = TaskAttentionPolicy.Surface.IN_APP
        val desktop = TaskAttentionPolicy.Surface.DESKTOP
        val legacy = TaskAttentionPolicy.Settings(events = setOf(blocked))
        assertEquals(setOf(android), legacy.routesFor(blocked))
        val settings = TaskAttentionPolicy.Settings(
            events = setOf(blocked, review, decision),
            routes = mapOf(blocked to setOf(android, inApp, desktop),
                review to setOf(desktop), decision to setOf(inApp)),
        )
        val keys = mapOf("a" to blocked, "b" to blocked, "c" to review, "d" to decision)
        assertEquals(setOf("a", "b"), TaskAttentionPolicy.androidKeys(keys, settings))
        assertEquals(mapOf(blocked to 2, decision to 1), TaskAttentionPolicy.visibleCounts(keys, settings, false))
        assertEquals(mapOf(blocked to 2, review to 1, decision to 1),
            TaskAttentionPolicy.visibleCounts(keys, settings, true))
        assertTrue(TaskAttentionPolicy.visibleCounts(keys, legacy, true).isEmpty())
        assertTrue(TaskAttentionPolicy.androidKeys(keys, TaskAttentionPolicy.Settings()).isEmpty())
    }
}
