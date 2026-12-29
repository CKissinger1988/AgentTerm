package dev.clydevibe.ui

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
}
