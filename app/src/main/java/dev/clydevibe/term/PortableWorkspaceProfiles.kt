package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import java.io.InputStream
import java.util.UUID
import org.json.JSONObject

/** A deliberately data-only format: no names, paths, commands, credentials or session identifiers. */
internal object PortableWorkspaceProfiles {
    const val MAX_PROFILES = 64
    const val MAX_BYTES = 4096
    private const val HEADER = "ClydeVibe workspace profiles v1"

    private const val SIZED_HEADER = "ClydeVibe workspace profiles v2"
    data class Size(val cols: Int, val rows: Int)
    data class Entry(val kind: SessionKind, val remote: Boolean, val size: Size? = null)

    fun encode(entries: List<Entry>): String? {
        if (entries.size !in 1..MAX_PROFILES) return null
        if (entries.any { it.size != null && (it.remote || it.size.cols !in 20..300 || it.size.rows !in 5..200) }) return null
        val sized = entries.any { it.size != null }
        return buildString {
            append(if (sized) SIZED_HEADER else HEADER).append('\n')
            entries.forEach {
                append(it.kind.name).append(' ').append(if (it.remote) "REMOTE" else "LOCAL")
                if (sized) append(' ').append(it.size?.let { size -> "${size.cols}x${size.rows}" } ?: "-")
                append('\n')
            }
        }.takeIf { it.length <= MAX_BYTES }
    }

    fun decode(text: String): List<Entry>? {
        if (text.length > MAX_BYTES) return null
        val lines = text.replace("\r\n", "\n").removeSuffix("\n").split('\n')
        val sized = lines.firstOrNull() == SIZED_HEADER
        if ((!sized && lines.firstOrNull() != HEADER) || lines.size !in 2..MAX_PROFILES + 1) return null
        return lines.drop(1).map { line ->
            val fields = line.split(' ')
            if (fields.size != (if (sized) 3 else 2)) return null
            val kind = SessionKind.entries.firstOrNull { it.name == fields[0] } ?: return null
            val remote = when (fields[1]) {
                "REMOTE" -> true
                "LOCAL" -> false
                else -> return null
            }
            val size = if (!sized || fields[2] == "-") null else {
                if (remote || !fields[2].matches(Regex("[1-9][0-9]{1,2}x[1-9][0-9]{0,2}"))) return null
                val cols = fields[2].substringBefore('x').toInt()
                val rows = fields[2].substringAfter('x').toInt()
                if (cols !in 20..300 || rows !in 5..200) return null
                Size(cols, rows)
            }
            Entry(kind, remote, size)
        }
    }

    /** Build only fresh inactive records, preserving even malformed or future existing records. */
    fun append(existing: Set<String>, entries: List<Entry>, workspace: String, directory: String): Set<String>? {
        if (encode(entries) == null) return null
        val records = existing.toMutableSet()
        val ids = existing.mapNotNull { runCatching { JSONObject(it).optString("id") }.getOrNull() }.toMutableSet()
        for (entry in entries) {
            var id: String
            do { id = UUID.randomUUID().toString() } while (!ids.add(id))
            records.add(JSONObject().put("id", id).put("kind", entry.kind.name)
                .put("workspaceName", workspace).put("workingDirectory", directory)
                .put("manualLaunchRequired", true)
                .apply { entry.size?.let { put("cols", it.cols).put("rows", it.rows) } }
                .put("remoteLaunchRequiresReview", entry.remote)
                .put("remoteProjectPath", if (entry.remote) directory else "").toString())
        }
        return records
    }

    fun allowsAutomaticLaunch(profile: JSONObject): Boolean = !profile.optBoolean("manualLaunchRequired", false)

    /** Read at most MAX_BYTES + 1, even from a provider with unknown or false size metadata. */
    fun read(input: InputStream): List<Entry>? {
        val bytes = ByteArray(MAX_BYTES + 1)
        var count = 0
        while (count < bytes.size) {
            val read = input.read(bytes, count, bytes.size - count)
            if (read < 0) break
            if (read == 0) return null
            count += read
        }
        if (count > MAX_BYTES || (0 until count).any { bytes[it].toInt() !in 0..127 }) return null
        return decode(String(bytes, 0, count, Charsets.US_ASCII))
    }
}
