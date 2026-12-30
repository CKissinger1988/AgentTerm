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

    data class Entry(val kind: SessionKind, val remote: Boolean)

    fun encode(entries: List<Entry>): String? {
        if (entries.size !in 1..MAX_PROFILES) return null
        return buildString {
            append(HEADER).append('\n')
            entries.forEach { append(it.kind.name).append(' ').append(if (it.remote) "REMOTE" else "LOCAL").append('\n') }
        }
    }

    fun decode(text: String): List<Entry>? {
        if (text.length > MAX_BYTES) return null
        val lines = text.replace("\r\n", "\n").removeSuffix("\n").split('\n')
        if (lines.firstOrNull() != HEADER || lines.size !in 2..MAX_PROFILES + 1) return null
        return lines.drop(1).map { line ->
            val fields = line.split(' ')
            if (fields.size != 2) return null
            val kind = SessionKind.entries.firstOrNull { it.name == fields[0] } ?: return null
            val remote = when (fields[1]) {
                "REMOTE" -> true
                "LOCAL" -> false
                else -> return null
            }
            Entry(kind, remote)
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
