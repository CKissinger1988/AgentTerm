package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import java.security.MessageDigest

/**
 * Read-only metadata index over retained checkpoint snapshots and owner-authored patch
 * fingerprints. It never restores, writes files, applies patches, or checks out git state.
 */
internal object RestorePointIndex {
    const val MAX_POINTS = 32
    const val MAX_FINGERPRINT = 128
    const val MAX_ID = 128
    const val MAX_AGE_MS = 30L * 60_000L

    enum class Comparison { SAME_HEAD, CHANGED, UNAVAILABLE, STALE }
    enum class Decision { ELIGIBLE, REFUSED_CHANGED, REFUSED_UNAVAILABLE, REFUSED_STALE, REFUSED_UNKNOWN_POINT }

    data class Point(
        val pointId: String,
        val savedAtMs: Long,
        val sourceKind: String?,
        val git: HandoffGitSnapshot?,
        val checkpointDigest: String,
        val patchFingerprint: String?,
    )

    data class Index(val points: List<Point>) {
        init {
            require(points.size <= MAX_POINTS)
            require(points.map { it.pointId }.distinct().size == points.size)
            points.forEach { require(validPoint(it)) }
        }
    }

    data class RestoreDecision(
        val pointId: String,
        val comparison: Comparison,
        val decision: Decision,
        val overrideRecorded: Boolean,
        val overrideReason: String?,
    )

    fun fromStoredCheckpoints(
        checkpoints: List<ProviderFailoverState.StoredCheckpoint>,
        patchFingerprints: Map<String, String> = emptyMap(),
        nowMs: Long = Long.MAX_VALUE,
        maxAgeMs: Long = MAX_AGE_MS,
    ): Index {
        require(checkpoints.size <= MAX_POINTS)
        require(patchFingerprints.size <= MAX_POINTS)
        require(maxAgeMs >= 0L)
        val points = checkpoints.map { stored -> pointFromStored(stored, patchFingerprints[pointIdFor(stored)], nowMs, maxAgeMs) }
        return Index(points.sortedByDescending { it.savedAtMs })
    }

    fun fromCheckpointStrings(
        encodedCheckpoints: List<String>,
        patchFingerprints: Map<String, String> = emptyMap(),
        nowMs: Long = Long.MAX_VALUE,
        maxAgeMs: Long = MAX_AGE_MS,
    ): Index {
        require(encodedCheckpoints.size <= MAX_POINTS)
        require(encodedCheckpoints.all { it.length <= 16_384 })
        val stored = encodedCheckpoints.map { encoded ->
            requireNotNull(ProviderFailoverState.decodeCheckpoint(encoded)) { "Malformed checkpoint" }
        }
        return fromStoredCheckpoints(stored, patchFingerprints, nowMs, maxAgeMs)
    }

    fun compare(
        point: Point,
        current: HandoffGitSnapshot?,
        nowMs: Long,
        maxAgeMs: Long = MAX_AGE_MS,
    ): Comparison {
        require(validPoint(point))
        require(maxAgeMs >= 0L)
        if (current != null) require(HandoffGitSnapshot.parse(current.encode()) == current)
        val age = ageMs(point.savedAtMs, nowMs)
        if (age == null || age > maxAgeMs) return Comparison.STALE
        if (current == null || point.git == null) return Comparison.UNAVAILABLE
        return if (sameHead(point.git, current)) Comparison.SAME_HEAD else Comparison.CHANGED
    }

    fun decideRestore(
        index: Index,
        pointId: String,
        current: HandoffGitSnapshot?,
        nowMs: Long,
        maxAgeMs: Long = MAX_AGE_MS,
        ownerOverride: String? = null,
    ): RestoreDecision {
        require(pointId.length in 1..MAX_ID)
        val point = index.points.firstOrNull { it.pointId == pointId }
            ?: return RestoreDecision(pointId, Comparison.UNAVAILABLE, Decision.REFUSED_UNKNOWN_POINT, false, null)
        val comparison = compare(point, current, nowMs, maxAgeMs)
        val refusal = when (comparison) {
            Comparison.SAME_HEAD -> null
            Comparison.CHANGED -> Decision.REFUSED_CHANGED
            Comparison.UNAVAILABLE -> Decision.REFUSED_UNAVAILABLE
            Comparison.STALE -> Decision.REFUSED_STALE
        }
        if (refusal == null) {
            return RestoreDecision(pointId, comparison, Decision.ELIGIBLE, false, null)
        }
        val reason = ownerOverride?.trim()?.takeIf { it.isNotEmpty() }
        if (reason != null) {
            require(reason.length <= 240)
            require(TaskInbox.validText(reason))
            require(!containsSensitive(reason))
            // Explicit owner override is recorded only; no restore/checkout/patch is executed.
            return RestoreDecision(pointId, comparison, Decision.ELIGIBLE, true, reason)
        }
        return RestoreDecision(pointId, comparison, refusal, false, null)
    }

