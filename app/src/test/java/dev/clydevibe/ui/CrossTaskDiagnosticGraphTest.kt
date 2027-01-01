package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class CrossTaskDiagnosticGraphTest {
    private fun run(n: Int, task: String, output: String, status: String = "failed", exit: Int? = 1) =
        CrossTaskDiagnosticGraph.Run("00000000-0000-0000-0000-${n.toString().padStart(12, '0')}", task, status, exit, output)

    @Test fun correlatesOnlyExactCluesAcrossDifferentTaskNames() {
        val shared = "src/main.kt:5:2: error: unresolved reference\n> Task :compile FAILED\nExampleTest > fails FAILED"
        val graph = CrossTaskDiagnosticGraph.graph(listOf(
            run(1, "build", shared), run(2, "test", shared), run(3, "bundle", "src/main.kt:5:2: error: other"),
        ))
        assertEquals(3, graph.runs.size)
        assertEquals(1, graph.edges.size)
        val edge = graph.edges.single()
        assertEquals(0, edge.left)
        assertEquals(1, edge.right)
        assertEquals("src/main.kt", edge.locations.single().path)
        assertEquals(listOf(":compile"), edge.failedTasks)
        assertEquals(listOf("ExampleTest > fails"), edge.tests)
        assertTrue(graph.render().contains("not proof of causality"))
    }

    @Test fun excludesDuplicateIdsAndNonFailuresAndSameTaskEdges() {
        val shared = "src/app.py:2: error: missing"
        val graph = CrossTaskDiagnosticGraph.graph(listOf(
            run(1, "build", shared), run(1, "test", shared),
            run(2, "build", shared), run(3, "build", shared),
            run(4, "bundle", shared, "success", 0),
            run(5, "test", shared, "failed", 0),
            run(6, "test", shared, "cancelled", null)
        ))
        assertEquals(2, graph.runs.size)
        assertTrue(graph.edges.isEmpty())
    }

    @Test fun doesNotInferAnEdgeFromExceptionNameOrSequenceAlone() {
        val graph = CrossTaskDiagnosticGraph.graph(listOf(
            run(1, "build", "IllegalArgumentException: bad input"),
            run(2, "test", "IllegalArgumentException: bad input"),
        ))
        assertTrue(graph.edges.isEmpty())
        assertTrue(graph.render().contains("No matching clues"))
    }
}
