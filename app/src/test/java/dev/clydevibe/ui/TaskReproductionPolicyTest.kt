package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskReproductionPolicyTest {
    @Test fun allowsOnlyFailedBuildAndTestTasks() {
        assertTrue(TaskReproductionPolicy.canRerun("build", "failed"))
        assertTrue(TaskReproductionPolicy.canRerun("test", "failed"))
    }

    @Test fun rejectsSuccessfulCancelledAndUnknownTasks() {
        assertFalse(TaskReproductionPolicy.canRerun("build", "success"))
        assertFalse(TaskReproductionPolicy.canRerun("test", "cancelled"))
        assertFalse(TaskReproductionPolicy.canRerun("deploy", "failed"))
        assertFalse(TaskReproductionPolicy.canRerun("rm -rf /", "failed"))
    }
    @Test fun repairIdentityContainsOnlyValidatedHeadAndDigest() {
        val head = "a".repeat(40)
        val repair = TaskReproductionPolicy.repairIdentity(head, "abc")!!
        assertEquals(head, repair.head)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", repair.digest)
        assertEquals(repair, TaskReproductionPolicy.restoreRepairIdentity(repair.head, repair.digest))
        assertFalse(repair == TaskReproductionPolicy.repairIdentity(head, "abd"))
        assertEquals(null, TaskReproductionPolicy.repairIdentity("invalid", "abc"))
        assertEquals(null, TaskReproductionPolicy.restoreRepairIdentity(head, "untrusted"))
    }

    @Test fun describesObservedRerunWithoutClaimingAFix() {
        assertEquals("Rerun exited successfully (0).", TaskReproductionPolicy.rerunOutcome("success", 0))
        assertEquals("Rerun failed; inspect the new output.", TaskReproductionPolicy.rerunOutcome("failed", 2))
        assertEquals("Rerun did not finish.", TaskReproductionPolicy.rerunOutcome("stopped", null))
        assertEquals("Rerun did not finish.", TaskReproductionPolicy.rerunOutcome("cancelled", null))
        assertEquals("Rerun result is inconclusive.", TaskReproductionPolicy.rerunOutcome("success", null))
    }

    @Test fun linksOnlyChainsOfUniqueOlderFailures() {
        fun run(id: String, parent: String? = null, task: String = "test", status: String = "failed") =
            TaskReproductionPolicy.RunLink(id, task, status, parent)
        val history = listOf(run("v", "b", status = "success"), run("b", "a"), run("c", "a", "build"),
            run("d", "a", status = "stopped"), run("a"), run("old", "a"))
        assertEquals(listOf(0, 1, 3), TaskReproductionPolicy.linkedRuns(history, 4))
        assertEquals(listOf(1, 4), TaskReproductionPolicy.ancestors(history, 0))
        assertEquals(listOf(1), TaskReproductionPolicy.ancestors(history.dropLast(2), 0))
        assertTrue(TaskReproductionPolicy.ancestors(history, -1).isEmpty())
        assertEquals(listOf(0), TaskReproductionPolicy.linkedRuns(history, 1))
        assertEquals(null, TaskReproductionPolicy.parentIndex(history.dropLast(2), 1))
        assertEquals(null, TaskReproductionPolicy.parentIndex(history + run("a"), 1))
        assertEquals(null, TaskReproductionPolicy.parentIndex(history + run("b"), 1))
        assertEquals(null, TaskReproductionPolicy.parentIndex(listOf(run("a", "a")), 0))
        assertEquals(null, TaskReproductionPolicy.parentIndex(listOf(run("b", "a"), run("a", status = "success")), 0))
    }
}
