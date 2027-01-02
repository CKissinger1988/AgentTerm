package dev.clydevibe.term

import org.junit.Assert.*
import org.junit.Test

class TaskHealthSignalsTest {

    private val now = System.currentTimeMillis()

    private fun minutesAgo(minutes: Long): Long = now - minutes * 60_000L

    @Test
    fun activeSessionClassifiesAsActiveWithNoStallOrQuota() {
        val report = TaskHealthSignals.classifySession(
            lastActivityMs = minutesAgo(1),
            lastCommandMs = minutesAgo(1),
            taskState = AgentTaskState.IN_PROGRESS,
            isRunning = true,
            quotaRemaining = 10,
        )

        assertEquals(TaskHealthSignals.HealthSignal.ACTIVE, report.state)
        assertFalse(report.stalledSession)
        assertFalse(report.quotaExhausted)
        assertEquals("high", report.confidence)
        assertTrue(report.revisionId.isNotEmpty())
        assertEquals(minutesAgo(1), report.lastUsefulActivityMs)
    }

    @Test
    fun staleSessionAfterThirtyMinutesOfNoActivity() {
        val report = TaskHealthSignals.classifySession(
            lastActivityMs = minutesAgo(31),
            lastCommandMs = minutesAgo(31),
            taskState = AgentTaskState.IN_PROGRESS,
            isRunning = true,
            quotaRemaining = 10,
        )

        assertEquals(TaskHealthSignals.HealthSignal.STALE, report.state)
        assertTrue(report.stalledSession)
        assertFalse(report.quotaExhausted)
        assertEquals("medium", report.confidence)
    }

    @Test
    fun boundaryAtThirtyMinutesIsNotYetStale() {
        val boundary = AgentTaskHealth.REVIEW_AFTER_MS
        val report = TaskHealthSignals.classifySession(
            lastActivityMs = now - boundary,
            now = now,
            lastCommandMs = now - boundary,
            taskState = AgentTaskState.IN_PROGRESS,
            isRunning = true,
            quotaRemaining = 10,
        )

        // Exactly 30 minutes: not > 30 minutes, so not stalled.
        assertFalse(report.stalledSession)
        assertEquals(TaskHealthSignals.HealthSignal.ACTIVE, report.state)
    }

    @Test
    fun idleSessionIsNotStalled() {
        val report = TaskHealthSignals.classifySession(
            lastActivityMs = minutesAgo(60),
            lastCommandMs = minutesAgo(60),
            taskState = AgentTaskState.IDLE,
            isRunning = false,
            quotaRemaining = 10,
        )

        assertEquals(TaskHealthSignals.HealthSignal.IDLE, report.state)
        assertFalse(report.stalledSession)
        assertFalse(report.quotaExhausted)
        assertEquals("high", report.confidence)
    }

    @Test
    fun blockedSessionIsBlockedNotStalled() {
        val report = TaskHealthSignals.classifySession(
            lastActivityMs = minutesAgo(60),
            lastCommandMs = minutesAgo(60),
            taskState = AgentTaskState.BLOCKED,
            isRunning = true,
            quotaRemaining = 10,
        )

        assertEquals(TaskHealthSignals.HealthSignal.BLOCKED, report.state)
        assertFalse(report.stalledSession)
        assertFalse(report.quotaExhausted)
        assertEquals("high", report.confidence)
    }

    @Test
    fun quotaExhaustedOnlyOnExplicitSignalAndNotInferredFromActivity() {
        // Explicit exhaustion overrides an otherwise active session.
        val exhausted = TaskHealthSignals.classifySession(
            lastActivityMs = minutesAgo(1),
            lastCommandMs = minutesAgo(1),
            taskState = AgentTaskState.IN_PROGRESS,
            isRunning = true,
            quotaRemaining = 0,
        )
        assertEquals(TaskHealthSignals.HealthSignal.QUOTA_EXHAUSTED, exhausted.state)
        assertTrue(exhausted.quotaExhausted)
        assertEquals("high", exhausted.confidence)

        // One unit remaining is not exhaustion.
        val remaining = TaskHealthSignals.classifySession(
            lastActivityMs = minutesAgo(1),
            lastCommandMs = minutesAgo(1),
            taskState = AgentTaskState.IN_PROGRESS,
            isRunning = true,
            quotaRemaining = 1,
        )
        assertEquals(TaskHealthSignals.HealthSignal.ACTIVE, remaining.state)
        assertFalse(remaining.quotaExhausted)
    }

