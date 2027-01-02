package dev.clydevibe.term

import org.junit.Assert.*
import org.junit.Test

class TaskDependencyImpactTest {
    private fun task(text: String) = TaskInbox.create(text, TaskInbox.Priority.NORMAL, 100)!!

    @Test fun reportsTransitiveLinksOnceAtShortestDepth() {
        val a = task("A")
        val b = task("B").copy(prerequisites = setOf(a.id))
        val c = task("C").copy(prerequisites = setOf(a.id, b.id))
        val d = task("D").copy(prerequisites = setOf(c.id))
        val entries = listOf(a, b, c, d)
        val down = TaskDependencyImpact.inspect(entries, a)!!
        assertEquals(setOf(TaskDependencyImpact.Link(b.id, 1), TaskDependencyImpact.Link(c.id, 1),
            TaskDependencyImpact.Link(d.id, 2)), down.dependents.toSet())
        val up = TaskDependencyImpact.inspect(entries, d)!!
        assertEquals(setOf(TaskDependencyImpact.Link(c.id, 1), TaskDependencyImpact.Link(b.id, 2),
            TaskDependencyImpact.Link(a.id, 2)), up.prerequisites.toSet())
        assertTrue(up.dependents.isEmpty())
    }

    @Test fun graphPreservesDiamondEdgesAndBlockingStates() {
        val a = task("A").copy(state = TaskInbox.State.COMPLETE)
        val b = task("B").copy(prerequisites = setOf(a.id))
        val c = task("C").copy(prerequisites = setOf(a.id))
        val d = task("D").copy(prerequisites = setOf(b.id, c.id))
        val graph = TaskDependencyImpact.graph(listOf(a, b, c, d), d)!!
        assertEquals(setOf(a.id, b.id, c.id, d.id), graph.nodes.toSet())
        assertEquals(setOf(TaskDependencyImpact.Edge(a.id, b.id, false),
            TaskDependencyImpact.Edge(a.id, c.id, false), TaskDependencyImpact.Edge(b.id, d.id, true),
            TaskDependencyImpact.Edge(c.id, d.id, true)), graph.edges.toSet())
    }

    @Test fun rejectsCyclesMissingAndStaleEntries() {
        val a = task("A")
        val b = task("B").copy(prerequisites = setOf(a.id))
        val cyclic = a.copy(prerequisites = setOf(b.id))
        assertNull(TaskDependencyImpact.inspect(listOf(cyclic, b), cyclic))
        assertNull(TaskDependencyImpact.inspect(listOf(b), b))
        assertNull(TaskDependencyImpact.inspect(listOf(a), a.copy(text = "Changed")))
    }

    @Test fun rootBlockersFollowOnlyIncompletePrerequisites() {
        val a = task("A")
        val b = task("B").copy(prerequisites = setOf(a.id))
        val c = task("C").copy(prerequisites = setOf(b.id))
        val report = TaskDependencyImpact.inspect(listOf(a, b, c), c)!!
        assertEquals(listOf(TaskDependencyImpact.Link(b.id, 1)), report.directBlockers)
        assertEquals(listOf(TaskDependencyImpact.Link(a.id, 2)), report.rootBlockers)
        val completed = b.copy(state = TaskInbox.State.COMPLETE)
        val after = TaskDependencyImpact.inspect(listOf(a, completed, c), c)!!
        assertTrue(after.directBlockers.isEmpty())
        assertTrue(after.rootBlockers.isEmpty())
    }
}
