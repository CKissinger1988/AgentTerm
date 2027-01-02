package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class RestorePointIndexTest {
    private val snapshot = HandoffGitSnapshot("a".repeat(64), "b".repeat(40), 2, "c".repeat(64), "d".repeat(64), "e".repeat(64))
    private val otherRepoSnapshot = snapshot.copy(repository = "f".repeat(64))

    private fun stored(taskId: String, savedAt: Long, goal: String, source: SessionKind? = SessionKind.CODEX, git: HandoffGitSnapshot? = snapshot): ProviderFailoverState.StoredCheckpoint {
        val checkpoint = ProviderFailoverCheckpoint.create(taskId, savedAt, mapOf(ProviderFailoverCheckpoint.Field.GOAL to goal))
        val encoded = ProviderFailoverState.encodeCheckpoint(checkpoint, source ?: SessionKind.CODEX, git)
        val decoded = ProviderFailoverState.decodeCheckpoint(encoded)!!
        return if (source == null) decoded.copy(sourceKind = null) else decoded
    }

    @Test fun indexRoundTripBoundsAndOrdering() {
        val newer = stored("task:new", 200L, "newer")
        val older = stored("task:old", 100L, "older")
        val index = RestorePointIndex.fromStoredCheckpoints(listOf(older, newer), mapOf(RestorePointIndex.pointIdFor(older) to "patch:abc123"), nowMs = 200L)
        assertEquals(2, index.points.size)
        assertEquals(200L, index.points[0].savedAtMs)
        assertEquals("patch:abc123", index.points[1].patchFingerprint)
        // bounded: index creation should refuse oversized input
        val tooMany = (0 until RestorePointIndex.MAX_POINTS + 1).map { i -> stored("task:$i", i.toLong() + 1, "g$i") }
        try {
            RestorePointIndex.fromStoredCheckpoints(tooMany, nowMs = 10_000L)
            fail("expected bound failure")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test fun comparisonSameHeadChangedUnavailableAndStale() {
        val point = RestorePointIndex.fromStoredCheckpoints(listOf(stored("task:1", 100L, "goal")), nowMs = 100L).points.single()
        assertEquals(RestorePointIndex.Comparison.SAME_HEAD, RestorePointIndex.compare(point, snapshot.copy(changed = 9), 100L, 1000L))
        assertEquals(RestorePointIndex.Comparison.CHANGED, RestorePointIndex.compare(point, snapshot.copy(head = "0".repeat(40)), 100L, 1000L))
        assertEquals(RestorePointIndex.Comparison.CHANGED, RestorePointIndex.compare(point, otherRepoSnapshot, 100L, 1000L))
        assertEquals(RestorePointIndex.Comparison.UNAVAILABLE, RestorePointIndex.compare(point, null, 100L, 1000L))
        assertEquals(RestorePointIndex.Comparison.STALE, RestorePointIndex.compare(point, snapshot, 5_000L, 1000L))
        assertEquals(RestorePointIndex.Comparison.STALE, RestorePointIndex.compare(point, snapshot, 99L, 1000L)) // clock rollback/future point

        val noSnapshotPoint = RestorePointIndex.fromStoredCheckpoints(listOf(stored("task:2", 100L, "goal", git = null)), nowMs = 100L).points.single()
        assertEquals(RestorePointIndex.Comparison.UNAVAILABLE, RestorePointIndex.compare(noSnapshotPoint, snapshot, 100L, 1000L))
    }

    @Test fun refusesWhenWorkspaceChangedOrUnavailableButRecordsExplicitOverride() {
        val index = RestorePointIndex.fromStoredCheckpoints(listOf(stored("task:1", 100L, "goal")), nowMs = 100L)
        val id = index.points.single().pointId
        val changed = RestorePointIndex.decideRestore(index, id, snapshot.copy(head = "1".repeat(40)), 100L, 1000L)
        assertEquals(RestorePointIndex.Decision.REFUSED_CHANGED, changed.decision)
        assertFalse(changed.overrideRecorded)

        val unavailable = RestorePointIndex.decideRestore(index, id, null, 100L, 1000L)
        assertEquals(RestorePointIndex.Decision.REFUSED_UNAVAILABLE, unavailable.decision)

        val stale = RestorePointIndex.decideRestore(index, id, snapshot, 5_000L, 1000L)
        assertEquals(RestorePointIndex.Decision.REFUSED_STALE, stale.decision)
        assertFalse(stale.overrideRecorded)

        val overridden = RestorePointIndex.decideRestore(index, id, null, 100L, 1000L, ownerOverride = "Owner accepted risk after review")
        assertEquals(RestorePointIndex.Decision.ELIGIBLE, overridden.decision)
        assertEquals(RestorePointIndex.Comparison.UNAVAILABLE, overridden.comparison)
        assertTrue(overridden.overrideRecorded)
        assertEquals("Owner accepted risk after review", overridden.overrideReason)
        // no restore side effect exists to observe; decision object is metadata only
    }

    @Test fun explicitOverrideDoesNotBypassUnknownOrMalformedInputs() {
        val index = RestorePointIndex.fromStoredCheckpoints(listOf(stored("task:1", 100L, "goal")), nowMs = 100L)
        val unknown = RestorePointIndex.decideRestore(index, "missing", snapshot, 100L, 1000L, ownerOverride = "force")
        assertEquals(RestorePointIndex.Decision.REFUSED_UNKNOWN_POINT, unknown.decision)
        assertFalse(unknown.overrideRecorded)

        try {
            RestorePointIndex.decideRestore(index, index.points.single().pointId, snapshot.copy(head = "1".repeat(40)), 100L, 1000L, ownerOverride = "token=abc")
            fail("expected sensitive override rejection")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test fun malformedInputFailsClosed() {
        try {
            RestorePointIndex.fromCheckpointStrings(listOf("not-json"), nowMs = 100L)
            fail("expected malformed checkpoint rejection")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        try {
            val ok = ProviderFailoverState.encodeCheckpoint(
                ProviderFailoverCheckpoint.create("task:1", 100L, mapOf(ProviderFailoverCheckpoint.Field.GOAL to "g")),
                SessionKind.CODEX,
                snapshot,
            )
            RestorePointIndex.fromCheckpointStrings(listOf(ok), mapOf(RestorePointIndex.pointIdFor(ProviderFailoverState.decodeCheckpoint(ok)!!) to "bad fingerprint!"), nowMs = 100L)
            fail("expected bad fingerprint rejection")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test fun noMutationOfInputs() {
        val stored = stored("task:1", 100L, "goal")
        val original = stored.copy(fields = LinkedHashMap(stored.fields))
        val checkpoints = mutableListOf(stored)
        val fingerprints = mutableMapOf<String, String>()
        val index = RestorePointIndex.fromStoredCheckpoints(checkpoints, fingerprints, nowMs = 100L)
        RestorePointIndex.decideRestore(index, index.points.single().pointId, snapshot, 100L, 1000L)
        assertEquals(listOf(original), checkpoints)
        assertTrue(fingerprints.isEmpty())
        assertEquals("goal", stored.fields[ProviderFailoverCheckpoint.Field.GOAL])
    }
}
