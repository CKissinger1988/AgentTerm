package dev.clydevibe.ui

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Bounded persistence shared by the IDE recipe screen and background reminder sync. */
internal object WorkflowRecipeStore {
    const val PREFS = "workflow_recipes"

    fun read(context: Context, projectPath: String): List<WorkflowRecipe.Recipe> =
        decode(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(projectPath, "[]") ?: "[]")

    fun readAll(context: Context): Map<String, List<WorkflowRecipe.Recipe>> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.all.mapNotNull { (projectPath, value) ->
            val raw = value as? String ?: return@mapNotNull null
            val recipes = decode(raw)
            if (projectPath.isBlank() || recipes.isEmpty()) null else projectPath to recipes
        }.toMap()
    }

    fun write(context: Context, projectPath: String, recipes: List<WorkflowRecipe.Recipe>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(projectPath, encode(recipes)).apply()
    }

    fun encode(recipes: List<WorkflowRecipe.Recipe>): String {
        val array = JSONArray()
        recipes.take(WorkflowRecipe.MAX_RECIPES).forEach { recipe ->
            array.put(JSONObject().apply {
                put("id", recipe.id)
                put("name", recipe.name)
                put("steps", JSONArray(recipe.steps))
                put("reviewBetweenSteps", recipe.reviewBetweenSteps)
                recipe.trigger?.let { trigger ->
                    put("triggerKind", trigger.kind.name)
                    put("triggerAt", trigger.dueAt ?: JSONObject.NULL)
                }
            })
        }
        return array.toString()
    }

    fun decode(raw: String): List<WorkflowRecipe.Recipe> = runCatching {
        val array = JSONArray(raw)
        (0 until minOf(array.length(), WorkflowRecipe.MAX_RECIPES)).mapNotNull { index ->
            runCatching step@{
                val item = array.getJSONObject(index)
                val steps = item.getJSONArray("steps")
                val valid = WorkflowRecipe.validate(
                    item.getString("id"),
                    item.getString("name"),
                    (0 until steps.length()).map { steps.getString(it) },
                    item.optBoolean("reviewBetweenSteps", false),
                ) ?: return@step null
                valid.copy(
                    trigger = WorkflowReviewTrigger.restore(
                        item.optString("triggerKind"),
                        if (item.isNull("triggerAt")) null else item.optLong("triggerAt", -1),
                    ),
                )
            }.getOrNull()
        }.distinctBy { it.id }
    }.getOrDefault(emptyList())
}
