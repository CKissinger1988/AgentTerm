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

    /** Strict encode to bounded JSON. Fail closed on any out-of-bound or malformed input. */
    fun encode(bundle: RecoveryBundle): String? = runCatching {
        require(bundle.formatVersion == FORMAT_VERSION) { "unsupported format version" }
        require(bundle.exportedAtMs > 0L) { "export timestamp must be positive" }
        require(AgentActivityJournal.isAgent(bundle.exportedBy)) { "exporter must be an agent kind" }
        val revisions = bundle.taskRevisionIds
        require(revisions.size <= MAX_TASK_REVISION_IDS) { "too many task revision IDs" }
        require(revisions.all { AgentTaskIdentity.validLineage(it) != null }) { "task revision ID out of lineage" }
        val fingerprints = bundle.checkpointFingerprints
        require(fingerprints.size <= MAX_CHECKPOINT_FINGERPRINTS) { "too many checkpoint fingerprints" }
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

    /** Strict decode from bounded JSON. Fail closed on malformed input. */
    fun decode(text: String): RecoveryBundle? = runCatching {
        val root = JSONObject(text)
        require(root.getString("format") == FORMAT_VERSION) { "unsupported format version" }
        val exportedAt = root.getLong("exportedAt")
        require(exportedAt > 0L) { "export timestamp must be positive" }
        val exportedBy = SessionKind.valueOf(root.getString("exportedBy"))
        require(AgentActivityJournal.isAgent(exportedBy)) { "exporter must be an agent kind" }
        val revisionArray = root.getJSONArray("taskRevisionIds")
        require(revisionArray.length() <= MAX_TASK_REVISION_IDS) { "too many task revision IDs" }
        val taskRevisionIds = (0 until revisionArray.length()).mapNotNull { revisionArray.get(it) as? String }
        require(taskRevisionIds.size == revisionArray.length()) { "task revision IDs must be strings" }
        require(taskRevisionIds.all { AgentTaskIdentity.validLineage(it) != null }) { "task revision ID out of lineage" }
        val fingerprintArray = root.getJSONArray("checkpointFingerprints")
        require(fingerprintArray.length() <= MAX_CHECKPOINT_FINGERPRINTS) { "too many checkpoint fingerprints" }
        val checkpointFingerprints = (0 until fingerprintArray.length()).mapNotNull { fingerprintArray.get(it) as? String }
        require(checkpointFingerprints.size == fingerprintArray.length()) { "checkpoint fingerprints must be strings" }
        require(checkpointFingerprints.all { HandoffGitSnapshot.parse(it) != null }) { "checkpoint fingerprint out of bounds" }
        RecoveryBundle(FORMAT_VERSION, exportedAt, exportedBy, taskRevisionIds, checkpointFingerprints)
    }.getOrNull()

    /**
     * Reports the atomic export-marker pattern: write to a temp file, then rename to the final path.
     * This module only reports the pattern; it never writes any file, never imports, never auto-restores.
     */
    fun exportMarkerPlan(tempPath: String, finalPath: String): String =
        "WRITE $tempPath → RENAME $tempPath $finalPath (atomic marker; never imported or auto-restored)"

    /**
     * Interrupted-export detection: a marker exists but no completed bundle.
     * Pure state report; never writes files, never imports, never auto-restores.
     */
    fun isInterrupted(markerPresent: Boolean, bundlePresent: Boolean): Boolean =
        markerPresent && !bundlePresent
}
