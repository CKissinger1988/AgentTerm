package dev.clydevibe.term

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

/** Owner-linked local inventory history. A link does not establish which executable ran a task. */
internal object TaskProviderVersions {
    const val MAX_TOTAL = 256
    const val MAX_PER_TASK = 8
    data class Record(val taskId: String, val requestDigest: String, val observation: ProviderInventoryHistory.Observation,
                      val linkedAt: Long)

    fun digest(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun valid(record: Record): Boolean = runCatching {
        require(UUID.fromString(record.taskId).toString() == record.taskId)
        require(record.requestDigest.matches(Regex("[a-f0-9]{64}")))
        require(record.linkedAt >= record.observation.at && record.observation.at > 0)
        require(ProviderInventoryHistory.decode(ProviderInventoryHistory.encode(listOf(record.observation))) ==
            listOf(record.observation))
    }.isSuccess

    fun link(records: List<Record>, task: TaskInbox.Entry, observation: ProviderInventoryHistory.Observation,
             now: Long): List<Record>? {
        val record = Record(task.id, digest(task.text), observation, now)
        if (!valid(record) || records.size >= MAX_TOTAL || records.count { it.taskId == task.id } >= MAX_PER_TASK ||
            records.any { it.taskId == task.id && it.requestDigest == record.requestDigest && it.observation == observation }) return null
        return records + record
    }

    fun current(records: List<Record>, task: TaskInbox.Entry): List<Record> {
        val requestDigest = digest(task.text)
        return records.filter { it.taskId == task.id && it.requestDigest == requestDigest }
    }

    fun describe(records: List<Record>): String {
        val previous = mutableMapOf<dev.clydevibe.env.SessionKind, ProviderInventoryHistory.Observation>()
        return records.sortedWith(compareBy<Record> { it.observation.at }.thenBy { it.linkedAt }).joinToString("\n\n") { record ->
            val row = record.observation
            val old = previous.put(row.kind, row)
            val changes = if (old == null) "First linked observation" else buildList {
                if (old.found != row.found) add("command presence changed")
                if (old.version != row.version) add("package version changed")
                if (old.architecture != row.architecture) add("architecture result changed")
                if (isEmpty()) add("same observed fields")
            }.joinToString(", ")
            "${row.kind.displayName} · ${java.util.Date(row.at)}\n" +
                "Command: ${if (row.found) "found" else "missing"} · package version: ${row.version ?: "unknown"}\n" +
                "${row.architecture.label}\n$changes"
        }.ifEmpty { "No observations linked to this request." }
    }

    fun encode(records: List<Record>): String {
        require(records.size <= MAX_TOTAL && records.all(::valid) &&
            records.groupingBy { it.taskId }.eachCount().values.all { it <= MAX_PER_TASK } &&
            records.distinctBy { Triple(it.taskId, it.requestDigest, it.observation) }.size == records.size)
        return JSONArray(records.map { record ->
            JSONObject().put("task", record.taskId).put("request", record.requestDigest).put("linked", record.linkedAt)
                .put("observation", JSONArray(ProviderInventoryHistory.encode(listOf(record.observation))).getJSONObject(0))
        }).toString()
    }

    fun decode(raw: String?): List<Record>? {
        if (raw == null) return emptyList()
        if (raw.length > 200_000) return null
        return runCatching {
            val array = JSONArray(raw)
            require(array.length() <= MAX_TOTAL)
            val records = (0 until array.length()).map { index ->
                val row = array.getJSONObject(index)
                val observation = ProviderInventoryHistory.decode(JSONArray().put(row.getJSONObject("observation")).toString()).single()
                val linked = when (val value = row.get("linked")) {
                    is Int -> value.toLong()
                    is Long -> value
                    else -> error("Invalid link timestamp")
                }
                Record(row.getString("task"), row.getString("request"), observation, linked)
            }
            encode(records) // Validate bounds, identities and duplicates before accepting persisted data.
            records
        }.getOrNull()
    }
}
