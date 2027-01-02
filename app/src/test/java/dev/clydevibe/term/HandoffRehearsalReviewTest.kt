package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class HandoffRehearsalReviewTest {
    private val id = "profile:c34a1f36-832a-4f9e-8b3e-104f90c2710a:100"
    private val checkpoint = ProviderFailoverState.StoredCheckpoint(id, 1000, SessionKind.OPENCODE,
        mapOf(ProviderFailoverCheckpoint.Field.GOAL to "Review build",
            ProviderFailoverCheckpoint.Field.NEXT to "Inspect tests"))
    private val enabled = listOf(SessionKind.OPENCODE, SessionKind.CODEX)

    @Test fun bindsOnlyRetainedMetadataAndExplicitCorrections() {
        val bound = HandoffRehearsalReview.create(checkpoint, SessionKind.CODEX,
            setOf(ProviderFailoverCheckpoint.Field.NEXT), 2000)!!
        assertFalse(bound.draft.contextSummary.contains("Review build"))
        assertTrue(bound.draft.contextSummary.contains("NEXT"))
        assertEquals(bound, HandoffRehearsalReview.decode(HandoffRehearsalReview.encode(bound)))
        assertTrue(HandoffRehearsalReview.current(bound, checkpoint, enabled, 2001))
        assertFalse(HandoffRehearsalReview.current(bound,
            checkpoint.copy(fields = checkpoint.fields + (ProviderFailoverCheckpoint.Field.NEXT to "Changed")), enabled, 2001))
        assertFalse(HandoffRehearsalReview.current(bound, checkpoint, listOf(SessionKind.OPENCODE), 2001))
        assertFalse(HandoffRehearsalReview.current(bound, checkpoint, enabled, bound.draft.expiresAtMs))
        assertFalse(HandoffRehearsalReview.current(bound, checkpoint, enabled, 1999))
        assertNull(HandoffRehearsalReview.create(checkpoint, SessionKind.OPENCODE, emptySet(), 2000))
        assertNull(HandoffRehearsalReview.create(checkpoint, SessionKind.SHELL, emptySet(), 2000))
    }

    @Test fun reviewChangesOnlyDraftStateAndRejectsMalformedStorage() {
        val bound = HandoffRehearsalReview.create(checkpoint, SessionKind.CODEX, emptySet(), 2000)!!
        val reviewed = HandoffRehearsalReview.reviewed(bound)
        assertEquals(HandoffRehearsalPolicy.DraftState.DRAFT, bound.draft.state)
        assertEquals(HandoffRehearsalPolicy.DraftState.REVIEWED, reviewed.draft.state)
        assertEquals(bound.fingerprint, reviewed.fingerprint)
        assertEquals(reviewed, HandoffRehearsalReview.decode(HandoffRehearsalReview.encode(reviewed)))
        assertNull(HandoffRehearsalReview.decode("{}"))
        assertNull(HandoffRehearsalReview.decode("x".repeat(2049)))
        assertFalse(HandoffRehearsalReview.current(bound.copy(fingerprint = "a".repeat(64)), checkpoint, enabled, 2001))
        val discarded = bound.copy(draft = bound.draft.copy(state = HandoffRehearsalPolicy.DraftState.DISCARDED))
        assertFalse(HandoffRehearsalReview.current(discarded, checkpoint, enabled, 2001))
    }
}
