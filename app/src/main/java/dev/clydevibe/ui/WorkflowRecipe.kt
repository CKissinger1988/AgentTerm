package dev.clydevibe.ui

/** Named manual workflows contain only known IDE task identifiers, never arbitrary shell text. */
internal object WorkflowRecipe {
    const val MAX_RECIPES = 12
    const val MAX_STEPS = 6
    val allowed = listOf("build", "test", "bundle")
    fun label(task: String): String = when (task) {
        "build" -> "Build"
        "test" -> "Test"
        "bundle" -> "Android App Bundle"
        else -> "Unknown task"
    }

    data class Recipe(val id: String, val name: String, val steps: List<String>, val reviewBetweenSteps: Boolean = false, val trigger: WorkflowReviewTrigger.Trigger? = null)
    fun validate(id: String, name: String, steps: List<String>, reviewBetweenSteps: Boolean = false): Recipe? {
        val clean = name.trim()
        if (!id.matches(Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) || clean.isEmpty() || clean.length > 48 ||
            clean.any { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() } ||
            steps.size !in 1..MAX_STEPS || steps.any { it !in allowed }) return null
        return Recipe(id, clean, steps.toList(), reviewBetweenSteps)
    }

    data class Cursor(val runId: String, val recipe: Recipe, val index: Int = 0) {
        val task: String get() = recipe.steps[index]
        val requiresApproval: Boolean get() = index > 0 && recipe.reviewBetweenSteps
        val display: String get() = "${recipe.name} · ${index + 1}/${recipe.steps.size} · ${runId.take(8)}"
        /** Fail closed on unknown status, stop, cancellation, or dirty editor. */
        fun next(exitCode: Int?, error: String?, editorDirty: Boolean): Cursor? =
            if (exitCode == 0 && error == null && !editorDirty && index + 1 < recipe.steps.size) copy(index = index + 1) else null
    }
}
