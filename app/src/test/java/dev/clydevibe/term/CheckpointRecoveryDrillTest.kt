package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class CheckpointRecoveryDrillTest {
    private val id = "profile:session-1:100"
    private val checkpoint = ProviderFailoverState.StoredCheckpoint(id, 100L, SessionKind.CODEX,
        mapOf(ProviderFailoverCheckpoint.Field.GOAL to "Review checkpoint",
            ProviderFailoverCheckpoint.Field.NEXT to "Do not replay commands"))

    @Test fun exactSnapshotAndBindingWithoutMutation() {
        val saved = checkpoint.copy(fields = checkpoint.fields.toMap())
        val preview = CheckpointRecoveryDrill.open(checkpoint, saved, setOf(id), emptySet(), 200)!!
        assertEquals(CheckpointRecoveryDrill.Binding.LIVE_REVISION, preview.binding)
        assertEquals(CheckpointRecoveryDrill.Age.CURRENT, preview.age)
        assertEquals(checkpoint.fields, preview.notes)
        assertEquals(checkpoint, saved)
        assertTrue(CheckpointRecoveryDrill.describe(preview).contains("no terminal"))
        assertNull(CheckpointRecoveryDrill.open(checkpoint, null, emptySet(), emptySet(), 200))
        assertNull(CheckpointRecoveryDrill.open(checkpoint, saved.copy(savedAtMs = 101), setOf(id), emptySet(), 200))
    }

    @Test fun staleOrClockUnknownOnlyAndNoInventedMatch() {
        val expired = CheckpointRecoveryDrill.open(checkpoint, checkpoint, emptySet(), setOf(id), 300_100L)!!
        assertEquals(CheckpointRecoveryDrill.Age.EXPIRED, expired.age)
        assertEquals(CheckpointRecoveryDrill.Binding.SAVED_REVISION, expired.binding)
        assertTrue(CheckpointRecoveryDrill.describe(expired).contains("inspection only"))
        val unknown = CheckpointRecoveryDrill.open(checkpoint, checkpoint, emptySet(), emptySet(), 99)!!
        assertEquals(CheckpointRecoveryDrill.Age.CLOCK_UNKNOWN, unknown.age)
        assertEquals(CheckpointRecoveryDrill.Binding.NO_MATCH, unknown.binding)
        assertNull(CheckpointRecoveryDrill.open(checkpoint.copy(fields = emptyMap()), checkpoint.copy(fields = emptyMap()), emptySet(), emptySet(), 200))
    }
}
