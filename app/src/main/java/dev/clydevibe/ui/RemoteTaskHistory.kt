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
        result.outcome == Outcome.SUCCESS && result.exitCode == 0 &&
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
        (0 until minOf(array.length(), MAX_RECORDS)).mapNotNull { index ->
            runCatching {
                val item = array.getJSONArray(index)
                val id = item.getString(0)
                val profile = item.getString(1)
                val started = item.getLong(2)
                val duration = item.getLong(3)
                require(UUID.fromString(id).toString() == id && profile.matches(Regex("[0-9a-f]{64}")) &&
                    started > 0 && duration >= 0)
                val sequence = if (item.isNull(6)) null else item.getString(6)
                val step = if (item.isNull(7)) null else item.getInt(7)
                val total = if (item.isNull(8)) null else item.getInt(8)
                require(if (sequence == null) step == null && total == null else
                    UUID.fromString(sequence).toString() == sequence && total != null && total in 2..5 &&
                        step != null && step in 1..total)
                Entry(id, profile, started, duration, Outcome.valueOf(item.getString(4)),
                    if (item.isNull(5)) null else item.getInt(5), sequence, step, total)
            }.getOrNull()
        }.distinctBy { it.id }
    }.getOrDefault(emptyList())
}
