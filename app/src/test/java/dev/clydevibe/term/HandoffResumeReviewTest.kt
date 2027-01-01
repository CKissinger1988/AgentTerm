package dev.clydevibe.term

import dev.clydevibe.term.HandoffResumeReview.PendingTask
import dev.clydevibe.term.HandoffResumeReview.Reason
import dev.clydevibe.term.ProviderFailoverCheckpoint.Field
import org.junit.Assert.*
import org.junit.Test

class HandoffResumeReviewTest {
    private val now = 10_000_000L
    private val staleAge = AgentTaskHealth.REVIEW_AFTER_MS
    private val lineageA = AgentTaskIdentity.create("p1", 100L)!!
    private val lineageB = AgentTaskIdentity.create("p2", 200L)!!

    private fun checkpoint(savedAtMs: Long, taskId: String = lineageA): ProviderFailoverCheckpoint =
        ProviderFailoverCheckpoint.create(taskId, savedAtMs, mapOf(Field.GOAL to "Continue work"))

    @Test fun pausedNoReviewWhenNothingPendingAndCheckpointFresh() {
        val report = HandoffResumeReview.evaluate(
            paused = true,
            pending = emptyList(),
            retainedCheckpoint = checkpoint(now - 60_000L),
            nowMs = now,
            staleAgeMs = staleAge,
        )
        assertFalse(report.reviewRequired)
        assertTrue(report.reasons.isEmpty())
        assertEquals(0, report.pendingCount)
    }

    @Test fun notPausedNeverRequiresReview() {
        val report = HandoffResumeReview.evaluate(
            paused = false,
            pending = listOf(PendingTask(lineageA, now - staleAge - 1)),
            retainedCheckpoint = checkpoint(now - staleAge - 1),
            nowMs = now,
            staleAgeMs = staleAge,
        )
        assertFalse(report.reviewRequired)
        assertTrue(report.reasons.contains(Reason.PENDING_WORK))
        assertTrue(report.reasons.contains(Reason.STALE_CHECKPOINT))
    }

    @Test fun resumeWithPendingWork() {
        val report = HandoffResumeReview.evaluate(
            paused = true,
            pending = listOf(PendingTask(lineageA, now - 60_000L)),
            retainedCheckpoint = checkpoint(now - 60_000L),
            nowMs = now,
            staleAgeMs = staleAge,
        )
        assertTrue(report.reviewRequired)
        assertEquals(setOf(Reason.PENDING_WORK), report.reasons)
        assertEquals(1, report.pendingCount)
        assertEquals(1, report.validPendingCount)
        assertEquals(0, report.stalePendingCount)
    }

    @Test fun freshCheckpointDoesNotTriggerStaleReason() {
        val report = HandoffResumeReview.evaluate(
            paused = true,
            pending = emptyList(),
            retainedCheckpoint = checkpoint(now - staleAge + 1),
            nowMs = now,
            staleAgeMs = staleAge,
        )
        assertFalse(report.reviewRequired)
        assertFalse(report.reasons.contains(Reason.STALE_CHECKPOINT))
    }

    @Test fun staleCheckpointRequiresReview() {
        val report = HandoffResumeReview.evaluate(
            paused = true,
            pending = emptyList(),
            retainedCheckpoint = checkpoint(now - staleAge),
            nowMs = now,
            staleAgeMs = staleAge,
        )
        assertTrue(report.reviewRequired)
        assertEquals(setOf(Reason.STALE_CHECKPOINT), report.reasons)
    }

    @Test fun clockRollbackFailsClosed() {
        val report = HandoffResumeReview.evaluate(
            paused = true,
            pending = listOf(PendingTask(lineageA, now)),
            retainedCheckpoint = checkpoint(now),
            nowMs = now - 1,
            staleAgeMs = staleAge,
        )
        assertTrue(report.reviewRequired)
        assertTrue(report.reasons.contains(Reason.CLOCK_UNCERTAIN))
        assertFalse(report.reasons.contains(Reason.PENDING_WORK))
    }

