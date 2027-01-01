package dev.clydevibe.ui

import org.json.JSONObject

/** Correlates retained steps by exact workflow run identity, not names or log text. */
internal object WorkflowExecutionEvidence {
    private val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    data class Link(val runId: String, val recipeId: String, val step: Int, val total: Int)
    data class Run(val id: String, val task: String, val status: String, val exitCode: Int?, val link: Link?)
    data class Step(val index: Int, val run: Run)
    private fun successfulPredecessor(run: Run) = run.status == "success" && run.exitCode == 0

    data class Graph(val total: Int, val steps: List<Step>, val edges: List<Pair<Int, Int>>) {
        fun render(): String = buildString {
            appendLine("Retained workflow execution evidence")
            appendLine("Steps retained: ${steps.size}/$total. Missing steps have no evidence.")
            for (step in 1..total) {
                val run = steps.singleOrNull { it.run.link?.step == step }?.run
                appendLine(if (run == null) "$step. Not retained or not run" else
                    "$step. ${WorkflowRecipe.label(run.task)} · ${run.status} · exit ${run.exitCode ?: "unknown"}")
            }
            val retainedAfterNonSuccess = steps.any { step ->
                val stepNum = step.run.link!!.step
                !successfulPredecessor(step.run) && steps.any { it.run.link!!.step > stepNum }
            }
            if (retainedAfterNonSuccess) {
                appendLine("Later step(s) were retained after a non-success predecessor.")
            }
            appendLine("Observed progression (successful predecessor → next step):")
            if (edges.isEmpty()) appendLine("None established")
            else edges.forEach { (from, to) -> appendLine("Step $from → Step $to") }
            append("This is observed workflow sequencing, not proof of dependency, root cause, repair success, or causality.")
        }
    }

    fun link(runId: String, recipeId: String, step: Int, total: Int): Link? =
        if (uuid.matches(runId) && uuid.matches(recipeId) && total in 1..WorkflowRecipe.MAX_STEPS && step in 1..total)
            Link(runId, recipeId, step, total) else null

    fun fromCursor(cursor: WorkflowRecipe.Cursor): Link? =
        link(cursor.runId, cursor.recipe.id, cursor.index + 1, cursor.recipe.steps.size)

    fun strictInt(item: JSONObject, key: String): Int? = when (val value = item.opt(key)) {
        is Int -> value
        is Long -> value.takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toInt()
        else -> null
    }

    fun readLink(item: JSONObject): Link? = link(item.optString("workflowRunId"), item.optString("workflowRecipeId"),
        strictInt(item, "workflowStep") ?: 0, strictInt(item, "workflowTotal") ?: 0)

    fun writeLink(item: JSONObject, link: Link) {
        item.put("workflowRunId", link.runId).put("workflowRecipeId", link.recipeId)
            .put("workflowStep", link.step).put("workflowTotal", link.total)
    }

    /** Newest first, same exact run ID. Ambiguous metadata never establishes progression. */
    fun graph(history: List<Run>, selected: Int): Graph? {
        if (history.size > 8) return null
        val anchor = history.getOrNull(selected)?.link ?: return null
        if (link(anchor.runId, anchor.recipeId, anchor.step, anchor.total) != anchor) return null
        val steps = history.mapIndexedNotNull { index, run ->
            run.link?.takeIf { it.runId == anchor.runId }?.let { Step(index, run) }
        }
        if (steps.isEmpty() || steps.size > anchor.total || steps.any { step ->
                val info = step.run.link ?: return null
                link(info.runId, info.recipeId, info.step, info.total) != info ||
                    info.recipeId != anchor.recipeId || info.total != anchor.total ||
                    !uuid.matches(step.run.id) || history.count { it.id == step.run.id } != 1 ||
                    step.run.task !in WorkflowRecipe.allowed || step.run.status !in setOf("success", "failed", "stopped", "cancelled")
            }) return null
        if (steps.map { it.run.link!!.step }.distinct().size != steps.size) return null
        if (steps.any { it.run.status == "success" && it.run.exitCode != 0 }) return null
        val ordered = steps.sortedBy { it.run.link!!.step }
        // Even nonadjacent retained steps must appear in chronological history order.
        if (ordered.zipWithNext().any { (from, to) -> from.index <= to.index }) return null
        val edges = ordered.zipWithNext().mapNotNull { (from, to) ->
            val a = from.run.link!!.step
            val b = to.run.link!!.step
            if (b == a + 1 && successfulPredecessor(from.run)) a to b else null
        }
        return Graph(anchor.total, ordered, edges)
    }
}
