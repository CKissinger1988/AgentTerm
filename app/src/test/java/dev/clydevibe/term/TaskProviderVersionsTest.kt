package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class TaskProviderVersionsTest {
    private val first = ProviderInventoryHistory.Observation(100, SessionKind.CODEX, true, "1.2.3",
        ProviderLocalStatus.Architecture.LAUNCHER)
    private val task = TaskInbox.create("Review code", TaskInbox.Priority.NORMAL, 90)!!

    @Test fun linksExactTaskTextAndComparesOnlySameProvider() {
        val one = TaskProviderVersions.link(emptyList(), task, first, 110)!!
        val newer = first.copy(at = 120, version = "1.2.4")
        val two = TaskProviderVersions.link(one, task, newer, 130)!!
        assertEquals(two, TaskProviderVersions.decode(TaskProviderVersions.encode(two)))
        assertEquals(2, TaskProviderVersions.current(two, task).size)
        assertTrue(TaskProviderVersions.current(two, task.copy(text = "Different request")).isEmpty())
        assertTrue(TaskProviderVersions.describe(two).contains("package version changed"))
        assertNull(TaskProviderVersions.link(two, task, first, 140))
        assertNull(TaskProviderVersions.link(two, task, newer, 119))
    }

    @Test fun rejectsMalformedAndBoundsHistoryWithoutEviction() {
        var rows = emptyList<TaskProviderVersions.Record>()
        repeat(TaskProviderVersions.MAX_PER_TASK) { index ->
            rows = TaskProviderVersions.link(rows, task, first.copy(at = 100L + index), 200)!!
        }
        assertNull(TaskProviderVersions.link(rows, task, first.copy(at = 150), 200))
        assertNull(TaskProviderVersions.decode("not json"))
        assertNull(TaskProviderVersions.decode(TaskProviderVersions.encode(rows).replace(task.id, "invalid")))
        assertNull(TaskProviderVersions.link(emptyList(), task, first.copy(version = "secret"), 110))
    }
}
