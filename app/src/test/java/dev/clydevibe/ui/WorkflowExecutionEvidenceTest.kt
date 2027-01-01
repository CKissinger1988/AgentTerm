package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class WorkflowExecutionEvidenceTest {
    private val recipeId = "10000000-0000-0000-0000-000000000001"
    private val runId = "20000000-0000-0000-0000-000000000002"
    private val otherRun = "20000000-0000-0000-0000-000000000003"
    private fun run(step: Int, task: String, status: String = "success", exit: Int? = 0,
                    workflow: String = runId, total: Int = 3): WorkflowExecutionEvidence.Run =
        WorkflowExecutionEvidence.Run("30000000-0000-0000-0000-00000000000$step", task, status, exit,
            WorkflowExecutionEvidence.link(workflow, recipeId, step, total))

    @Test fun workflowIdentityLinksDifferentTasksOnlyAfterObservedSuccess() {
        val third = run(3, "bundle", "failed", 1)
        val second = run(2, "test")
        val first = run(1, "build")
        val graph = WorkflowExecutionEvidence.graph(listOf(third, second, first), 0)!!
        assertEquals(listOf(1 to 2, 2 to 3), graph.edges)
        assertEquals(listOf("build", "test", "bundle"), graph.steps.map { it.run.task })
        assertTrue(graph.render().contains("Step 2 → Step 3"))
        assertTrue(graph.render().contains("failed · exit 1"))
        assertTrue(graph.render().contains("not proof of dependency"))
    }

    @Test fun missingStepsAndOtherRunsNeverCreateInventedEdges() {
        val third = run(3, "test", "failed", 1)
        val first = run(1, "build")
        val unrelated = run(2, "build", workflow = otherRun)
        val graph = WorkflowExecutionEvidence.graph(listOf(third, unrelated, first), 0)!!
        assertTrue(graph.edges.isEmpty())
        assertTrue(graph.render().contains("2. Not retained or not run"))
        assertEquals(2, graph.steps.size)
        assertNull(WorkflowExecutionEvidence.graph(listOf(first.copy(link = null)), 0))
    }

    @Test fun ambiguousOrImpossibleHistoryFailsClosed() {
        val second = run(2, "test")
        val first = run(1, "build")
        assertNull(WorkflowExecutionEvidence.graph(listOf(first, second), 0))
        assertNull(WorkflowExecutionEvidence.graph(listOf(second, first.copy(exitCode = null)), 0))
        assertNull(WorkflowExecutionEvidence.graph(listOf(second.copy(exitCode = 1), first), 0))
        assertNull(WorkflowExecutionEvidence.graph(listOf(second, first.copy(id = second.id)), 0))
        assertNull(WorkflowExecutionEvidence.graph(listOf(second, first.copy(link = second.link)), 0))
        assertNull(WorkflowExecutionEvidence.graph(listOf(second, run(1, "build", total = 2)), 0))
        assertNull(WorkflowExecutionEvidence.graph(listOf(second, first.copy(task = "rm -rf")), 0))
    }

    @Test fun persistedIdentityIsExactAndLegacyOrMalformedMetadataIsNotLinked() {
        val item = org.json.JSONObject().put("recipeStep", "Build checks · 2/3 · 20000000")
        assertNull(WorkflowExecutionEvidence.readLink(item))
        val link = WorkflowExecutionEvidence.link(runId, recipeId, 2, 3)!!
        WorkflowExecutionEvidence.writeLink(item, link)
        assertEquals(link, WorkflowExecutionEvidence.readLink(org.json.JSONObject(item.toString())))
        item.put("workflowStep", "2")
        assertNull(WorkflowExecutionEvidence.readLink(item))
        item.put("exitCode", "0")
        assertNull(WorkflowExecutionEvidence.strictInt(item, "exitCode"))
        item.put("exitCode", 0)
        assertEquals(0, WorkflowExecutionEvidence.strictInt(item, "exitCode"))
        item.put("exitCode", 1L shl 40)
        assertNull(WorkflowExecutionEvidence.strictInt(item, "exitCode"))
    }

    @Test fun failedEarlierStepStillYieldsGraphWithoutSuccessfulEdgeFromIt() {
        val second = run(2, "test")
        val first = run(1, "build", status = "failed", exit = 1)
        val graph = WorkflowExecutionEvidence.graph(listOf(second, first), 0)!!
        assertTrue(graph.edges.isEmpty())
        assertEquals(listOf("build", "test"), graph.steps.map { it.run.task })
        val text = graph.render()
        assertTrue(text.contains("failed · exit 1"))
        assertTrue(text.contains("Later step(s) were retained after a non-success predecessor."))
        assertTrue(text.contains("not proof of dependency"))
        assertTrue(text.contains("or causality"))
    }

    @Test fun laterRetainedStepAfterStoppedPredecessorIsObservedNotCausal() {
        val third = run(3, "bundle")
        val second = run(2, "test", status = "stopped", exit = null)
        val first = run(1, "build")
        val graph = WorkflowExecutionEvidence.graph(listOf(third, second, first), 0)!!
        assertEquals(listOf(1 to 2), graph.edges)
        assertFalse(graph.render().contains("Step 2 → Step 3"))
        assertTrue(graph.render().contains("Later step(s) were retained after a non-success predecessor."))
        assertTrue(graph.render().contains("or causality"))
    }

    @Test fun diagnosisIncludesBoundedObservedWorkflowContext() {
        val graph = WorkflowExecutionEvidence.graph(listOf(run(2, "test", "failed", 1), run(1, "build")), 0)!!
        val prompt = DebugAssist.createPrompt("demo", "test", 1, null, "test failed", graph.render())!!
        assertTrue(prompt.contains("Step 1 → Step 2"))
        assertTrue(prompt.contains("not proof of dependency"))
        assertTrue(prompt.contains("do not apply it"))
    }

    @Test fun cursorStoresFullIdentityAndValidatesBounds() {
        val recipe = WorkflowRecipe.validate(recipeId, "Build checks", listOf("build", "test"))!!
        val cursor = WorkflowRecipe.Cursor(runId, recipe, 1)
        assertEquals(WorkflowExecutionEvidence.Link(runId, recipeId, 2, 2), WorkflowExecutionEvidence.fromCursor(cursor))
        assertNull(WorkflowExecutionEvidence.link(runId.take(8), recipeId, 1, 3))
        assertNull(WorkflowExecutionEvidence.link(runId, recipeId, 4, 3))
        assertNull(WorkflowExecutionEvidence.link(runId, recipeId, 0, 3))
        assertNull(WorkflowExecutionEvidence.link(runId, recipeId, 1, 7))
    }
}
