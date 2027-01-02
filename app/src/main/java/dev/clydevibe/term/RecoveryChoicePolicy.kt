package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/**
 * Pure metadata-only policy for explicit owner recovery choices. It records
 * attempt outcomes without replaying successful or irreversible work, never
 * creates sessions, sends prompts, runs commands, or claims provider progress.
 */
internal object RecoveryChoicePolicy {
    const val MAX_ATTEMPTS = 32
    const val MAX_FIELD = 128
    private val fieldPattern = Regex("[A-Za-z0-9._:-]{1,$MAX_FIELD}")

    enum class Choice { RESUME, RETRY_LAST_STEP, START_FRESH }
    enum class Outcome { PENDING, OWNER_REVIEWED, COMPLETED, BLOCKED, CLEARED }

    data class Attempt(
        val atMs: Long,
        val taskLineage: String,
        val attemptRevision: String,
        val source: SessionKind,
        val destination: SessionKind? = null,
        val choice: Choice,
        val outcome: Outcome = Outcome.PENDING,
        val irreversibleStep: Boolean = false,
    )

    private fun validKind(kind: SessionKind?): Boolean = kind == null || AgentActivityJournal.isAgent(kind)

    private fun validField(value: String): Boolean = fieldPattern.matches(value)

    private fun validAttempt(attempt: Attempt): Attempt? {
        if (attempt.atMs <= 0L) return null
        val task = AgentTaskIdentity.validLineage(attempt.taskLineage) ?: return null
        val revision = AgentTaskIdentity.validLineage(attempt.attemptRevision) ?: return null
        if (!validKind(attempt.source) || !validKind(attempt.destination)) return null
        if (attempt.source == SessionKind.SHELL || attempt.destination == SessionKind.SHELL) return null
        if (!validField(task) || !validField(revision)) return null
        return attempt.copy(taskLineage = task, attemptRevision = revision)
    }

    fun recordChoice(history: List<Attempt>, attempt: Attempt): List<Attempt> {
        val sanitized = validAttempt(attempt) ?: return history.mapNotNull(::validAttempt).takeLast(MAX_ATTEMPTS)
        val existing = history.mapNotNull(::validAttempt).takeLast(MAX_ATTEMPTS)
        if (existing.any { it.attemptRevision == sanitized.attemptRevision }) return existing
        return (existing + sanitized).takeLast(MAX_ATTEMPTS)
    }

    fun resolveOutcome(
        history: List<Attempt>,
        attemptRevision: String,
        outcome: Outcome,
        nowMs: Long,
        irreversibleStep: Boolean? = null,
    ): List<Attempt> {
        val revision = AgentTaskIdentity.validLineage(attemptRevision) ?: return history.mapNotNull(::validAttempt).takeLast(MAX_ATTEMPTS)
        if (nowMs <= 0L) return history.mapNotNull(::validAttempt).takeLast(MAX_ATTEMPTS)
        var found = false
        val out = history.mapNotNull(::validAttempt).takeLast(MAX_ATTEMPTS).map { attempt ->
            if (attempt.attemptRevision != revision) return@map attempt
            found = true
            if (nowMs < attempt.atMs) return@map attempt
            val nextIrreversible = irreversibleStep ?: attempt.irreversibleStep
            // Completed/cleared attempts stay terminal; do not replay or regress them.
            if (attempt.outcome == Outcome.COMPLETED || attempt.outcome == Outcome.CLEARED) return@map attempt
            if (outcome == Outcome.PENDING && attempt.outcome != Outcome.PENDING) return@map attempt
            attempt.copy(outcome = outcome, irreversibleStep = nextIrreversible)
        }
        return if (found) out else out
    }

    fun markCompleted(history: List<Attempt>, attemptRevision: String, nowMs: Long): List<Attempt> =
        resolveOutcome(history, attemptRevision, Outcome.COMPLETED, nowMs)

