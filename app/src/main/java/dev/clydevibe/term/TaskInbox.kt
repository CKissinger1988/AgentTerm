package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import dev.clydevibe.ui.DebugAssist
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Private, bounded owner-authored queue; preparation is not submission or proof of agent execution. */
internal object TaskInbox {
    const val MAX_ITEMS = 64
    const val MAX_TEXT = 4000
    private const val MAX_STORAGE = 2_000_000
    enum class Priority { LOW, NORMAL, HIGH }
    enum class State { QUEUED, PREPARING, PREPARED, UNCONFIRMED }
    data class Entry(
        val id: String, val createdAt: Long, val updatedAt: Long, val text: String, val priority: Priority,
        val state: State = State.QUEUED, val attempt: String? = null, val provider: SessionKind? = null,
    )

    private fun validId(value: String?) = value != null && runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)

    fun validText(value: String): Boolean = value.isNotBlank() && value.length <= MAX_TEXT &&
        value.none { it.isISOControl() || it.code in 0x2028..0x202E || it.code in 0x2066..0x2069 || it.code in setOf(0x061C, 0x200E, 0x200F) } &&
        DebugAssist.redact(value) == value && !Regex("[a-zA-Z][a-zA-Z0-9+.-]*://[^/\\s?#]+@").containsMatchIn(value)

    private fun valid(entry: Entry): Boolean = validId(entry.id) && entry.createdAt > 0 &&
        entry.updatedAt >= entry.createdAt && validText(entry.text) &&
        if (entry.state == State.QUEUED) entry.attempt == null && entry.provider == null
        else validId(entry.attempt) && entry.provider?.let { it in ProviderOrder.defaults } == true

    fun create(text: String, priority: Priority, now: Long): Entry? =
        Entry(UUID.randomUUID().toString(), now, now, text, priority).takeIf(::valid)

    fun edit(entry: Entry, text: String, priority: Priority, now: Long): Entry? =
        if (entry.state == State.QUEUED) entry.copy(text = text, priority = priority,
            updatedAt = maxOf(entry.updatedAt, now)).takeIf(::valid) else null

    fun prepare(entry: Entry, provider: SessionKind, now: Long): Entry? =
        if (entry.state == State.QUEUED && provider in ProviderOrder.defaults)
            entry.copy(state = State.PREPARING, attempt = UUID.randomUUID().toString(), provider = provider,
                updatedAt = maxOf(entry.updatedAt, now)).takeIf(::valid) else null

    fun receipt(entry: Entry, attempt: String, delivered: Boolean, now: Long): Entry? =
        if (entry.state == State.PREPARING && entry.attempt == attempt)
            entry.copy(state = if (delivered) State.PREPARED else State.UNCONFIRMED,
                updatedAt = maxOf(entry.updatedAt, now)).takeIf(::valid) else null

    fun requeue(entry: Entry, now: Long): Entry? =
        if (entry.state in setOf(State.PREPARED, State.UNCONFIRMED))
            entry.copy(state = State.QUEUED, attempt = null, provider = null,
                updatedAt = maxOf(entry.updatedAt, now)).takeIf(::valid) else null

    fun encode(entries: List<Entry>): String {
        require(entries.size <= MAX_ITEMS && entries.all(::valid) && entries.map { it.id }.distinct().size == entries.size)
        val rows = JSONArray()
        entries.forEach {
            rows.put(JSONObject().put("id", it.id).put("created", it.createdAt).put("updated", it.updatedAt)
                .put("text", it.text).put("priority", it.priority.name).put("state", it.state.name)
                .put("attempt", it.attempt ?: "").put("provider", it.provider?.name ?: ""))
        }
        return rows.toString()
    }

    /** Malformed stored state must not be silently overwritten. */
    fun decode(value: String?): List<Entry>? {
        if (value == null) return emptyList()
        if (value.length > MAX_STORAGE) return null
        return runCatching {
            val rows = JSONArray(value)
            require(rows.length() <= MAX_ITEMS)
            val entries = (0 until rows.length()).map { index ->
                val row = rows.getJSONObject(index)
                Entry(row.getString("id"), row.getLong("created"), row.getLong("updated"), row.getString("text"),
                    Priority.valueOf(row.getString("priority")), State.valueOf(row.getString("state")),
                    row.getString("attempt").ifEmpty { null },
                    row.getString("provider").takeIf { it.isNotEmpty() }?.let { SessionKind.valueOf(it) })
            }
            require(entries.all(::valid) && entries.map { it.id }.distinct().size == entries.size)
            entries
        }.getOrNull()
    }
}
