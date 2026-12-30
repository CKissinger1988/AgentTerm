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
    @Test fun describesObservedRerunWithoutClaimingAFix() {
        assertEquals("Rerun exited successfully (0).", TaskReproductionPolicy.rerunOutcome("success", 0))
        assertEquals("Rerun failed; inspect the new output.", TaskReproductionPolicy.rerunOutcome("failed", 2))
        assertEquals("Rerun did not finish.", TaskReproductionPolicy.rerunOutcome("stopped", null))
        assertEquals("Rerun did not finish.", TaskReproductionPolicy.rerunOutcome("cancelled", null))
        assertEquals("Rerun result is inconclusive.", TaskReproductionPolicy.rerunOutcome("success", null))
    }
}
