package dev.clydevibe.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IndependentReviewTest {

    @Test fun requestReview_createsValidResult() {
        val ownershipState = OwnershipFailoverGuard.OwnershipState(
            lineageId = "lineage-1",
            ownerClaimed = true,
            claimAtMs = 1000L,
            hasCompetingClaims = false,
            ownerPausedFailover = false,
            legacyConflictUnresolved = false,
        )
        val now = 10000L
        val result = IndependentReview.requestReview(
            "rev-001",
            "Provider exit and checkpoint evidence reviewed",
            ownershipState,
            now,
        )
        assertEquals("rev-001", result.taskRevisionId)
        assertEquals(now, result.reviewRequestedAtMs)
        assertTrue(result.evidenceSummary.contains("reviewed"))
        assertTrue(result.requiresOwnerConfirmation)
    }

    @Test fun requestReview_invalidInputs_rejected() {
        try {
            IndependentReview.requestReview("", "summary", OwnershipFailoverGuard.OwnershipState(
                lineageId = "x", ownerClaimed = true, claimAtMs = 1L,
                hasCompetingClaims = false, ownerPausedFailover = false, legacyConflictUnresolved = false,
            ), 1000L)
            assertFalse(true) // should have thrown
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("taskRevisionId"))
        }
    }

    @Test fun decideFromGuard_pauseWhenBlocked() {
        val guardCheck = OwnershipFailoverGuard.check(
            OwnershipFailoverGuard.OwnershipState(
                lineageId = "lineage-1", ownerClaimed = false,
                claimAtMs = null, hasCompetingClaims = false,
                ownerPausedFailover = false, legacyConflictUnresolved = false,
            )
        )
        val decision = IndependentReview.decideFromGuard(guardCheck, null, 10000L)
        assertEquals(IndependentReview.ReviewDecision.PAUSE, decision)
    }

    @Test fun decideFromGuard_reviewWhenOwnerRequired() {
        val guardCheck = OwnershipFailoverGuard.check(
            OwnershipFailoverGuard.OwnershipState(
                lineageId = "lineage-1", ownerClaimed = true, claimAtMs = 1L,
                hasCompetingClaims = false, ownerPausedFailover = false,
                legacyConflictUnresolved = false,
            )
        )
        val decision = IndependentReview.decideFromGuard(guardCheck, null, 10000L)
        assertEquals(IndependentReview.ReviewDecision.REVIEW, decision)
    }

    @Test fun decideFromGuard_goWhenFreshEvidence() {
        val guardCheck = OwnershipFailoverGuard.check(
            OwnershipFailoverGuard.OwnershipState(
                lineageId = "lineage-1", ownerClaimed = true, claimAtMs = 1L,
                hasCompetingClaims = false, ownerPausedFailover = false,
                legacyConflictUnresolved = false,
            )
        )
        val decision = IndependentReview.decideFromGuard(guardCheck, 30_000L, 10000L) // < 60s
        assertEquals(IndependentReview.ReviewDecision.GO, decision)
    }

    @Test fun decideFromGuard_pauseWhenStaleEvidence() {
        val guardCheck = OwnershipFailoverGuard.check(
            OwnershipFailoverGuard.OwnershipState(
                lineageId = "lineage-1", ownerClaimed = true, claimAtMs = 1L,
                hasCompetingClaims = false, ownerPausedFailover = false,
                legacyConflictUnresolved = false,
            )
        )
        val decision = IndependentReview.decideFromGuard(guardCheck, 300_000L, 10000L) // > 60s
        assertEquals(IndependentReview.ReviewDecision.PAUSE, decision)
    }

    @Test fun decideFromGuard_holdWhenUnknown() {
        val guardCheck = OwnershipFailoverGuard.check(
            OwnershipFailoverGuard.OwnershipState(
                lineageId = "lineage-1", ownerClaimed = true, claimAtMs = 1L,
                hasCompetingClaims = false, ownerPausedFailover = false,
                legacyConflictUnresolved = false,
            )
        )
        val decision = IndependentReview.decideFromGuard(guardCheck, null, 10000L)
        assertEquals(IndependentReview.ReviewDecision.HOLD, decision)
    }
}