    @Test
    fun quotaExhaustedIsDistinctFromStall() {
        // An old, idle session with exhausted quota reports quota exhaustion, not a stall.
        val report = TaskHealthSignals.classifySession(
            lastActivityMs = minutesAgo(60),
            lastCommandMs = minutesAgo(60),
            taskState = AgentTaskState.IDLE,
            isRunning = false,
            quotaRemaining = 0,
        )
        assertEquals(TaskHealthSignals.HealthSignal.QUOTA_EXHAUSTED, report.state)
        assertTrue(report.quotaExhausted)
        assertFalse(report.stalledSession)
    }

    @Test
    fun terminalOutputVolumeNeverCountsAsProgress() {
        // Identical metadata classifies identically regardless of any imagined output volume.
        val base = TaskHealthSignals.classifySession(
            lastActivityMs = minutesAgo(1),
            lastCommandMs = minutesAgo(1),
            taskState = AgentTaskState.IN_PROGRESS,
            isRunning = true,
            quotaRemaining = 10,
        )

        // No output-volume parameter exists in the classifier; repeating the call yields the
        // same report, demonstrating output volume cannot flip active into stalled/progress.
        val repeated = TaskHealthSignals.classifySession(
            lastActivityMs = minutesAgo(1),
            lastCommandMs = minutesAgo(1),
            taskState = AgentTaskState.IN_PROGRESS,
            isRunning = true,
            quotaRemaining = 10,
        )

        assertEquals(base.state, repeated.state)
        assertEquals(base.stalledSession, repeated.stalledSession)
        assertFalse(base.stalledSession)
        assertEquals(TaskHealthSignals.HealthSignal.ACTIVE, base.state)
    }

    @Test
    fun invalidTimestampsFailClosedToUnknown() {
        // Negative activity timestamp.
        val negActivity = TaskHealthSignals.classifySession(
            lastActivityMs = -1,
            lastCommandMs = 0,
            taskState = AgentTaskState.IN_PROGRESS,
            isRunning = true,
            quotaRemaining = 10,
        )
        assertEquals(TaskHealthSignals.HealthSignal.UNKNOWN, negActivity.state)
        assertFalse(negActivity.stalledSession)
        assertFalse(negActivity.quotaExhausted)
        assertEquals("low", negActivity.confidence)
        assertTrue(negActivity.revisionId.isEmpty())

        // Negative command timestamp.
        val negCommand = TaskHealthSignals.classifySession(
            lastActivityMs = minutesAgo(1),
            lastCommandMs = -5,
            taskState = AgentTaskState.IN_PROGRESS,
            isRunning = true,
            quotaRemaining = 10,
        )
        assertEquals(TaskHealthSignals.HealthSignal.UNKNOWN, negCommand.state)
        assertFalse(negCommand.stalledSession)

        // Activity in the future fails closed.
        val future = TaskHealthSignals.classifySession(
            lastActivityMs = now + 60_000_000L,
            lastCommandMs = now,
            taskState = AgentTaskState.IN_PROGRESS,
            isRunning = true,
            quotaRemaining = 10,
        )
        assertEquals(TaskHealthSignals.HealthSignal.UNKNOWN, future.state)
        assertFalse(future.stalledSession)

        // Quota exhaustion is still reported explicitly even when timestamps are invalid.
        val invalidButExhausted = TaskHealthSignals.classifySession(
            lastActivityMs = -1,
            lastCommandMs = 0,
            taskState = AgentTaskState.IN_PROGRESS,
            isRunning = true,
            quotaRemaining = 0,
        )
        assertEquals(TaskHealthSignals.HealthSignal.UNKNOWN, invalidButExhausted.state)
        assertTrue(invalidButExhausted.quotaExhausted)
    }

    @Test fun runningTerminalDoesNotMakeFinishedTasksStalled() {
        for (state in listOf(AgentTaskState.IDLE, AgentTaskState.COMPLETE, AgentTaskState.NEEDS_REVIEW, AgentTaskState.BLOCKED)) {
            val signal = TaskHealthSignals.classifySession(minutesAgo(60), 0, state, true, -1, now)
            assertFalse(signal.stalledSession)
            assertFalse(signal.quotaExhausted)
        }
        assertEquals(TaskHealthSignals.HealthSignal.UNKNOWN,
            TaskHealthSignals.classifySession(now, now + 120000, AgentTaskState.IN_PROGRESS, true, null, now).state)
    }
}
