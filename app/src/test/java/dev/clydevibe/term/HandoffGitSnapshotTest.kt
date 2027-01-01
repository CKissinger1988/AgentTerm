package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class HandoffGitSnapshotTest {
    private val snapshot = HandoffGitSnapshot("a".repeat(64), "b".repeat(40), 4,
        "c".repeat(64), "d".repeat(64), "e".repeat(64))

    @Test fun exactSnapshotRoundTripAndChangesCompareDifferently() {
        assertEquals(snapshot, HandoffGitSnapshot.parse(snapshot.encode() + "\r\n"))
        assertNotEquals(snapshot, snapshot.copy(tracked = "f".repeat(64)))
        assertNotEquals(snapshot, snapshot.copy(repository = "f".repeat(64)))
        assertNull(HandoffGitSnapshot.parse(snapshot.encode() + "\n" + snapshot.encode()))
        assertNull(HandoffGitSnapshot.parse(snapshot.copy(changed = -1).encode()))
        assertNull(HandoffGitSnapshot.parse(snapshot.copy(head = "wrong").encode()))
    }

    @Test fun retainedSnapshotBindsToExactRevision() {
        val checkpoint = ProviderFailoverCheckpoint.create("revision:1", 10,
            mapOf(ProviderFailoverCheckpoint.Field.GOAL to "Review"))
        val history = ProviderFailoverState.recordCheckpoint(null, checkpoint, SessionKind.CODEX, snapshot)
        assertEquals(snapshot, ProviderFailoverState.checkpointForTask(history, "revision:1")?.snapshot)
        assertNull(ProviderFailoverState.checkpointForTask(history, "revision:2"))
        val unrelated = ProviderFailoverCheckpoint.create("revision:2", 11, checkpoint.preview())
        val next = ProviderFailoverState.recordCheckpoint(history, unrelated, SessionKind.CLAUDE)
        assertEquals(snapshot, ProviderFailoverState.checkpointForTask(next, "revision:1")?.snapshot)
        assertNull(ProviderFailoverState.checkpointForTask(next, "revision:2")?.snapshot)
    }
}
