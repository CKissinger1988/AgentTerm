package dev.clydevibe.term

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Exact attempt-bound decisions; no prior override can authorize a later preparation. */
internal object TaskOverrideHistory {
    const val MAX_EVENTS = 24
    enum class Kind { DEPENDENCY, WORK_WINDOW }
    data class Event(val at: Long, val attempt: String, val kind: Kind, val reason: String,
                     val blocked: Set<String> = emptySet(), val window: TaskWorkWindow.Window? = null)
    private fun uuid(value: String) = runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)
    private fun valid(event: Event): Boolean = event.at > 0 && uuid(event.attempt) &&
        event.reason.length <= 500 && TaskInbox.validText(event.reason) && when (event.kind) {
            Kind.DEPENDENCY -> event.window == null && event.blocked.size in 1 until TaskInbox.MAX_ITEMS && event.blocked.all(::uuid)
            Kind.WORK_WINDOW -> event.blocked.isEmpty() && event.window in setOf(TaskWorkWindow.Window.EARLY, TaskWorkWindow.Window.CLOSED)
        }

    fun from(decision: TaskInbox.Override) = Event(decision.atMs, decision.attempt, Kind.DEPENDENCY, decision.reason, decision.blocked)
    fun from(decision: TaskWorkWindow.Override) = Event(decision.atMs, decision.attempt, Kind.WORK_WINDOW, decision.reason, window = decision.window)
    fun validAll(events: List<Event>, created: Long, updated: Long, dependency: TaskInbox.Override?,
                 window: TaskWorkWindow.Override?): Boolean =
        events.size <= MAX_EVENTS && events.all { valid(it) && it.at in created..updated } &&
            events.zipWithNext().all { (a, b) -> a.at <= b.at } &&
            events.map { it.attempt to it.kind }.distinct().size == events.size &&
            events.lastOrNull { it.kind == Kind.DEPENDENCY } == dependency?.let(::from) &&
            events.lastOrNull { it.kind == Kind.WORK_WINDOW } == window?.let(::from)

    fun legacy(dependency: TaskInbox.Override?, window: TaskWorkWindow.Override?): List<Event> =
        listOfNotNull(dependency?.let(::from), window?.let(::from)).sortedBy { it.at }

    fun encode(events: List<Event>) = JSONArray(events.map {
        JSONObject().put("at", it.at).put("attempt", it.attempt).put("kind", it.kind.name)
            .put("reason", it.reason).put("blocked", JSONArray(it.blocked.sorted()))
            .apply { it.window?.let { window -> put("window", window.name) } }
    })

    fun decode(rows: JSONArray): List<Event> {
        require(rows.length() <= MAX_EVENTS)
        return (0 until rows.length()).map { index ->
            val row = rows.getJSONObject(index)
            fun string(key: String): String = row.opt(key) as? String ?: error("Invalid event value")
            val at = when (val value = row.opt("at")) {
                is Int -> value.toLong()
                is Long -> value
                else -> error("Invalid time")
            }
            val blocked = row.getJSONArray("blocked")
            require(blocked.length() < TaskInbox.MAX_ITEMS)
            val ids = (0 until blocked.length()).map { blocked.get(it) as? String ?: error("Invalid blocker") }
            require(ids.distinct().size == ids.size)
            Event(at, string("attempt"), Kind.valueOf(string("kind")), string("reason"), ids.toSet(),
                if (row.has("window")) TaskWorkWindow.Window.valueOf(string("window")) else null).also { require(valid(it)) }
        }
    }
}