    fun pointIdFor(stored: ProviderFailoverState.StoredCheckpoint): String =
        digest("point|" + stored.taskId + "|" + stored.savedAtMs + "|" + (stored.sourceKind?.name ?: ""))

    private fun pointFromStored(
        stored: ProviderFailoverState.StoredCheckpoint,
        patchFingerprint: String?,
        nowMs: Long,
        maxAgeMs: Long,
    ): Point {
        require(stored.taskId.isNotBlank() && stored.taskId.length <= 256)
        require(stored.savedAtMs >= 0L)
        require(nowMs == Long.MAX_VALUE || nowMs >= -1L)
        require(maxAgeMs >= 0L)
        stored.sourceKind?.let { require(it in SessionKind.values()) }
        val checkpoint = ProviderFailoverCheckpoint.create(stored.taskId, stored.savedAtMs, stored.fields)
        val snapshot = stored.snapshot
        if (snapshot != null) require(HandoffGitSnapshot.parse(snapshot.encode()) == snapshot)
        val normalizedPatch = normalizeFingerprint(patchFingerprint)
        val point = Point(
            pointId = pointIdFor(stored),
            savedAtMs = stored.savedAtMs,
            sourceKind = stored.sourceKind?.name,
            git = snapshot,
            checkpointDigest = digest(checkpointDigestInput(checkpoint, snapshot)),
            patchFingerprint = normalizedPatch,
        )
        require(validPoint(point))
        return point
    }

    private fun checkpointDigestInput(checkpoint: ProviderFailoverCheckpoint, snapshot: HandoffGitSnapshot?): String {
        val fields = ProviderFailoverCheckpoint.Field.values().joinToString("\u0000") { field ->
            field.name + "=" + (checkpoint.preview()[field] ?: "")
        }
        return checkpoint.taskId + "\u0000" + checkpoint.savedAtMs + "\u0000" + fields + "\u0000" + (snapshot?.encode() ?: "")
    }

    private fun sameHead(a: HandoffGitSnapshot, b: HandoffGitSnapshot): Boolean =
        a.repository == b.repository && a.head == b.head

    private fun ageMs(savedAtMs: Long, nowMs: Long): Long? {
        if (savedAtMs < 0L || nowMs < 0L) return null
        if (nowMs < savedAtMs) return null
        return nowMs - savedAtMs
    }

    private fun validPoint(point: Point): Boolean {
        if (point.pointId.length !in 1..MAX_ID) return false
        if (!point.pointId.matches(Regex("[A-Za-z0-9._:-]+"))) return false
        if (point.savedAtMs < 0L) return false
        if (point.sourceKind != null && point.sourceKind.length > 64) return false
        if (point.checkpointDigest.length !in 1..MAX_FINGERPRINT) return false
        if (!point.checkpointDigest.matches(Regex("[a-f0-9]{64}"))) return false
        if (point.patchFingerprint != null && !validFingerprint(point.patchFingerprint)) return false
        if (point.git != null && HandoffGitSnapshot.parse(point.git.encode()) != point.git) return false
        if (containsSensitive(point.pointId)) return false
        if (point.patchFingerprint != null && containsSensitive(point.patchFingerprint)) return false
        return true
    }

    private fun normalizeFingerprint(value: String?): String? {
        val normalized = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        require(validFingerprint(normalized))
        require(!containsSensitive(normalized))
        return normalized
    }

    private fun validFingerprint(value: String): Boolean =
        value.length in 1..MAX_FINGERPRINT && value.matches(Regex("[A-Za-z0-9._:-]+"))

    private fun containsSensitive(value: String): Boolean {
        val lower = value.lowercase()
        return lower.contains("token") || lower.contains("password") || lower.contains("secret") ||
            lower.contains("credential") || lower.contains("authorization") || lower.contains("api_key") ||
            lower.contains("private_key") || lower.contains("://")
    }

    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
