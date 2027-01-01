package dev.clydevibe.term

/** Owner-reviewed checkpoints for reusable task flows. */
internal object TaskTemplates {
    enum class Template(val steps: List<String>) {
        INSPECT(listOf("Inspect project", "Review findings")),
        IMPLEMENT(listOf("Review plan", "Implement change", "Review diff")),
        FOCUSED_TEST(listOf("Review test scope", "Run focused tests", "Review results")),
        INDEPENDENT_REVIEW(listOf("Select evidence", "Obtain independent review", "Compare findings"))
    }
    data class Progress(val template: Template, val approved: List<Long> = emptyList())
    /** The first checkpoint is the owner's approval to prepare the task. Later checkpoints remain manual. */
    fun canPrepare(progress: Progress?): Boolean = progress == null || progress.approved.isNotEmpty()
    fun canComplete(progress: Progress?): Boolean =
        progress == null || progress.approved.size == progress.template.steps.size
    fun valid(progress: Progress, created: Long, updated: Long): Boolean =
        progress.approved.size <= progress.template.steps.size &&
            progress.approved.all { it in created..updated } &&
            progress.approved.zipWithNext().all { (a, b) -> a <= b }

    fun approve(progress: Progress, now: Long): Progress? =
        if (now <= 0 || progress.approved.size >= progress.template.steps.size ||
            (progress.approved.lastOrNull() ?: 0) > now) null
        else progress.copy(approved = progress.approved + now)

    fun encode(progress: Progress): org.json.JSONObject = org.json.JSONObject()
        .put("template", progress.template.name).put("approved", org.json.JSONArray(progress.approved))

    fun decode(row: org.json.JSONObject): Progress {
        val times = row.getJSONArray("approved")
        val template = Template.valueOf(row.getString("template"))
        require(times.length() <= template.steps.size)
        return Progress(template, (0 until times.length()).map { index ->
            when (val value = times.get(index)) {
                is Int -> value.toLong()
                is Long -> value
                else -> error("Invalid approval time")
            }
        })
    }
}
