package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bounded metadata-only export policy for recovery bundles.
 *
 * Encodes a review-safe snapshot containing only: bounded task revision IDs,
 * checkpoint fingerprints, an export timestamp, the export format version and the
 * exporting agent kind. Export-only: no import, no restore, no command replay, no
 * file writes and no auto-restore.
 */
internal object RecoveryBundleExport {
    const val FORMAT_VERSION = "clydevibe-recovery-bundle-1"
    const val MAX_TASK_REVISION_IDS = 16
    const val MAX_CHECKPOINT_FINGERPRINTS = 16
    const val MAX_BYTES = 64 * 1024

    /** Marker describing an in-flight export; this module only reports the pattern, never writes it. */
    data class ExportMarker(
        val tempPath: String,
        val finalPath: String,
        val createdAtMs: Long,
        val formatVersion: String,
    )

    /** Bounded metadata-only recovery bundle record. */
    data class RecoveryBundle(
        val formatVersion: String,
        val exportedAtMs: Long,
        val exportedBy: SessionKind,
        val taskRevisionIds: List<String>,
        val checkpointFingerprints: List<String>,
    )

    /** Select only the validated revision and Git metadata. Checkpoint notes never enter the bundle. */
    fun forCheckpoint(
        checkpoint: ProviderFailoverState.StoredCheckpoint,
        exportedBy: SessionKind,
        nowMs: Long,
    ): RecoveryBundle? {
        val snapshot = checkpoint.snapshot ?: return null
        val bundle = RecoveryBundle(FORMAT_VERSION, nowMs, exportedBy,
            listOf(checkpoint.taskId), listOf(snapshot.encode()))
        return bundle.takeIf { encode(it) != null }
    }

    /** Strict encode to bounded JSON. Fail closed on any out-of-bound or malformed input. */
    fun encode(bundle: RecoveryBundle): String? = runCatching {
        require(bundle.formatVersion == FORMAT_VERSION) { "unsupported format version" }
        require(bundle.exportedAtMs > 0L) { "export timestamp must be positive" }
        require(AgentActivityJournal.isAgent(bundle.exportedBy)) { "exporter must be an agent kind" }
        val revisions = bundle.taskRevisionIds
        require(revisions.size <= MAX_TASK_REVISION_IDS && revisions.distinct().size == revisions.size) { "too many or duplicate task revision IDs" }
        require(revisions.all { AgentTaskIdentity.validLineage(it) != null }) { "task revision ID out of lineage" }
        val fingerprints = bundle.checkpointFingerprints
        require(fingerprints.size <= MAX_CHECKPOINT_FINGERPRINTS && fingerprints.distinct().size == fingerprints.size) { "too many or duplicate checkpoint fingerprints" }
        require(fingerprints.all { HandoffGitSnapshot.parse(it) != null }) { "checkpoint fingerprint out of bounds" }
        JSONObject()
            .put("format", FORMAT_VERSION)
            .put("exportedAt", bundle.exportedAtMs)
            .put("exportedBy", bundle.exportedBy.name)
            .put("taskRevisionIds", JSONArray(revisions))
            .put("checkpointFingerprints", JSONArray(fingerprints))
            .toString(2).also { json ->
                require(json.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "export exceeds byte bound" }
            }
    }.getOrNull()

    /** Parse only the exact JSON schema, without JSONObject's string/number coercions. */
    fun decode(text: String): RecoveryBundle? = runCatching {
        require(text.length <= MAX_BYTES && text.toByteArray(Charsets.UTF_8).size <= MAX_BYTES)
        val reader = BundleReader(text)
        val fields = mutableMapOf<String, Any>()
        reader.expect('{')
        if (!reader.consume('}')) {
            do {
                val key = reader.string()
                require(key !in fields)
                reader.expect(':')
                fields[key] = when (key) {
                    "format", "exportedBy" -> reader.string()
                    "exportedAt" -> reader.positiveLong()
                    "taskRevisionIds" -> reader.strings(MAX_TASK_REVISION_IDS)
                    "checkpointFingerprints" -> reader.strings(MAX_CHECKPOINT_FINGERPRINTS)
                    else -> error("Unknown field")
                }
            } while (reader.consume(','))
            reader.expect('}')
        }
        reader.end()
        require(fields.size == 5 && fields["format"] == FORMAT_VERSION)
        val exportedAt = fields["exportedAt"] as Long
        val exportedBy = SessionKind.valueOf(fields["exportedBy"] as String)
        @Suppress("UNCHECKED_CAST")
        val revisions = fields["taskRevisionIds"] as List<String>
        @Suppress("UNCHECKED_CAST")
        val fingerprints = fields["checkpointFingerprints"] as List<String>
        val bundle = RecoveryBundle(FORMAT_VERSION, exportedAt, exportedBy, revisions, fingerprints)
        require(encode(bundle) != null)
        bundle
    }.getOrNull()

    /** Small bounded JSON reader for strings, positive integers and string arrays. */
    private class BundleReader(private val text: String) {
        private var pos = 0
        private fun space() {
            while (pos < text.length && text[pos] in " \t\r\n") pos++
        }
        fun consume(c: Char): Boolean {
            space()
            if (pos >= text.length || text[pos] != c) return false
            pos++
            return true
        }
        fun expect(c: Char) { require(consume(c)) }
        fun end() { space(); require(pos == text.length) }
        fun positiveLong(): Long {
            space()
            val start = pos
            while (pos < text.length && text[pos] in '0'..'9') pos++
            require(pos > start && text[start] != '0' && pos - start <= 19)
            return text.substring(start, pos).toLong().also { require(it > 0) }
        }
        fun string(): String {
            expect('"')
            val result = StringBuilder()
            while (pos < text.length) {
                val c = text[pos++]
                when {
                    c == '"' -> return result.toString()
                    c == '\\' -> {
                        require(pos < text.length)
                        when (val escaped = text[pos++]) {
                            '"', '\\', '/' -> result.append(escaped)
                            'b' -> result.append('\b')
                            'f' -> result.append('\u000c')
                            'n' -> result.append('\n')
                            'r' -> result.append('\r')
                            't' -> result.append('\t')
                            'u' -> {
                                require(pos + 4 <= text.length)
                                val hex = text.substring(pos, pos + 4)
                                require(hex.all { it in "0123456789abcdefABCDEF" })
                                result.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> error("Invalid escape")
                        }
                    }
                    c.code < 0x20 -> error("Invalid string")
                    else -> result.append(c)
                }
            }
            error("Unterminated string")
        }
        fun strings(limit: Int): List<String> {
            expect('[')
            val values = mutableListOf<String>()
            if (!consume(']')) {
                do {
                    require(values.size < limit)
                    values += string()
                } while (consume(','))
                expect(']')
            }
            return values
        }
    }

    /**
     * Reports the atomic export-marker pattern: write to a temp file, then rename to the final path.
     * This module only reports the pattern; it never writes any file, never imports, never auto-restores.
     */
    fun exportMarkerPlan(tempPath: String, finalPath: String): String =
        "WRITE $tempPath → RENAME $tempPath $finalPath (atomic marker plan only; no I/O performed)"

    /**
     * Interrupted-export detection: a marker exists but no completed bundle.
     * Pure state report; never writes files, never imports, never auto-restores.
     */
    fun isInterrupted(markerPresent: Boolean, bundlePresent: Boolean): Boolean =
        markerPresent && !bundlePresent
}
