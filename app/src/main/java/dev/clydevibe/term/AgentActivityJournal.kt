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
        RECOVERY_FAILED("Recovery launch failed"),
        /** Remote command session terminated; no previous SSH command, task or sync will be replayed */
        REMOTE_SESSION_TERMINATED("Remote session terminated"),
        /** Workspace transferred to a different name */
        WORKSPACE_TRANSFERRED("Workspace transferred"),
        /** Profile recovery initiated from saved launch metadata */
        PROFILE_RECOVERY_INITIATED("Profile recovery initiated"),
        /** Profile transfer to another workspace attempted */
        PROFILE_TRANSFER_ATTEMPTED("Profile transfer attempted"),
        /** Agent computation completed with result */
        AGENT_COMPLETED("Agent computation completed")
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
        /** Short summary string; max 64 chars, no free-form command text */
        val summary: String? = null,
    )

    fun isAgent(kind: SessionKind): Boolean = kind != SessionKind.SHELL

    fun append(history: List<Event>, event: Event): List<Event> {
        if (!isAgent(event.kind) || event.atMs <= 0L) return history.take(MAX_EVENTS)
        // Truncate summary if too long; reject free-form command text
        val safeSummary = event.summary?.take(64) ?: null
        return (listOf(event.copy(profileId = event.profileId?.takeIf { profilePattern.matches(it) },
            summary = safeSummary)) + history)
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

    /** Fixed-field encoding keeps malformed records isolated and excludes free-form text.
     *  Emits 8 fields for backward compatibility when summary is null, 9 fields when present. */
    fun encode(events: List<Event>): String = events.take(MAX_EVENTS).joinToString("\n") { event ->
        if (event.summary == null) {
            listOf(event.atMs.toString(), event.kind.name, event.type.name,
                event.sessionId?.toString() ?: "-",
                event.profileId?.takeIf { profilePattern.matches(it) } ?: "-",
                event.taskState?.name ?: "-", event.exitCode?.toString() ?: "-",
                event.runtimeMs?.toString() ?: "-").joinToString("\t")
        } else {
            listOf(event.atMs.toString(), event.kind.name, event.type.name,
                event.sessionId?.toString() ?: "-",
                event.profileId?.takeIf { profilePattern.matches(it) } ?: "-",
                event.taskState?.name ?: "-", event.exitCode?.toString() ?: "-",
                event.runtimeMs?.toString() ?: "-",
                event.summary).joinToString("\t")
        }
    }

    /** Backward-compatible: accepts both 8-field (old) and 9-field (new with summary) records. */
    fun decode(text: String): List<Event> = text.lineSequence().take(MAX_EVENTS).mapNotNull { line ->
        runCatching {
            val fields = line.split('\t')
            val safeSize = fields.size.coerceAtLeast(8).coerceAtMost(9)
            require(safeSize in 8..9) { "Expected 8 or 9 fields, got ${fields.size}" }
            val time = fields[0].toLong()
            val kind = SessionKind.valueOf(fields[1])
            val type = Type.valueOf(fields[2])
            require(time > 0 && isAgent(kind))
            val sessionId = fields[3].takeUnless { it == "-" }?.toInt()?.also { require(it > 0) }
            val profile = fields[4].takeUnless { it == "-" }?.also { require(profilePattern.matches(it)) }
            val state = fields[5].takeUnless { it == "-" }?.let { AgentTaskState.valueOf(it) }
            val exit = fields[6].takeUnless { it == "-" }?.toInt()
            val runtime = fields[7].takeUnless { it == "-" }?.toLong()?.also { require(it >= 0) }
            val summary = if (safeSize == 9 && fields[8].isNotBlank()) fields[8] else null
            Event(time, kind, type, sessionId, profile, state, exit, runtime, summary)
        }.getOrNull()
    }.toList()
}