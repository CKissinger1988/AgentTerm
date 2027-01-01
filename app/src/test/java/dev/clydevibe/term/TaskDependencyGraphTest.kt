package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class TaskDependencyGraphTest {
    private fun item(name: String) = TaskInbox.create(name, TaskInbox.Priority.NORMAL, 100)!!

    @Test fun blocksMissingOutputsAndRequiresExactExplicitOverride() {
        val base = item("Prerequisite")
        val dependent = item("Dependent").copy(prerequisites = setOf(base.id))
        val rows = listOf(base, dependent)
        assertEquals(setOf(base.id), TaskInbox.blockers(rows, dependent))
        assertNull(TaskInbox.prepare(dependent, SessionKind.CODEX, 110, rows))
        assertNull(TaskInbox.prepare(dependent, SessionKind.CODEX, 110, rows, setOf(base.id), ""))
        val decision = TaskInbox.prepare(dependent, SessionKind.CODEX, 110, rows, setOf(base.id), "Owner approved exception")!!
        val restored = TaskInbox.decode(TaskInbox.encode(listOf(base, decision)))!!.last()
        assertEquals(setOf(base.id), restored.lastOverride!!.blocked)
        assertEquals("Owner approved exception", restored.lastOverride!!.reason)
        val done = TaskInbox.complete(base, 115)!!
        val ready = listOf(done, dependent)
        assertTrue(TaskInbox.blockers(ready, dependent)!!.isEmpty())
        assertNotNull(TaskInbox.prepare(dependent, SessionKind.CODEX, 120, ready))
        assertNull(TaskInbox.prepare(dependent, SessionKind.CODEX, 120, ready, setOf(base.id), "Old review"))
    }

    @Test fun refusesCyclesDanglingPrerequisitesAndDeletionWithDownstream() {
        val a = item("A")
        val b = item("B").copy(prerequisites = setOf(a.id))
        assertTrue(TaskInbox.validGraph(listOf(a, b)))
        assertNull(TaskInbox.changeDependencies(listOf(a, b), a, setOf(b.id), 101))
        assertNull(TaskInbox.changeDependencies(listOf(a, b), a, setOf(a.id), 101))
        assertFalse(TaskInbox.validGraph(listOf(b)))
        assertTrue(runCatching { TaskInbox.encode(listOf(b)) }.isFailure)
        assertNull(TaskInbox.decode(TaskInbox.encode(listOf(a, b)).replace(a.id, b.id)))
    }
}
