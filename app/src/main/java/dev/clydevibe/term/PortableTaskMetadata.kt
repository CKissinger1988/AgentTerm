package dev.clydevibe.term

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Explicitly selected task metadata only; never exports identity, attempts, evidence or project paths. */
internal object PortableTaskMetadata {
    const val MAX_ITEMS = 16
    const val MAX_BYTES = 256 * 1024
    data class Note(val kind: TaskDecisionLog.Kind, val text: String)
    data class Row(val text: String, val priority: TaskInbox.Priority, val schedule: TaskWorkWindow.Schedule,
                   val prerequisites: Set<Int>, val criteria: List<String>, val notes: List<Note>, val repeat: TaskRepeat.Interval? = null, val template: TaskTemplates.Template? = null, val requirePrerequisiteArtifacts: Boolean = false)

    fun select(all: List<TaskInbox.Entry>, selected: Set<String>, includeNotes: Boolean): List<Row>? {
        if (!TaskInbox.validGraph(all) || selected.size !in 1..MAX_ITEMS) return null
        val chosen = all.filter { it.id in selected }
        if (chosen.size != selected.size || chosen.any { it.state == TaskInbox.State.PREPARING ||
                !selected.containsAll(it.prerequisites) }) return null
        val indices = chosen.mapIndexed { index, entry -> entry.id to index }.toMap()
        return chosen.map { entry ->
            Row(entry.text, entry.priority, entry.schedule, entry.prerequisites.map { indices.getValue(it) }.toSet(),
                entry.criteria.map { it.description },
                if (includeNotes) entry.decisions.map { Note(it.kind, it.text) } else emptyList(), entry.repeat, entry.template?.template, entry.requirePrerequisiteArtifacts)
        }.takeIf(::valid)
    }

    private fun valid(rows: List<Row>): Boolean {
        if (rows.size !in 1..MAX_ITEMS || rows.any { row ->
                !TaskInbox.validText(row.text) || !TaskWorkWindow.valid(row.schedule) ||
                (row.repeat != null && row.schedule.earliest == null) ||
                row.prerequisites.any { it !in rows.indices } ||
                row.criteria.size > TaskAcceptance.MAX_CRITERIA ||
                row.criteria.any { it.length > 240 || !TaskInbox.validText(it) } ||
                row.notes.size > TaskDecisionLog.MAX_NOTES ||
                row.notes.any { it.text.length > TaskDecisionLog.MAX_NOTE_LENGTH || !TaskInbox.validText(it.text) }
            }) return false
        val active = mutableSetOf<Int>()
        val visited = mutableSetOf<Int>()
        fun visit(index: Int): Boolean {
            if (index in visited) return true
            if (!active.add(index) || !rows[index].prerequisites.all(::visit)) return false
            active.remove(index)
            visited.add(index)
            return true
        }
        return rows.indices.all(::visit)
    }

    fun encode(rows: List<Row>): String {
        require(valid(rows))
        val payload = JSONObject().put("format", "clydevibe-task-metadata-1").put("tasks", JSONArray(rows.map {
            JSONObject().put("text", it.text).put("priority", it.priority.name)
                .put("schedule", TaskWorkWindow.encode(it.schedule))
                .also { obj ->
                    it.repeat?.let { interval -> obj.put("repeat", interval.name) }
                    it.template?.let { template -> obj.put("template", template.name) }
                    if (it.requirePrerequisiteArtifacts) obj.put("requirePrerequisiteArtifacts", true)
                }
                .put("prerequisites", JSONArray(it.prerequisites.sorted()))
                .put("criteria", JSONArray(it.criteria))
                .put("notes", JSONArray(it.notes.map { note ->
                    JSONObject().put("kind", note.kind.name).put("text", note.text)
                }))
        })).toString(2)
        require(payload.toByteArray(Charsets.UTF_8).size <= MAX_BYTES)
        return payload
    }

