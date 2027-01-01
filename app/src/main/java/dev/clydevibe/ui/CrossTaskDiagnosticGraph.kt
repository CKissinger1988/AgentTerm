package dev.clydevibe.ui

/** Undirected, bounded correlations across retained task failures. No causal inference. */
internal object CrossTaskDiagnosticGraph {
    private val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    data class Run(val id: String, val task: String, val status: String, val exitCode: Int?, val output: String)
    data class Edge(
        val left: Int, val right: Int,
        val locations: List<TaskExecutionPath.SourceLocation>,
        val tests: List<String>, val failedTasks: List<String>,
    )
    data class Graph(val runs: List<Run>, val edges: List<Edge>) {
        fun render(): String = buildString {
            appendLine("Retained failure nodes: ${runs.size} (newest first)")
            runs.forEachIndexed { index, run ->
                appendLine("${index + 1}. ${WorkflowRecipe.label(run.task)} · exit ${run.exitCode ?: "unknown"} · ${run.id}")
            }
            appendLine()
            appendLine("Shared diagnostic evidence between different task names:")
            if (edges.isEmpty()) appendLine("No matching clues found in the retained bounded logs.")
            edges.forEach { e ->
                appendLine("${e.left + 1} ↔ ${e.right + 1}")
                e.locations.take(4).forEach {
                    appendLine("  Same location and clue: ${it.path}:${it.line}${it.column?.let { c -> ":$c" }.orEmpty()}")
                }
                if (e.locations.size > 4) appendLine("  +${e.locations.size - 4} more matching locations")
                e.tests.take(4).forEach { appendLine("  Same test identity: $it") }
                if (e.tests.size > 4) appendLine("  +${e.tests.size - 4} more matching test identities")
                e.failedTasks.take(4).forEach { appendLine("  Same reported failed task: $it") }
                if (e.failedTasks.size > 4) appendLine("  +${e.failedTasks.size - 4} more matching failed tasks")
            }
            append("Shared clues are undirected correlations, not proof of causality, dependency, same revision, or the same parameterized test case. Missing or truncated logs can hide evidence.")
        }
    }

    fun graph(history: List<Run>): Graph {
        // Match the existing retained task-history bound. Ambiguous run IDs never form nodes.
        val bounded = history.take(8)
        val runs = bounded.filter {
            uuid.matches(it.id) && bounded.count { other -> other.id == it.id } == 1 &&
                it.task in WorkflowRecipe.allowed && it.status == "failed" && it.exitCode != 0
        }
        val analyses = runs.map { TaskExecutionPath.analyze(it.output) }
        val edges = mutableListOf<Edge>()
        for (i in runs.indices) for (j in i + 1 until runs.size) {
            if (runs[i].task == runs[j].task) continue
            val a = analyses[i]
            val b = analyses[j]
            val locations = a.sourceLocations.intersect(b.sourceLocations.toSet()).toList()
            val tests = a.testFailures.map { it.identity }.intersect(b.testFailures.map { it.identity }.toSet()).toList()
            val tasks = a.failedTasks.intersect(b.failedTasks.toSet()).toList()
            if (locations.isNotEmpty() || tests.isNotEmpty() || tasks.isNotEmpty())
                edges += Edge(i, j, locations, tests, tasks)
        }
        return Graph(runs, edges)
    }
}
