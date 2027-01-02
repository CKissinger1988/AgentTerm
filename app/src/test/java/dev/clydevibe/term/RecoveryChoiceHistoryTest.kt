package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class RecoveryChoiceHistoryTest {
    private val lineage = "profile:profile-1:100"

    @Test fun recordsOwnerIntentWithoutClaimingExecution() {
        val first = RecoveryChoiceHistory.record(null, lineage, "profile-1", SessionKind.CODEX,
            RecoveryChoicePolicy.Choice.RESUME, 200L)!!
        val second = RecoveryChoiceHistory.record(first, lineage, "profile-1", SessionKind.CODEX,
            RecoveryChoicePolicy.Choice.RETRY_LAST_STEP, 200L)!!
        val entries = RecoveryChoicePolicy.decode(second)
        assertEquals(2, entries.size)
        assertEquals(listOf("profile:profile-1:200", "profile:profile-1:201"), entries.map { it.attemptRevision })
        assertTrue(entries.all { it.taskLineage == lineage && it.outcome == RecoveryChoicePolicy.Outcome.OWNER_REVIEWED })
        assertTrue(entries.none { it.irreversibleStep || RecoveryChoicePolicy.canReplaySuccessfulStep(it) })
    }

    @Test fun rejectsUnknownIdentityAndBoundsHistory() {
        assertNull(RecoveryChoiceHistory.record(null, null, "profile-1", SessionKind.CODEX,
            RecoveryChoicePolicy.Choice.START_FRESH, 200L))
        assertNull(RecoveryChoiceHistory.record(null, lineage, "profile-1", SessionKind.SHELL,
            RecoveryChoicePolicy.Choice.START_FRESH, 200L))
        assertNull(RecoveryChoiceHistory.record(null, lineage, "bad id", SessionKind.CODEX,
            RecoveryChoicePolicy.Choice.START_FRESH, 200L))
        var history: String? = null
        for (i in 1..40) {
            history = RecoveryChoiceHistory.record(history, lineage, "profile-1", SessionKind.CODEX,
                RecoveryChoicePolicy.Choice.START_FRESH, 1000L + i)
        }
        val entries = RecoveryChoicePolicy.decode(history.orEmpty())
        assertEquals(RecoveryChoicePolicy.MAX_ATTEMPTS, entries.size)
        assertEquals(1009L, entries.first().atMs)
    }
}
