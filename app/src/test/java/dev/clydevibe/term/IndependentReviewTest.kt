package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class IndependentReviewTest {
    @Test fun requiresDistinctProvidersAndBoundEvidence() {
        val record = IndependentReview.Record(SessionKind.CODEX, SessionKind.CLAUDE, "a".repeat(64),
            IndependentReview.Verdict.CONCERNS, "Check boundary", "Author missed boundary", 200)
        assertTrue(IndependentReview.valid(record))
        assertEquals(record, IndependentReview.decode(IndependentReview.encode(record)))
        assertFalse(IndependentReview.valid(record.copy(reviewer = SessionKind.CODEX)))
        val task = TaskInbox.create("Review change", TaskInbox.Priority.NORMAL, 100)!!
        assertNull(TaskInbox.addIndependentReview(task, record))
    }
}
