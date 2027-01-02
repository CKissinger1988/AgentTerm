package dev.clydevibe.term

/** Notifications describe observed metadata only, never inferred provider progress or stalls. */
internal object TaskAttentionPolicy {
    enum class Event(val label: String) {
        BLOCKED("Owner-marked blocked"), REVIEW("Owner-marked needs review"),
        STALE("Old or unknown task update time"), UNAVAILABLE("Task process unavailable"),
        DECISION("Queued task awaiting owner review");
    }
    enum class Surface { ANDROID, IN_APP, DESKTOP }
    data class Settings(
        val events: Set<Event> = emptySet(), val quietStart: Int? = null, val quietEnd: Int? = null,
        val routes: Map<Event, Set<Surface>> = emptyMap(),
    ) {
        // Existing installations configured Android alerts only.
        fun routesFor(event: Event): Set<Surface> =
            if (event !in events) emptySet() else routes[event] ?: setOf(Surface.ANDROID)

        fun quiet(minute: Int): Boolean {
            val start = quietStart ?: return false
            val end = quietEnd ?: return false
            if (start !in 0..1439 || end !in 0..1439 || minute !in 0..1439 || start == end) return false
            return if (start < end) minute in start until end else minute >= start || minute < end
        }
    }
    /** Count each active identity once even when it is routed to both visible surfaces. */
    fun visibleCounts(keys: Map<String, Event>, settings: Settings, desktop: Boolean): Map<Event, Int> =
        keys.values.filter { event ->
            val routes = settings.routesFor(event)
            Surface.IN_APP in routes || desktop && Surface.DESKTOP in routes
        }.groupingBy { it }.eachCount()

    fun androidKeys(keys: Map<String, Event>, settings: Settings): Set<String> =
        keys.filterValues { Surface.ANDROID in settings.routesFor(it) }.keys

    fun event(signal: AgentTaskHealth.Signal): Event? = when (signal) {
        AgentTaskHealth.Signal.BLOCKED -> Event.BLOCKED
        AgentTaskHealth.Signal.NEEDS_REVIEW -> Event.REVIEW
        AgentTaskHealth.Signal.REVIEW_STALE, AgentTaskHealth.Signal.REVIEW_TIME -> Event.STALE
        AgentTaskHealth.Signal.PROCESS_UNAVAILABLE -> Event.UNAVAILABLE
        else -> null
    }
    fun awaitsDecision(state: TaskInbox.State): Boolean =
        state == TaskInbox.State.PREPARED || state == TaskInbox.State.UNCONFIRMED
    fun parseMinute(text: String): Int? {
        if (!text.matches(Regex("[0-9]{2}:[0-9]{2}"))) return null
        val hour = text.take(2).toInt()
        val minute = text.takeLast(2).toInt()
        return if (hour in 0..23 && minute in 0..59) hour * 60 + minute else null
    }
    fun formatMinute(minute: Int?): String = minute?.takeIf { it in 0..1439 }?.let {
        "%02d:%02d".format(java.util.Locale.ROOT, it / 60, it % 60)
    }.orEmpty()

    /** A new event is eligible only once while it remains active. Unsent events survive quiet hours. */
    data class Transition(val retained: Set<String>, val post: Boolean, val cancel: Boolean)
    fun transition(current: Set<String>, delivered: Set<String>, allowed: Boolean): Transition {
        val retained = current intersect delivered
        val post = allowed && (current - retained).isNotEmpty()
        return Transition(if (post) current else retained, post, !allowed || current.isEmpty() ||
            (!post && retained != delivered))
    }
}
