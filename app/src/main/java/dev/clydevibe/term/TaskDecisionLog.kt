package dev.clydevibe.term

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Owner-authored notes only, never generated summaries or automatic agent instructions. */
internal object TaskDecisionLog {
    const val MAX_NOTES = 16
    const val MAX_NOTE_LENGTH = 400
    enum class Kind { DECISION, CONSTRAINT }
    data class Note(val id: String, val kind: Kind, val text: String, val createdAt: Long, val updatedAt: Long)

    private fun valid(note: Note): Boolean =
        runCatching { UUID.fromString(note.id).toString() == note.id }.getOrDefault(false) &&
            note.createdAt > 0 && note.updatedAt >= note.createdAt &&
            note.text.length <= MAX_NOTE_LENGTH && TaskInbox.validText(note.text)

    fun validAll(notes: List<Note>, taskCreated: Long, taskUpdated: Long): Boolean =
        notes.size <= MAX_NOTES && notes.map { it.id }.distinct().size == notes.size &&
            notes.all { valid(it) && it.createdAt >= taskCreated && it.updatedAt <= taskUpdated }

    fun add(notes: List<Note>, kind: Kind, text: String, now: Long): List<Note>? {
        if (notes.size >= MAX_NOTES) return null
        val note = Note(UUID.randomUUID().toString(), kind, text, now, now)
        return if (valid(note)) notes + note else null
    }

    fun edit(notes: List<Note>, expected: Note, kind: Kind, text: String, now: Long): List<Note>? {
        if (notes.count { it == expected } != 1 || now < expected.updatedAt) return null
        val next = expected.copy(kind = kind, text = text, updatedAt = now)
        return if (valid(next)) notes.map { if (it == expected) next else it } else null
    }

    fun remove(notes: List<Note>, expected: Note): List<Note>? =
        if (notes.count { it == expected } == 1) notes.filterNot { it == expected } else null

    fun encode(notes: List<Note>): JSONArray = JSONArray(notes.map {
        JSONObject().put("id", it.id).put("kind", it.kind.name).put("text", it.text)
            .put("created", it.createdAt).put("updated", it.updatedAt)
    })

    fun decode(rows: JSONArray): List<Note> {
        require(rows.length() <= MAX_NOTES)
        return (0 until rows.length()).map { index ->
            val row = rows.getJSONObject(index)
            fun time(key: String): Long = when (val value = row.opt(key)) {
                is Int -> value.toLong()
                is Long -> value
                else -> error("Invalid note time")
            }
            fun string(key: String): String = row.opt(key) as? String ?: error("Invalid note field")
            Note(string("id"), Kind.valueOf(string("kind")), string("text"), time("created"), time("updated"))
                .also { require(valid(it)) }
        }
    }
}
