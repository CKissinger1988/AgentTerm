package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/** Local metadata only: no command, terminal output, task title, note, path or workspace name. */
internal object AgentActivityJournal {
    const val MAX_EVENTS = 120
    private val profilePattern = Regex("[A-Za-z0-9-]{1,64}")

    enum class Type(val label: String) {
        STARTED("Session started"), RESTORED("Fresh process restored"),
        TASK_UPDATED("Task metadata updated"), WORKSPACE_MOVED("Workspace changed"),
        EXITED("Session exited"), CLOSED("Session closed"),
        RECOVERY_FAILED("Recovery launch failed")
    }

    data class Event(
        val atMs: Long,
        val kind: SessionKind,
        val type: Type,
        val sessionId: Int?,
        val profileId: String?,
        val taskState: AgentTaskState? = null,
        val exitCode: Int? = null,
        val runtimeMs: Long? = null,
    )

    fun isAgent(kind: SessionKind): Boolean = when (kind) {
        SessionKind.CODEX, SessionKind.CLAUDE, SessionKind.OPENCODE,
        SessionKind.GROK, SessionKind.FREEBUFF -> true
        SessionKind.SHELL -> false
    }

    fun append(history: List<Event>, event: Event): List<Event> {
        if (!isAgent(event.kind) || event.atMs <= 0L) return history.take(MAX_EVENTS)
        return (listOf(event.copy(profileId = event.profileId?.takeIf { profilePattern.matches(it) })) + history)
            .take(MAX_EVENTS)
    }

    /** Metadata-only filtering; preserves the persisted newest-first order. */
    fun filter(history: List<Event>, kind: SessionKind?, type: Type?, identity: String): List<Event> {
        val query = identity.trim().removePrefix("#")
        return history.filter { event ->
            (kind == null || event.kind == kind) && (type == null || event.type == type) &&
                (query.isEmpty() || event.sessionId?.toString() == query ||
                    event.profileId?.startsWith(query, ignoreCase = true) == true)
        }
    }

    /** Fixed-field encoding keeps malformed records isolated and excludes free-form text. */
    fun encode(events: List<Event>): String = events.take(MAX_EVENTS).joinToString("\n") { event ->
        listOf(event.atMs.toString(), event.kind.name, event.type.name,
            event.sessionId?.toString() ?: "-",
            event.profileId?.takeIf { profilePattern.matches(it) } ?: "-",
            event.taskState?.name ?: "-", event.exitCode?.toString() ?: "-",
            event.runtimeMs?.toString() ?: "-").joinToString("\t")
    }

    fun decode(text: String): List<Event> = text.lineSequence().take(MAX_EVENTS).mapNotNull { line ->
        runCatching {
            val fields = line.split('\t')
            require(fields.size == 8)
            val time = fields[0].toLong()
            val kind = SessionKind.valueOf(fields[1])
            val type = Type.valueOf(fields[2])
            require(time > 0 && isAgent(kind))
            val sessionId = fields[3].takeUnless { it == "-" }?.toInt()?.also { require(it > 0) }
            val profile = fields[4].takeUnless { it == "-" }?.also { require(profilePattern.matches(it)) }
            val state = fields[5].takeUnless { it == "-" }?.let { AgentTaskState.valueOf(it) }
            val exit = fields[6].takeUnless { it == "-" }?.toInt()
            val runtime = fields[7].takeUnless { it == "-" }?.toLong()?.also { require(it >= 0) }
            Event(time, kind, type, sessionId, profile, state, exit, runtime)
        }.getOrNull()
    }.toList()
}
