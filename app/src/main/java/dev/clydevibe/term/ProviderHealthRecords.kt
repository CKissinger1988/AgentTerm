package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.json.JSONArray
import org.json.JSONObject

/** Owner-reported provider outcomes, distinct from local inventory observations. */
internal object ProviderHealthRecords {
    const val LIMIT = 64
    enum class Outcome { CONNECTION_FAILURE, QUOTA_LIMIT, AUTH_FAILURE, RECOVERED }
    data class Record(val provider: SessionKind, val outcome: Outcome, val at: Long)
    fun append(records: List<Record>, record: Record): List<Record> {
        if (!AgentActivityJournal.isAgent(record.provider) || record.at <= 0) return records
        return (listOf(record) + records).take(LIMIT)
    }
    fun encode(records: List<Record>): String = JSONArray(records.take(LIMIT).map {
        JSONObject().put("provider", it.provider.name).put("outcome", it.outcome.name).put("at", it.at)
    }).toString()
    fun decode(raw: String?): List<Record> {
        if (raw == null || raw.length > 32768) return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        if (array.length() > LIMIT) return emptyList()
        return (0 until array.length()).mapNotNull { index -> runCatching {
            val row = array.getJSONObject(index)
            Record(SessionKind.valueOf(row.getString("provider")), Outcome.valueOf(row.getString("outcome")),
                row.getLong("at")).also { require(AgentActivityJournal.isAgent(it.provider) && it.at > 0) }
        }.getOrNull() }
    }
}
