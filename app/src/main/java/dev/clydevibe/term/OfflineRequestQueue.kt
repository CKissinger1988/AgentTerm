package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/**
 * Bounded, metadata-only offline request queue. Stores no credentials, prompt
 * text, paths, commands, or automatic-dispatch state. Every mutation is an
 * explicit owner-reviewed pure data transition; connectivity decisions never
 * dispatch work.
 */
internal object OfflineRequestQueue {
    const val MAX_ENTRIES = 16
    const val MAX_EPOCH_MS = 4_102_444_800_000L // 2100-01-01T00:00:00Z
    private val FINGERPRINT_PATTERN = Regex("[A-Fa-f0-9]{8,64}")

    enum class State { QUEUED, DISPATCH_REVIEWED }

    data class Entry(
        val createdAtMs: Long,
        val source: SessionKind,
        val destination: SessionKind?,
        val fingerprint: String,
        val state: State,
        val lastReviewedAtMs: Long?,
    )

    data class AgedEntry(val entry: Entry, val ageMs: Long)

    /**
     * Connectivity-return review report. Entries listed here require explicit
     * owner review before any dispatch decision; this report never dispatches.
     */
    data class ConnectivityReview(
        val needsOwnerReview: List<AgedEntry>,
        val dispatchReviewed: List<AgedEntry>,
    ) {
        val canDispatchAutomatically: Boolean = false
    }

    /** Review the canonical inbox; never create a second persisted queue or infer delivery. */
    data class InboxReview(val queued: Int, val blocked: Int, val windowRestricted: Int,
                           val templateRestricted: Int, val interruptedOrUnconfirmed: Int,
                           val prepared: Int, val oldestQueuedAt: Long?) {
        val canDispatchAutomatically = false
    }

    fun reviewInbox(entries: List<TaskInbox.Entry>, nowMs: Long): InboxReview {
        val queued = entries.filter { it.state == TaskInbox.State.QUEUED }
        return InboxReview(
            queued.size,
            queued.count { TaskInbox.blockers(entries, it)?.isNotEmpty() != false },
            queued.count { TaskWorkWindow.review(it.schedule, it.updatedAt, nowMs, false).window != TaskWorkWindow.Window.OPEN },
            queued.count { !TaskTemplates.canPrepare(it.template) },
            entries.count { it.state == TaskInbox.State.PREPARING || it.state == TaskInbox.State.UNCONFIRMED },
            entries.count { it.state == TaskInbox.State.PREPARED },
            queued.minOfOrNull { it.createdAt },
        )
    }

    private fun validTimestamp(value: Long): Boolean = value > 0L && value <= MAX_EPOCH_MS

    private fun validKind(kind: SessionKind): Boolean = AgentActivityJournal.isAgent(kind)

    private fun validEntry(entry: Entry): Entry? {
        if (!validTimestamp(entry.createdAtMs)) return null
        if (!validKind(entry.source)) return null
        if (entry.destination != null && !validKind(entry.destination)) return null
        if (!FINGERPRINT_PATTERN.matches(entry.fingerprint)) return null
        val reviewedAt = entry.lastReviewedAtMs
        when (entry.state) {
            State.QUEUED -> if (reviewedAt != null) return null
            State.DISPATCH_REVIEWED -> {
                if (reviewedAt == null) return null
                if (!validTimestamp(reviewedAt)) return null
                if (reviewedAt < entry.createdAtMs) return null
            }
        }
        return entry
    }

    fun enqueue(entries: List<Entry>, entry: Entry): List<Entry> {
        val sanitized = validEntry(entry) ?: return entries.take(MAX_ENTRIES)
        val existing = entries.mapNotNull(::validEntry).take(MAX_ENTRIES)
        if (existing.size >= MAX_ENTRIES) return existing
        if (existing.any { it.fingerprint == sanitized.fingerprint }) return existing
        return existing + sanitized
    }

    fun listWithAge(entries: List<Entry>, nowMs: Long): List<AgedEntry> {
        val safeNow = nowMs.coerceAtLeast(0L)
        return entries.mapNotNull(::validEntry).map { entry ->
            val ageMs = if (safeNow >= entry.createdAtMs) safeNow - entry.createdAtMs else 0L
            AgedEntry(entry, ageMs)
        }
    }

    fun markDispatchReviewed(entries: List<Entry>, fingerprint: String, reviewedAtMs: Long): List<Entry> {
        if (!FINGERPRINT_PATTERN.matches(fingerprint) || !validTimestamp(reviewedAtMs)) {
            return entries.mapNotNull(::validEntry).take(MAX_ENTRIES)
        }
        return entries.mapNotNull(::validEntry).take(MAX_ENTRIES).map { entry ->
            if (entry.fingerprint != fingerprint) return@map entry
            if (reviewedAtMs < entry.createdAtMs) return@map entry
            entry.copy(state = State.DISPATCH_REVIEWED, lastReviewedAtMs = reviewedAtMs)
        }
    }

    fun discard(entries: List<Entry>, fingerprint: String): List<Entry> {
        if (!FINGERPRINT_PATTERN.matches(fingerprint)) {
            return entries.mapNotNull(::validEntry).take(MAX_ENTRIES)
        }
        return entries.mapNotNull(::validEntry).take(MAX_ENTRIES).filterNot { it.fingerprint == fingerprint }
    }

    /**
     * Reports which entries need owner review after connectivity returns. This
     * function never dispatches and never mutates queue state.
     */
    fun reviewNeededOnConnectivity(entries: List<Entry>, nowMs: Long): ConnectivityReview {
        val aged = listWithAge(entries, nowMs)
        return ConnectivityReview(
            needsOwnerReview = aged.filter { it.entry.state == State.QUEUED },
            dispatchReviewed = aged.filter { it.entry.state == State.DISPATCH_REVIEWED },
        )
    }

    /** Fixed-field encoding keeps malformed records isolated and excludes free-form text. */
    fun encode(entries: List<Entry>): String = entries.mapNotNull(::validEntry).take(MAX_ENTRIES).joinToString("\n") { entry ->
        listOf(
            entry.createdAtMs.toString(),
            entry.source.name,
            entry.destination?.name ?: "-",
            entry.fingerprint,
            entry.state.name,
            entry.lastReviewedAtMs?.toString() ?: "-",
        ).joinToString("\t")
    }

    fun decode(text: String): List<Entry> {
        if (text.isBlank()) return emptyList()
        val out = ArrayList<Entry>(MAX_ENTRIES)
        val seen = HashSet<String>()
        for (line in text.lineSequence().take(MAX_ENTRIES)) {
            val entry = runCatching {
                val fields = line.split('\t')
                require(fields.size == 6)
                val createdAtMs = fields[0].toLong()
                val source = SessionKind.valueOf(fields[1])
                val destination = fields[2].takeUnless { it == "-" }?.let(SessionKind::valueOf)
                val fingerprint = fields[3]
                val state = State.valueOf(fields[4])
                val lastReviewedAtMs = fields[5].takeUnless { it == "-" }?.toLong()
                requireNotNull(validEntry(Entry(createdAtMs, source, destination, fingerprint, state, lastReviewedAtMs)))
            }.getOrNull() ?: continue
            if (!seen.add(entry.fingerprint)) continue
            out += entry
            if (out.size >= MAX_ENTRIES) break
        }
        return out
    }
}
