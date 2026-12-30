package dev.clydevibe.ui

/** One foreground-only, expiring authorization for one saved recipe and its review trigger. */
internal object WorkflowForegroundArmPolicy {
    const val TIMEOUT_MS = 5 * 60_000L

    data class Arm(
        val projectPath: String,
        val recipeId: String,
        val recipeName: String,
        val steps: List<String>,
        val reviewBetweenSteps: Boolean,
        val triggerKind: WorkflowReviewTrigger.Kind,
        val triggerDueAt: Long?,
        val expiresAtElapsedMs: Long,
    )

    enum class Decision { WAIT, RUN, DISARM }

    fun create(projectPath: String, recipe: WorkflowRecipe.Recipe, now: Long, elapsedNow: Long): Arm? {
        val trigger = recipe.trigger ?: return null
        if (projectPath.isBlank() || now <= 0 || elapsedNow <= 0 || elapsedNow > Long.MAX_VALUE - TIMEOUT_MS ||
            (trigger.kind != WorkflowReviewTrigger.Kind.SCHEDULED && trigger.dueAt == null)) return null
        return Arm(projectPath, recipe.id, recipe.name, recipe.steps.toList(), recipe.reviewBetweenSteps,
            trigger.kind, trigger.dueAt, elapsedNow + TIMEOUT_MS)
    }

    /** Binds the one-shot to the exact saved recipe and trigger identity. */
    fun configurationMatches(arm: Arm, projectPath: String, recipe: WorkflowRecipe.Recipe?): Boolean {
        recipe ?: return false
        if (arm.projectPath != projectPath || arm.recipeId != recipe.id || arm.recipeName != recipe.name ||
            arm.steps != recipe.steps || arm.reviewBetweenSteps != recipe.reviewBetweenSteps) return false
        val trigger = recipe.trigger ?: return false
        if (trigger.kind != arm.triggerKind) return false
        return trigger.dueAt == arm.triggerDueAt
    }

    fun decide(
        arm: Arm,
        projectPath: String,
        recipe: WorkflowRecipe.Recipe?,
        now: Long,
        elapsedNow: Long,
        foreground: Boolean,
        editorDirty: Boolean,
        taskBusy: Boolean,
        foregroundEventDueAt: Long?,
    ): Decision {
        if (now <= 0 || elapsedNow <= 0 || elapsedNow >= arm.expiresAtElapsedMs || !foreground || editorDirty || taskBusy ||
            !configurationMatches(arm, projectPath, recipe)) return Decision.DISARM
        val trigger = recipe?.trigger ?: return Decision.DISARM
        val dueAt = trigger.dueAt ?: return Decision.WAIT
        if (trigger.kind != WorkflowReviewTrigger.Kind.SCHEDULED && foregroundEventDueAt != dueAt) {
            return Decision.DISARM
        }
        return if (now >= dueAt) Decision.RUN else Decision.WAIT
    }
}
