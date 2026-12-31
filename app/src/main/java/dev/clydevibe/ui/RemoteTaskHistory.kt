package dev.clydevibe.ui

import org.json.JSONArray
import java.security.MessageDigest
import java.util.UUID

/** Only result metadata is retained; never store command, output, endpoint or credentials. */
internal object RemoteTaskHistory {
    const val MAX_RECORDS = 20
    enum class Outcome { PENDING, SUCCESS, FAILURE, UNKNOWN, STOPPED }
    data class Entry(val id: String, val profile: String, val started: Long, val duration: Long,
                     val outcome: Outcome, val exitCode: Int?, val sequenceId: String? = null,
                     val step: Int? = null, val total: Int? = null)
    fun begin(profile: RemoteSshProfile, now: Long, sequence: RemoteTaskSequence? = null): Entry {
        val identity = listOf(profile.host, profile.username, profile.port.toString(), profile.remotePath)
            .joinToString("\u0000")
        val hash = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return Entry(UUID.randomUUID().toString(), hash, now, 0, Outcome.PENDING, null,
            sequence?.id, sequence?.step, sequence?.total)
    }
    fun finish(entry: Entry, now: Long, code: Int?, error: Boolean, stopped: Boolean = false): Entry {
        val result = when {
            stopped -> Outcome.STOPPED
            error || code == null || code == 255 -> Outcome.UNKNOWN
            code == 0 -> Outcome.SUCCESS
            else -> Outcome.FAILURE
        }
        return entry.copy(duration = (now - entry.started).coerceAtLeast(0), outcome = result, exitCode = code)
    }
    fun canBrowseOutputs(result: Entry): Boolean =
        validOutcomeExit(result.outcome, result.exitCode) && result.outcome == Outcome.SUCCESS && result.exitCode == 0 &&
            (if (result.sequenceId == null) result.step == null && result.total == null
             else result.total != null && result.total in 2..5 && result.step == result.total)

    fun update(entries: List<Entry>, next: Entry): List<Entry> =
        (listOf(next) + entries.filterNot { it.id == next.id }).take(MAX_RECORDS)

    fun encode(entries: List<Entry>): String = JSONArray().apply {
        entries.take(MAX_RECORDS).forEach {
            put(JSONArray().put(it.id).put(it.profile).put(it.started).put(it.duration)
                .put(it.outcome.name).put(it.exitCode ?: org.json.JSONObject.NULL)
                .put(it.sequenceId ?: org.json.JSONObject.NULL).put(it.step ?: org.json.JSONObject.NULL)
                .put(it.total ?: org.json.JSONObject.NULL))
        }
    }.toString()

    fun decode(raw: String): List<Entry> = runCatching {
        require(raw.length <= 20_000)
        val array = JSONArray(raw)
        require(array.length() <= MAX_RECORDS)
        val entries = mutableListOf<Entry>()
        val rawIds = mutableMapOf<String, Int>()
        val invalidIds = mutableSetOf<String>()
        val invalidSequences = mutableSetOf<String>()
        val rawRows = mutableListOf<Pair<String?, String?>>()
        for (index in 0 until array.length()) {
            val item = runCatching { array.getJSONArray(index) }.getOrNull() ?: continue
            val rawId = item.stringAt(0)
            val rawSequence = if (item.length() > 6) item.stringAt(6) else null
            rawRows.add(rawId to rawSequence)
            rawId?.let { rawIds[it] = (rawIds[it] ?: 0) + 1 }
            val entry = runCatching { decodeEntry(item) }.getOrNull()
            if (entry == null) {
                rawId?.let(invalidIds::add)
                rawSequence?.let(invalidSequences::add)
            } else entries += entry
        }
        val duplicateIds = rawIds.filterValues { it > 1 }.keys
        val taintedIds = invalidIds + duplicateIds
        val ambiguousSequences = invalidSequences.toMutableSet().apply {
            addAll(rawRows.filter { it.first in taintedIds }.mapNotNull { it.second })
        }
        val sequences = entries.filter { it.sequenceId != null }.groupBy { it.sequenceId }
        for ((sequence, group) in sequences) {
            if (group.map { it.step }.toSet().size != group.size ||
                group.map { it.total to it.profile }.toSet().size != 1) {
                sequence?.let { ambiguousSequences.add(it) }
            }
        }
        entries.filter { entry ->
            entry.id !in taintedIds && entry.sequenceId !in ambiguousSequences
        }
    }.getOrDefault(emptyList())

    private fun decodeEntry(item: JSONArray): Entry {
        require(item.length() == 6 || item.length() == 9)
        val id = item.get(0).strictString()
        val profile = item.get(1).strictString()
        val started = item.get(2).strictLong()
        val duration = item.get(3).strictLong()
        val outcome = Outcome.valueOf(item.get(4).strictString())
        val exitCode = if (item.isNull(5)) null else item.get(5).strictInt()
        val sequence = if (item.length() == 6 || item.isNull(6)) null else item.get(6).strictString()
        val step = if (item.length() == 6 || item.isNull(7)) null else item.get(7).strictInt()
        val total = if (item.length() == 6 || item.isNull(8)) null else item.get(8).strictInt()
        require(UUID.fromString(id).toString() == id && profile.matches(Regex("[0-9a-f]{64}")) &&
            started > 0 && duration >= 0 && validOutcomeExit(outcome, exitCode))
        require(if (sequence == null) step == null && total == null else
            UUID.fromString(sequence).toString() == sequence && total != null && total in 2..5 &&
                step != null && step in 1..total)
        return Entry(id, profile, started, duration, outcome, exitCode, sequence, step, total)
    }

    private fun JSONArray.stringAt(index: Int): String? =
        if (index !in 0 until length()) null else runCatching { get(index) as? String }.getOrNull()

    private fun validOutcomeExit(outcome: Outcome, exitCode: Int?): Boolean = when (outcome) {
        Outcome.PENDING -> exitCode == null
        // Local stop and activity teardown call finish with a null code.
        Outcome.STOPPED -> exitCode == null
        Outcome.SUCCESS -> exitCode == 0
        Outcome.FAILURE -> exitCode != null && exitCode in 1..254
        // Transport errors can accompany a missing code or a remote process status.
        Outcome.UNKNOWN -> exitCode == null || exitCode in 0..255
    }

    private fun Any.strictString(): String {
        require(this is String)
        return this
    }

    private fun Any.strictLong(): Long = when (this) {
        is Int -> toLong()
        is Long -> this
        else -> error("Expected integral JSON number")
    }

    private fun Any.strictInt(): Int {
        val value = strictLong()
        require(value in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong())
        return value.toInt()
    }
}
