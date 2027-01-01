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
        CHECKPOINT_SAVED("Owner checkpoint preview saved"), CHECKPOINT_CLEARED("Owner cleared checkpoint"),
        HANDOFF_APPROVED("Owner approved handoff launch"), HANDOFF_FAILED("Handoff tab launch failed"),
        HANDOFF_OPENED("Handoff tab created"), HANDOFF_RECEIVED("Handoff task linked for review"),
        COOLDOWN_RECORDED("Owner-reviewed quota cooldown recorded")
    }

    /** Local review-tab creation and cooldown outcomes; not proof of authentication, execution or recovery. */
    val HANDOFF_OUTCOMES = setOf(
        Type.HANDOFF_APPROVED, Type.HANDOFF_OPENED, Type.HANDOFF_FAILED,
        Type.HANDOFF_RECEIVED, Type.COOLDOWN_RECORDED,
    )

    fun handoffOutcomes(history: List<Event>): List<Event> = history.filter { it.type in HANDOFF_OUTCOMES }

    data class TaskLink(
        val revisionId: String,
        val lineageId: String,
        val peer: SessionKind? = null,
        val reviewedFailure: ProviderFailoverPolicy.FailureClass? = null,
    )

    private fun validLink(link: TaskLink?): TaskLink? = link?.takeIf {
        AgentTaskIdentity.validLineage(it.revisionId) != null &&
            AgentTaskIdentity.validLineage(it.lineageId) != null &&
            (it.peer == null || isAgent(it.peer))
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
        val processId: Int? = null,
        val processRunning: Boolean? = null,
        /** Linux `/proc/<pid>/stat` starttime in clock ticks after boot; not wall-clock time. */
        val processStartTicks: Long? = null,
        val taskLink: TaskLink? = null,
    )

    fun isAgent(kind: SessionKind): Boolean = when (kind) {
        SessionKind.CODEX, SessionKind.CLAUDE, SessionKind.OPENCODE,
        SessionKind.GROK, SessionKind.FREEBUFF -> true
        SessionKind.SHELL -> false
    }

    fun append(history: List<Event>, event: Event): List<Event> {
        if (!isAgent(event.kind) || event.atMs <= 0L) return history.take(MAX_EVENTS)
        val processId = event.processId?.takeIf { it > 0 }
        val processStartTicks = event.processStartTicks?.takeIf { it > 0L }.takeIf { processId != null }
        val sanitized = event.copy(
            profileId = event.profileId?.takeIf { profilePattern.matches(it) },
            processId = processId,
            processRunning = event.processRunning.takeIf { processId != null },
            processStartTicks = processStartTicks,
            taskLink = validLink(event.taskLink),
        )
        return (listOf(sanitized) + history).take(MAX_EVENTS)
    }

    /** Metadata-only filtering; preserves the persisted newest-first order. */
    fun filter(history: List<Event>, kind: SessionKind?, type: Type?, identity: String): List<Event> {
        val query = identity.trim().removePrefix("#")
        return history.filter { event ->
            (kind == null || event.kind == kind || event.taskLink?.peer == kind) && (type == null || event.type == type) &&
                (query.isEmpty() || event.sessionId?.toString() == query ||
                    event.profileId?.startsWith(query, ignoreCase = true) == true ||
                    event.taskLink?.lineageId == query || event.taskLink?.revisionId == query)
        }
    }

    /** Fixed-field encoding keeps malformed records isolated and excludes free-form text. */
    fun encode(events: List<Event>): String = events.take(MAX_EVENTS).joinToString("\n") { event ->
        val base = listOf(event.atMs.toString(), event.kind.name, event.type.name,
            event.sessionId?.toString() ?: "-",
            event.profileId?.takeIf { profilePattern.matches(it) } ?: "-",
            event.taskState?.name ?: "-", event.exitCode?.toString() ?: "-",
            event.runtimeMs?.toString() ?: "-",
            event.processId?.takeIf { it > 0 }?.toString() ?: "-",
            when (event.processRunning) { true -> "1"; false -> "0"; null -> "-" },
            event.processStartTicks?.takeIf { it > 0L && (event.processId ?: 0) > 0 }?.toString() ?: "-",
        )
        val link = validLink(event.taskLink)
        (if (link == null) base else base + listOf(link.revisionId, link.lineageId,
            link.peer?.name ?: "-", link.reviewedFailure?.name ?: "-")).joinToString("\t")
    }

    fun decode(text: String): List<Event> = text.lineSequence().take(MAX_EVENTS).mapNotNull { line ->
        runCatching {
            val fields = line.split('\t')
            require(fields.size == 8 || fields.size == 10 || fields.size == 11 || fields.size == 15)
            val time = fields[0].toLong()
            val kind = SessionKind.valueOf(fields[1])
            val type = Type.valueOf(fields[2])
            require(time > 0 && isAgent(kind))
            val sessionId = fields[3].takeUnless { it == "-" }?.toInt()?.also { require(it > 0) }
            val profile = fields[4].takeUnless { it == "-" }?.also { require(profilePattern.matches(it)) }
            val state = fields[5].takeUnless { it == "-" }?.let { AgentTaskState.valueOf(it) }
            val exit = fields[6].takeUnless { it == "-" }?.toInt()
            val runtime = fields[7].takeUnless { it == "-" }?.toLong()?.also { require(it >= 0) }
            val processId = if (fields.size >= 10) {
                fields[8].takeUnless { it == "-" }?.toInt()?.also { require(it > 0) }
            } else null
            val processRunning = if (fields.size >= 10) when (fields[9]) {
                "-" -> null
                "1" -> true
                "0" -> false
                else -> error("process state")
            } else null
            val processStartTicks = if (fields.size >= 11) {
                fields[10].takeUnless { it == "-" }?.toLong()?.also { require(it > 0L) }
            } else null
            require(processRunning == null || processId != null)
            require(processStartTicks == null || processId != null)
            val link = if (fields.size == 15) {
                val peer = fields[13].takeUnless { it == "-" }?.let(SessionKind::valueOf)
                val failure = fields[14].takeUnless { it == "-" }?.let(ProviderFailoverPolicy.FailureClass::valueOf)
                requireNotNull(validLink(TaskLink(fields[11], fields[12], peer, failure)))
            } else null
            Event(time, kind, type, sessionId, profile, state, exit, runtime, processId, processRunning, processStartTicks, link)
        }.getOrNull()
    }.toList()
}
