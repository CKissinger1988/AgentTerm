package dev.clydevibe.ui

import dev.clydevibe.term.TaskAcceptance
import org.junit.Assert.*
import org.junit.Test

class TaskRegressionWatchTest {
    private fun run(status: String, time: Long, task: String = "test", project: String = "a".repeat(64)) =
        TaskRegressionWatch.Run(TaskAcceptance.Evidence(project, java.util.UUID.randomUUID().toString(),
            task, time, 100, status, if (status == "success") 0 else 1, "b".repeat(64)),
            TaskRegressionWatch.commandDigest("run $task"), null, null)

    @Test fun comparesOnlyNewerSameProjectSameTaskAndDoesNotInferCause() {
        val baseline = run("success", 100)
        val failure = run("failed", 200)
        assertEquals(TaskRegressionWatch.Outcome.REGRESSION_WARNING, TaskRegressionWatch.compare(baseline, failure))
        assertEquals(TaskRegressionWatch.Outcome.RECOVERY_OBSERVED, TaskRegressionWatch.compare(failure, run("success", 300)))
        assertEquals(TaskRegressionWatch.Outcome.SAME_RESULT, TaskRegressionWatch.compare(baseline, run("success", 300)))
        assertEquals(TaskRegressionWatch.Outcome.INCONCLUSIVE, TaskRegressionWatch.compare(baseline, run("stopped", 300)))
        assertNull(TaskRegressionWatch.compare(baseline, run("failed", 100)))
        assertNull(TaskRegressionWatch.compare(baseline, run("failed", 300, task = "build")))
        assertNull(TaskRegressionWatch.compare(baseline, run("failed", 300, project = "c".repeat(64))))
        assertTrue(TaskRegressionWatch.render(baseline, failure)!!.contains("do not prove"))
        assertTrue(TaskRegressionWatch.render(baseline, failure.copy(commandDigest = null))!!.contains("Unknown"))
        assertTrue(TaskRegressionWatch.render(baseline, failure.copy(commandDigest = "c".repeat(64)))!!.contains("Changed recorded command"))
    }

    @Test fun baselineRoundTripBindsExactProjectAndTaskWithoutLogContents() {
        val baseline = run("success", 100).copy(before = WorkspaceResourceContext.Sample(100, 0, 1, null, null, null, null))
        val raw = TaskRegressionWatch.encode(baseline)
        assertEquals(baseline, TaskRegressionWatch.decode(raw, baseline.evidence.project, "test"))
        assertNull(TaskRegressionWatch.decode(raw, baseline.evidence.project, "build"))
        assertNull(TaskRegressionWatch.decode(raw, "c".repeat(64), "test"))
        assertNull(TaskRegressionWatch.decode(raw.replace("\"started\":100", "\"started\":\"100\""), baseline.evidence.project, "test"))
        assertFalse(raw.contains("run test"))
    }
}
