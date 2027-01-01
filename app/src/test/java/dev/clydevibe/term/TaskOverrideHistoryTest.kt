package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class TaskOverrideHistoryTest {
    @Test fun recordsBothConditionsAndPreservesChronologicalAttemptsWithoutReplay() {
        val prerequisite = TaskInbox.create("Prerequisite", TaskInbox.Priority.NORMAL, 100)!!
        val child = TaskInbox.create("Dependent", TaskInbox.Priority.NORMAL, 100)!!
        val dependency = TaskInbox.changeDependencies(listOf(prerequisite, child), child, setOf(prerequisite.id), 101)!!
        val scheduled = TaskInbox.changeSchedule(dependency, TaskWorkWindow.Schedule(1000, 2000), 102)!!
        val timing = TaskWorkWindow.review(scheduled.schedule, scheduled.updatedAt, 110, true)
        val first = TaskInbox.prepare(scheduled, SessionKind.CODEX, 110, listOf(prerequisite, scheduled),
            setOf(prerequisite.id), "Owner prerequisite exception", timing, "Owner window exception")!!
        assertEquals(listOf(TaskOverrideHistory.Kind.DEPENDENCY, TaskOverrideHistory.Kind.WORK_WINDOW), first.overrideHistory.map { it.kind })
        assertTrue(first.overrideHistory.all { it.attempt == first.attempt })
        val requeued = TaskInbox.requeue(TaskInbox.receipt(first, first.attempt!!, false, 120)!!, 130)!!
        val now = TaskWorkWindow.review(requeued.schedule, requeued.updatedAt, 140, true)
        assertNull(TaskInbox.prepare(requeued, SessionKind.CODEX, 140, listOf(prerequisite, requeued), timingReview = now))
        val second = TaskInbox.prepare(requeued, SessionKind.CODEX, 140, listOf(prerequisite, requeued),
            setOf(prerequisite.id), "Second prerequisite exception", now, "Second window exception")!!
        assertEquals(4, second.overrideHistory.size)
        assertEquals(listOf(110L, 110L, 140L, 140L), second.overrideHistory.map { it.at })
        assertEquals(listOf(prerequisite, second), TaskInbox.decode(TaskInbox.encode(listOf(prerequisite, second))))
        assertNull(TaskInbox.clearOverrideHistory(second, 150))
        val done = TaskInbox.receipt(second, second.attempt!!, false, 150)!!
        val cleared = TaskInbox.clearOverrideHistory(done, 160)!!
        assertTrue(cleared.overrideHistory.isEmpty())
        assertNull(cleared.lastOverride)
        assertNull(cleared.lastWindowOverride)
        val legacy = JSONArray(TaskInbox.encode(listOf(prerequisite, second)))
        legacy.getJSONObject(1).remove("overrideHistory")
        assertEquals(second.overrideHistory.takeLast(2), TaskInbox.decode(legacy.toString())!!.last().overrideHistory)
    }

    @Test fun refusesOverflowAndInconsistentLastDecision() {
        var child = TaskInbox.create("Scheduled", TaskInbox.Priority.NORMAL, 100)!!
        child = TaskInbox.changeSchedule(child, TaskWorkWindow.Schedule(10000), 101)!!
        repeat(TaskOverrideHistory.MAX_EVENTS) { index ->
            val now = 110L + index * 3
            val timing = TaskWorkWindow.review(child.schedule, child.updatedAt, now, false)
            val attempt = TaskInbox.prepare(child, SessionKind.CODEX, now, timingReview = timing, windowReason = "Owner exception")!!
            child = TaskInbox.requeue(TaskInbox.receipt(attempt, attempt.attempt!!, false, now + 1)!!, now + 2)!!
        }
        val timing = TaskWorkWindow.review(child.schedule, child.updatedAt, 500, false)
        assertNull(TaskInbox.prepare(child, SessionKind.CODEX, 500, timingReview = timing, windowReason = "No room"))
        assertFalse(TaskInbox.validGraph(listOf(child.copy(lastWindowOverride = null))))
        assertNotNull(TaskInbox.clearOverrideHistory(child, 500))
    }
}
