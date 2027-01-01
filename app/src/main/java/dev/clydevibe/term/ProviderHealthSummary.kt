package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/** A view of owner-reported outcomes. It does not perform a live provider check. */
internal object ProviderHealthSummary {
    enum class State { UNKNOWN, HEALTHY, CONNECTION_FAILURE, QUOTA_LIMIT, AUTH_FAILURE, STALE }
    data class Summary(val provider: SessionKind, val state: State, val latest: ProviderHealthRecords.Record?)

    /**
     * Inspect at most the retained history limit. The greatest timestamp wins, with
     * the first retained record winning ties (append places new records first).
     * Invalid and future observations cannot establish current health.
     */
    fun summarize(
        records: List<ProviderHealthRecords.Record>,
        provider: SessionKind,
        now: Long,
        staleAfterMillis: Long
    ): Summary {
        require(now >= 0 && staleAfterMillis >= 0)
        if (!AgentActivityJournal.isAgent(provider)) return Summary(provider, State.UNKNOWN, null)
        var latest: ProviderHealthRecords.Record? = null
        for (index in 0 until minOf(records.size, ProviderHealthRecords.LIMIT)) {
            val record = records[index]
            if (record.provider == provider && record.at > 0 && record.at <= now &&
                (latest == null || record.at > latest.at)) {
                latest = record
            }
        }
        val observed = latest ?: return Summary(provider, State.UNKNOWN, null)
        val state = if (now - observed.at > staleAfterMillis) State.STALE else when (observed.outcome) {
            ProviderHealthRecords.Outcome.RECOVERED -> State.HEALTHY
            ProviderHealthRecords.Outcome.CONNECTION_FAILURE -> State.CONNECTION_FAILURE
            ProviderHealthRecords.Outcome.QUOTA_LIMIT -> State.QUOTA_LIMIT
            ProviderHealthRecords.Outcome.AUTH_FAILURE -> State.AUTH_FAILURE
        }
        return Summary(provider, state, observed)
    }
}