    @Test fun invalidRevisionIdsAreReportedAndDoNotCountAsPendingWork() {
        val report = HandoffResumeReview.evaluate(
            paused = true,
            pending = listOf(
                PendingTask("not-a-lineage", now - 60_000L),
                PendingTask("profile:bad:abc", now - 60_000L),
            ),
            retainedCheckpoint = checkpoint(now - 60_000L),
            nowMs = now,
            staleAgeMs = staleAge,
        )
        assertTrue(report.reviewRequired)
        assertTrue(report.reasons.contains(Reason.INVALID_PENDING_REVISION))
        assertFalse(report.reasons.contains(Reason.PENDING_WORK))
        assertEquals(2, report.pendingCount)
        assertEquals(0, report.validPendingCount)
        assertEquals(2, report.invalidPendingCount)
    }

    @Test fun missingCheckpointWithPendingWorkRequiresReview() {
        val report = HandoffResumeReview.evaluate(
            paused = true,
            pending = listOf(PendingTask(lineageA, now - 60_000L)),
            retainedCheckpoint = null,
            nowMs = now,
            staleAgeMs = staleAge,
        )
        assertTrue(report.reviewRequired)
        assertTrue(report.reasons.contains(Reason.PENDING_WORK))
        assertTrue(report.reasons.contains(Reason.NO_RETAINED_CHECKPOINT))
    }

    @Test fun missingCheckpointWithNoPendingWorkDoesNotRequireReview() {
        val report = HandoffResumeReview.evaluate(
            paused = true,
            pending = emptyList(),
            retainedCheckpoint = null,
            nowMs = now,
            staleAgeMs = staleAge,
        )
        // Nothing to review/resume: no pending work and no checkpoint.
        assertFalse(report.reviewRequired)
        assertTrue(report.reasons.isEmpty())
    }

    @Test fun unknownAgePendingTaskFailsClosed() {
        val report = HandoffResumeReview.evaluate(
            paused = true,
            pending = listOf(PendingTask(lineageA, -1L)),
            retainedCheckpoint = checkpoint(now - 60_000L),
            nowMs = now,
            staleAgeMs = staleAge,
        )
        assertTrue(report.reviewRequired)
        assertTrue(report.reasons.contains(Reason.UNKNOWN_AGE))
        assertEquals(1, report.unknownAgePendingCount)
    }

    @Test fun stalePendingTaskIsCounted() {
        val report = HandoffResumeReview.evaluate(
            paused = true,
            pending = listOf(
                PendingTask(lineageA, now - staleAge),
                PendingTask(lineageB, now - 1_000L),
            ),
            retainedCheckpoint = checkpoint(now - 60_000L),
            nowMs = now,
            staleAgeMs = staleAge,
        )
        assertTrue(report.reviewRequired)
        assertTrue(report.reasons.contains(Reason.PENDING_WORK))
        assertEquals(2, report.validPendingCount)
        assertEquals(1, report.stalePendingCount)
    }

    @Test fun doesNotMutateCheckpointOrPendingList() {
        val originalFields = linkedMapOf(Field.GOAL to "Goal", Field.NEXT to "Next")
        val cp = ProviderFailoverCheckpoint.create(lineageA, now - staleAge, originalFields)
        val pending = mutableListOf(PendingTask(lineageA, now - staleAge))
        val snapshot = pending.toList()
        val before = cp.preview()

        HandoffResumeReview.evaluate(true, pending, cp, now, staleAge)

        assertEquals(snapshot, pending)
        assertEquals(before, cp.preview())
        assertEquals(lineageA, cp.taskId)
        assertEquals(now - staleAge, cp.savedAtMs)
    }

    @Test fun negativeNowFailsClosedForCheckpointAge() {
        val report = HandoffResumeReview.evaluate(
            paused = true,
            pending = emptyList(),
            retainedCheckpoint = checkpoint(0L),
            nowMs = -1L,
            staleAgeMs = staleAge,
        )
        assertTrue(report.reviewRequired)
        assertTrue(report.reasons.contains(Reason.CLOCK_UNCERTAIN))
    }

    @Test fun futureCheckpointTimestampFailsClosed() {
        val report = HandoffResumeReview.evaluate(
            paused = true,
            pending = emptyList(),
            retainedCheckpoint = checkpoint(now + 1),
            nowMs = now,
            staleAgeMs = staleAge,
        )
        assertTrue(report.reviewRequired)
        assertTrue(report.reasons.contains(Reason.CLOCK_UNCERTAIN))
    }
}
