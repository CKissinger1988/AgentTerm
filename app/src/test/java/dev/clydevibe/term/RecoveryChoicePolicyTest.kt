package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryChoicePolicyTest {
    private val task = AgentTaskIdentity.create("profile-1", 100L)!!
    private val attemptA = AgentTaskIdentity.create("profile-1", 101L)!!
    private val attemptB = AgentTaskIdentity.create("profile-1", 102L)!!

    private fun attempt(
        revision: String = attemptA,
        choice: RecoveryChoicePolicy.Choice = RecoveryChoicePolicy.Choice.RESUME,
        outcome: RecoveryChoicePolicy.Outcome = RecoveryChoicePolicy.Outcome.PENDING,
        irreversible: Boolean = false,
        atMs: Long = 200L,
    ) = RecoveryChoicePolicy.Attempt(
        atMs = atMs,
        taskLineage = task,
        attemptRevision = revision,
        source = SessionKind.CODEX,
        destination = SessionKind.CLAUDE,
        choice = choice,
        outcome = outcome,
        irreversibleStep = irreversible,
    )

    @Test fun recordsAllThreeChoicesAndRoundTripsCodec() {
        var history = emptyList<RecoveryChoicePolicy.Attempt>()
        history = RecoveryChoicePolicy.recordChoice(history, attempt(choice = RecoveryChoicePolicy.Choice.RESUME))
        history = RecoveryChoicePolicy.recordChoice(history, attempt(revision = attemptB, choice = RecoveryChoicePolicy.Choice.RETRY_LAST_STEP, atMs = 201L))
        val startFresh = attempt(
            revision = AgentTaskIdentity.create("profile-1", 103L)!!,
            choice = RecoveryChoicePolicy.Choice.START_FRESH,
            atMs = 202L,
        )
        history = RecoveryChoicePolicy.recordChoice(history, startFresh)
        assertEquals(3, history.size)
        assertEquals(listOf(RecoveryChoicePolicy.Choice.RESUME, RecoveryChoicePolicy.Choice.RETRY_LAST_STEP, RecoveryChoicePolicy.Choice.START_FRESH), history.map { it.choice })
        val encoded = RecoveryChoicePolicy.encode(history)
        val decoded = RecoveryChoicePolicy.decode(encoded)
        assertEquals(history, decoded)
    }

    @Test fun outcomeTransitionsAreExplicitAndMonotonicForTerminalStates() {
        val initial = RecoveryChoicePolicy.recordChoice(emptyList(), attempt())
        val reviewed = RecoveryChoicePolicy.resolveOutcome(initial, attemptA, RecoveryChoicePolicy.Outcome.OWNER_REVIEWED, 300L)
        assertEquals(RecoveryChoicePolicy.Outcome.OWNER_REVIEWED, reviewed.single().outcome)
        val blocked = RecoveryChoicePolicy.resolveOutcome(reviewed, attemptA, RecoveryChoicePolicy.Outcome.BLOCKED, 301L)
        assertEquals(RecoveryChoicePolicy.Outcome.BLOCKED, blocked.single().outcome)
        val completed = RecoveryChoicePolicy.markCompleted(blocked, attemptA, 302L)
        assertEquals(RecoveryChoicePolicy.Outcome.COMPLETED, completed.single().outcome)
        val noRegression = RecoveryChoicePolicy.resolveOutcome(completed, attemptA, RecoveryChoicePolicy.Outcome.PENDING, 303L)
        assertEquals(RecoveryChoicePolicy.Outcome.COMPLETED, noRegression.single().outcome)
    }

    @Test fun doesNotReplaySuccessfulOrIrreversibleWork() {
        val completed = attempt(choice = RecoveryChoicePolicy.Choice.RETRY_LAST_STEP, outcome = RecoveryChoicePolicy.Outcome.COMPLETED)
        val irreversible = attempt(choice = RecoveryChoicePolicy.Choice.RETRY_LAST_STEP, irreversible = true)
        val resumed = attempt(choice = RecoveryChoicePolicy.Choice.RESUME)
        val retryable = attempt(choice = RecoveryChoicePolicy.Choice.RETRY_LAST_STEP, outcome = RecoveryChoicePolicy.Outcome.PENDING)
        val ownerReviewedRetry = attempt(choice = RecoveryChoicePolicy.Choice.RETRY_LAST_STEP, outcome = RecoveryChoicePolicy.Outcome.OWNER_REVIEWED)

        assertFalse(RecoveryChoicePolicy.canReplaySuccessfulStep(completed))
        assertFalse(RecoveryChoicePolicy.canReplaySuccessfulStep(irreversible))
        assertFalse(RecoveryChoicePolicy.canReplaySuccessfulStep(resumed))
        assertFalse(RecoveryChoicePolicy.canReplaySuccessfulStep(ownerReviewedRetry))
        assertTrue(RecoveryChoicePolicy.canReplaySuccessfulStep(retryable))

        val history = RecoveryChoicePolicy.recordChoice(RecoveryChoicePolicy.recordChoice(emptyList(), retryable), irreversible.copy(attemptRevision = attemptB, atMs = 201L))
        val resolved = RecoveryChoicePolicy.resolveOutcome(history, attemptA, RecoveryChoicePolicy.Outcome.COMPLETED, 400L)
        assertFalse(RecoveryChoicePolicy.canReplaySuccessfulStep(resolved.first { it.attemptRevision == attemptA }))
    }

    @Test fun rejectsMalformedDuplicateAndOutOfBoundsRecords() {
        val history = RecoveryChoicePolicy.recordChoice(emptyList(), attempt())
        val duplicate = RecoveryChoicePolicy.recordChoice(history, attempt(atMs = 999L))
        assertEquals(history, duplicate)

        val badLineage = RecoveryChoicePolicy.recordChoice(emptyList(), attempt().copy(taskLineage = "profile:bad:01"))
        assertTrue(badLineage.isEmpty())
        val badRevision = RecoveryChoicePolicy.recordChoice(emptyList(), attempt().copy(attemptRevision = "other"))
        assertTrue(badRevision.isEmpty())
        val futureNegative = RecoveryChoicePolicy.recordChoice(emptyList(), attempt(atMs = -1L))
        assertTrue(futureNegative.isEmpty())
        val shell = RecoveryChoicePolicy.recordChoice(emptyList(), attempt().copy(source = SessionKind.SHELL))
        assertTrue(shell.isEmpty())

        val longField = RecoveryChoicePolicy.Attempt(200L, task, attemptA, SessionKind.CODEX, null, RecoveryChoicePolicy.Choice.RESUME, RecoveryChoicePolicy.Outcome.PENDING, false)
        assertEquals(listOf(longField), RecoveryChoicePolicy.recordChoice(emptyList(), longField))

        val malformed = RecoveryChoicePolicy.decode("not-a-row\n${RecoveryChoicePolicy.encode(listOf(attempt()))}\n200\t$task\t$attemptA\tCODEX\t-\tRESUME\tPENDING\t2")
        assertEquals(listOf(attempt()), malformed)
    }

    @Test fun boundsHistoryAndExplicitCheckpointClear() {
        var history = emptyList<RecoveryChoicePolicy.Attempt>()
        for (i in 0 until 40) {
            val rev = AgentTaskIdentity.create("profile-1", 1000L + i.toLong())!!
            history = RecoveryChoicePolicy.recordChoice(
                history,
                attempt(revision = rev, choice = RecoveryChoicePolicy.Choice.RETRY_LAST_STEP, atMs = 2000L + i),
            )
        }
        assertEquals(RecoveryChoicePolicy.MAX_ATTEMPTS, history.size)
        assertEquals(1000L + 8L, AgentTaskIdentity.validLineage(history.first().attemptRevision)!!.substringAfterLast(':').toLong())

        val cleared = RecoveryChoicePolicy.clearCheckpointMarker(history, task, 5000L, AgentTaskIdentity.create("profile-1", 9999L)!!)
        assertTrue(cleared.any { it.attemptRevision == AgentTaskIdentity.create("profile-1", 9999L)!! && it.outcome == RecoveryChoicePolicy.Outcome.CLEARED })
        assertTrue(cleared.filter { it.taskLineage == task }.all { it.outcome == RecoveryChoicePolicy.Outcome.CLEARED })
        assertFalse(cleared.any { RecoveryChoicePolicy.canReplaySuccessfulStep(it) })

        val keepRevision = history.last().attemptRevision
        val clearedExisting = RecoveryChoicePolicy.clearCheckpointMarker(history, task, 5001L, keepRevision)
        assertEquals(RecoveryChoicePolicy.MAX_ATTEMPTS, clearedExisting.size)
        assertTrue(clearedExisting.none { it.attemptRevision == AgentTaskIdentity.create("profile-1", 9999L)!! })
    }

    @Test fun decodeRejectsDuplicateRevisionIdsAndUnknownValues() {
        val line = "${attempt().atMs}\t$task\t$attemptA\tCODEX\tCLAUDE\tRESUME\tPENDING\t0"
        val dup = RecoveryChoicePolicy.decode("$line\n$line")
        assertEquals(1, dup.size)
        val unknown = RecoveryChoicePolicy.decode("${attempt().atMs}\t$task\t$attemptA\tCODEX\tCLAUDE\tBOGUS\tPENDING\t0")
        assertTrue(unknown.isEmpty())
        val badTime = RecoveryChoicePolicy.resolveOutcome(listOf(attempt()), attemptA, RecoveryChoicePolicy.Outcome.COMPLETED, 0L)
        assertEquals(RecoveryChoicePolicy.Outcome.PENDING, badTime.single().outcome)
    }
}