    fun decode(payload: String): List<Row>? {
        if (payload.length > MAX_BYTES || payload.toByteArray(Charsets.UTF_8).size > MAX_BYTES) return null
        return runCatching {
            fun fields(obj: JSONObject, expected: Set<String>) { require(obj.keys().asSequence().toSet() == expected) }
            fun string(obj: JSONObject, name: String) = obj.opt(name) as? String ?: error("Invalid string")
            val root = JSONObject(payload)
            fields(root, setOf("format", "tasks"))
            require(string(root, "format") == "clydevibe-task-metadata-1")
            val tasks = root.getJSONArray("tasks")
            require(tasks.length() in 1..MAX_ITEMS)
            val rows = (0 until tasks.length()).map { index ->
                val row = tasks.getJSONObject(index)
                fields(row, setOf("text", "priority", "schedule", "prerequisites", "criteria", "notes") + (if (row.has("repeat")) setOf("repeat") else emptySet()) +
                    (if (row.has("template")) setOf("template") else emptySet()) +
                    (if (row.has("requirePrerequisiteArtifacts")) setOf("requirePrerequisiteArtifacts") else emptySet()))
                val schedule = row.getJSONObject("schedule")
                require(schedule.keys().asSequence().all { it in setOf("earliest", "latest", "deadline") })
                val deps = row.getJSONArray("prerequisites")
                require(deps.length() < MAX_ITEMS)
                val indices = (0 until deps.length()).map { deps.get(it) as? Int ?: error("Invalid dependency") }
                require(indices.distinct().size == indices.size)
                val criteria = row.getJSONArray("criteria")
                val notes = row.getJSONArray("notes")
                require(criteria.length() <= TaskAcceptance.MAX_CRITERIA && notes.length() <= TaskDecisionLog.MAX_NOTES)
                Row(string(row, "text"), TaskInbox.Priority.valueOf(string(row, "priority")),
                    TaskWorkWindow.decode(schedule), indices.toSet(),
                    (0 until criteria.length()).map { criteria.get(it) as? String ?: error("Invalid criterion") },
                    (0 until notes.length()).map {
                        val note = notes.getJSONObject(it)
                        fields(note, setOf("kind", "text"))
                        Note(TaskDecisionLog.Kind.valueOf(string(note, "kind")), string(note, "text"))
                    }, if (row.has("repeat")) TaskRepeat.Interval.valueOf(string(row, "repeat")) else null,
                    if (row.has("template")) TaskTemplates.Template.valueOf(string(row, "template")) else null,
                    if (row.has("requirePrerequisiteArtifacts")) row.get("requirePrerequisiteArtifacts") as? Boolean
                        ?: error("Invalid artifact requirement") else false)
            }
            rows.takeIf(::valid)
        }.getOrNull()
    }

    fun read(source: InputStream): List<Row>? = runCatching {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = source.read(buffer)
            if (count < 0) break
            require(count > 0 && output.size() + count <= MAX_BYTES)
            output.write(buffer, 0, count)
        }
        val payload = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(output.toByteArray())).toString()
        decode(payload)
    }.getOrNull()

    /** Import creates fresh queued tasks, resets reviews and rebinds only internal dependencies. */
    fun instantiate(rows: List<Row>, now: Long): List<TaskInbox.Entry>? {
        if (!valid(rows) || now <= 0) return null
        val entries = rows.map { row ->
            var entry = TaskInbox.create(row.text, row.priority, now) ?: return null
            entry = TaskInbox.changeSchedule(entry, row.schedule, now) ?: return null
            for (criterion in row.criteria) entry = TaskInbox.addCriterion(entry, criterion, now) ?: return null
            for (note in row.notes) entry = TaskInbox.updateDecision(entry, null, note.kind, note.text, now) ?: return null
            entry
        }
        return entries.mapIndexed { index, entry ->
            entry.copy(prerequisites = rows[index].prerequisites.map { entries[it].id }.toSet(), repeat = rows[index].repeat,
                template = rows[index].template?.let { TaskTemplates.Progress(it) },
                requirePrerequisiteArtifacts = rows[index].requirePrerequisiteArtifacts)
        }.takeIf(TaskInbox::validGraph)
    }
}
