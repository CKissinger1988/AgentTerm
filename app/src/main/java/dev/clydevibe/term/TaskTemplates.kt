package dev.clydevibe.term

import org.json.JSONArray
import org.json.JSONObject

/** Owner-reviewed checkpoints for reusable task flows. No step is executed here. */
internal object TaskTemplates {
    const val MAX_DECISIONS = 24
    const val MAX_NOTE = 500
    enum class Template(val steps: List<String>) {
        INSPECT(listOf("Inspect project", "Review findings")),
        IMPLEMENT(listOf("Review plan", "Implement change", "Review diff")),
        FOCUSED_TEST(listOf("Review test scope", "Run focused tests", "Review results")),
        INDEPENDENT_REVIEW(listOf("Select evidence", "Obtain independent review", "Compare findings"))
    }
    data class Decision(val step: Int, val approved: Boolean, val at: Long, val note: String?)
    data class Progress(val template: Template, val approved: List<Long> = emptyList(),
                        val decisions: List<Decision> = emptyList())

    /** The first checkpoint permits preparation. Later checkpoints gate completion. */
    fun canPrepare(progress: Progress?): Boolean = progress == null || progress.approved.isNotEmpty()
    fun canComplete(progress: Progress?): Boolean =
        progress == null || progress.approved.size == progress.template.steps.size

    private fun validNote(note: String?) =
        note == null || (note.length <= MAX_NOTE && TaskInbox.validText(note))

    fun valid(progress: Progress, created: Long, updated: Long): Boolean {
        if (progress.approved.size > progress.template.steps.size ||
            progress.approved.any { it !in created..updated } ||
            progress.approved.zipWithNext().any { (a, b) -> a > b } ||
            progress.decisions.size > MAX_DECISIONS) return false
        if (progress.decisions.isEmpty()) return true // Legacy approvals have no decision notes.
        var step = progress.decisions.first().step
        if (step !in 0..progress.approved.size) return false
        var last = if (step == 0) created else progress.approved[step - 1]
        for (decision in progress.decisions) {
            if (decision.step != step || step !in progress.template.steps.indices ||
                decision.at !in last..updated || !validNote(decision.note) ||
                (!decision.approved && decision.note == null)) return false
            if (decision.approved) {
                if (progress.approved.getOrNull(step) != decision.at) return false
                step++
            }
            last = decision.at
        }
        return step == progress.approved.size
    }

    fun decide(progress: Progress, approved: Boolean, note: String?, now: Long): Progress? {
        if (now <= 0 || progress.approved.size >= progress.template.steps.size ||
            progress.decisions.size >= MAX_DECISIONS || !validNote(note) || (!approved && note == null) ||
            (progress.approved.lastOrNull() ?: 0) > now ||
            (progress.decisions.lastOrNull()?.at ?: 0) > now) return null
        val decision = Decision(progress.approved.size, approved, now, note)
        return progress.copy(approved = if (approved) progress.approved + now else progress.approved,
            decisions = progress.decisions + decision)
    }

    fun approve(progress: Progress, now: Long): Progress? = decide(progress, true, null, now)

    fun encode(progress: Progress): JSONObject = JSONObject()
        .put("template", progress.template.name).put("approved", JSONArray(progress.approved))
        .put("decisions", JSONArray(progress.decisions.map {
            JSONObject().put("step", it.step).put("approved", it.approved).put("at", it.at)
                .also { row -> it.note?.let { note -> row.put("note", note) } }
        }))

    fun decode(row: JSONObject): Progress {
        val times = row.getJSONArray("approved")
        val template = Template.valueOf(row.getString("template"))
        require(times.length() <= template.steps.size)
        val approved = (0 until times.length()).map { index ->
            when (val value = times.get(index)) {
                is Int -> value.toLong()
                is Long -> value
                else -> error("Invalid approval time")
            }
        }
        val decisions = if (!row.has("decisions")) emptyList() else row.getJSONArray("decisions").let { array ->
            require(array.length() <= MAX_DECISIONS)
            (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                require(item.get("step") is Int && item.get("approved") is Boolean)
                val at = when (val value = item.get("at")) {
                    is Int -> value.toLong()
                    is Long -> value
                    else -> error("Invalid decision time")
                }
                Decision(item.getInt("step"), item.getBoolean("approved"), at,
                    if (item.has("note")) item.get("note") as? String ?: error("Invalid note") else null)
            }
        }
        return Progress(template, approved, decisions)
    }
}
