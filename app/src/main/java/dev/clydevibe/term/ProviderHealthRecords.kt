package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import dev.clydevibe.ui.WorkspaceResourceContext
import org.json.JSONArray
import org.json.JSONObject

/** Owner-reported provider outcomes, distinct from local inventory observations. */
internal object ProviderHealthRecords {
    const val LIMIT = 64
    enum class Outcome { CONNECTION_FAILURE, QUOTA_LIMIT, AUTH_FAILURE, RECOVERED }
    data class Record(val provider: SessionKind, val outcome: Outcome, val at: Long,
                      val hostResources: WorkspaceResourceContext.Sample? = null)
    fun append(records: List<Record>, record: Record): List<Record> {
        if (!AgentActivityJournal.isAgent(record.provider) || record.at <= 0 ||
            (record.hostResources != null && record.hostResources.at != record.at)) return records
        return (listOf(record) + records).take(LIMIT)
    }
    fun encode(records: List<Record>): String = JSONArray(records.take(LIMIT).map {
        JSONObject().put("provider", it.provider.name).put("outcome", it.outcome.name).put("at", it.at).apply {
            it.hostResources?.takeIf { sample -> sample.at == it.at }?.let { sample ->
                put("hostResources", WorkspaceResourceContext.encode(sample))
            }
        }
    }).toString()
    fun decode(raw: String?): List<Record> {
        if (raw == null || raw.length > 32768) return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        if (array.length() > LIMIT) return emptyList()
        return (0 until array.length()).mapNotNull { index -> runCatching {
            val row = array.getJSONObject(index)
            val at = row.getLong("at")
            val sample = WorkspaceResourceContext.decode(row.optJSONObject("hostResources"))?.takeIf { it.at == at }
            Record(SessionKind.valueOf(row.getString("provider")), Outcome.valueOf(row.getString("outcome")),
                at, sample).also { require(AgentActivityJournal.isAgent(it.provider) && it.at > 0) }
        }.getOrNull() }
    }
}