    /** Irreversible or already-successful work must not be replayed by recovery choices. */
    fun canReplaySuccessfulStep(attempt: Attempt): Boolean {
        val sanitized = validAttempt(attempt) ?: return false
        if (sanitized.irreversibleStep) return false
        if (sanitized.choice == Choice.RESUME) return false
        if (sanitized.outcome == Outcome.COMPLETED || sanitized.outcome == Outcome.CLEARED) return false
        return sanitized.choice == Choice.RETRY_LAST_STEP && sanitized.outcome != Outcome.OWNER_REVIEWED
    }

    /** Owner completion/clear marker: keeps task identity but clears replayable checkpoint state. */
    fun clearCheckpointMarker(
        history: List<Attempt>,
        taskLineage: String,
        nowMs: Long,
        attemptRevision: String,
    ): List<Attempt> {
        val task = AgentTaskIdentity.validLineage(taskLineage) ?: return history.mapNotNull(::validAttempt).takeLast(MAX_ATTEMPTS)
        val revision = AgentTaskIdentity.validLineage(attemptRevision) ?: return history.mapNotNull(::validAttempt).takeLast(MAX_ATTEMPTS)
        if (nowMs <= 0L) return history.mapNotNull(::validAttempt).takeLast(MAX_ATTEMPTS)
        val existing = history.mapNotNull(::validAttempt).takeLast(MAX_ATTEMPTS)
        val updated = existing.map {
            if (it.taskLineage == task) it.copy(outcome = Outcome.CLEARED, irreversibleStep = it.irreversibleStep) else it
        }
        if (updated.any { it.attemptRevision == revision }) return updated
        val marker = Attempt(
            atMs = nowMs,
            taskLineage = task,
            attemptRevision = revision,
            source = SessionKind.CODEX,
            destination = null,
            choice = Choice.START_FRESH,
            outcome = Outcome.CLEARED,
            irreversibleStep = false,
        )
        val sanitized = validAttempt(marker) ?: return updated
        return (updated + sanitized).takeLast(MAX_ATTEMPTS)
    }

    fun boundedHistory(history: List<Attempt>): List<Attempt> = history.mapNotNull(::validAttempt).takeLast(MAX_ATTEMPTS)

    /** Fixed-field encoding keeps malformed records isolated and excludes free-form text. */
    fun encode(attempts: List<Attempt>): String = attempts.mapNotNull(::validAttempt).takeLast(MAX_ATTEMPTS).joinToString("\n") { attempt ->
        listOf(
            attempt.atMs.toString(),
            attempt.taskLineage,
            attempt.attemptRevision,
            attempt.source.name,
            attempt.destination?.name ?: "-",
            attempt.choice.name,
            attempt.outcome.name,
            if (attempt.irreversibleStep) "1" else "0",
        ).joinToString("\t")
    }

    fun decode(text: String): List<Attempt> {
        if (text.isBlank()) return emptyList()
        val out = ArrayList<Attempt>(MAX_ATTEMPTS)
        val seen = HashSet<String>()
        for (line in text.lineSequence().take(MAX_ATTEMPTS)) {
            val attempt = runCatching {
                val fields = line.split('\t')
                require(fields.size == 8)
                val atMs = fields[0].toLong()
                val taskLineage = fields[1]
                val attemptRevision = fields[2]
                val source = SessionKind.valueOf(fields[3])
                val destination = fields[4].takeUnless { it == "-" }?.let(SessionKind::valueOf)
                val choice = Choice.valueOf(fields[5])
                val outcome = Outcome.valueOf(fields[6])
                val irreversible = when (fields[7]) {
                    "1" -> true
                    "0" -> false
                    else -> error("Invalid irreversible flag")
                }
                requireNotNull(validAttempt(Attempt(atMs, taskLineage, attemptRevision, source, destination, choice, outcome, irreversible)))
            }.getOrNull() ?: continue
            if (!seen.add(attempt.attemptRevision)) continue
            out += attempt
            if (out.size >= MAX_ATTEMPTS) break
        }
        return out
    }
}
