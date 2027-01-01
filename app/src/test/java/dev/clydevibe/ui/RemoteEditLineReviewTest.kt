package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class RemoteEditLineReviewTest {
    @Test fun showsChangedLinesAndOriginalNumbers() {
        val review = RemoteEditLineReview.compare("a\nb\nc\n", "a\nx\nc\n")
        assertEquals(1, review.removed)
        assertEquals(1, review.added)
        assertTrue(review.text.contains("2 | - | - b"))
        assertTrue(review.text.contains("- | 2 | + x"))
        assertTrue(review.text.contains("3 | 3 |   c"))
        assertFalse(review.coarse)
    }

    @Test fun newlineAndEscapesAreNotLost() {
        val review = RemoteEditLineReview.compare("a\t\r\n", "a\t\r")
        assertEquals(1, review.removed)
        assertEquals(1, review.added)
        assertTrue(review.text.contains("- a\\t\\r\n"))
        assertTrue(review.text.contains("+ a\\t\\r [no final LF]"))
        assertEquals(1, RemoteEditLineReview.compare("", "\n").added)
    }

    @Test fun boundsExpensiveComparisonsAndRenderedRows() {
        val old = (1..700).joinToString("\n") { "a$it" }
        val new = (1..700).joinToString("\n") { "b$it" }
        val review = RemoteEditLineReview.compare(old, new)
        assertTrue(review.coarse)
        assertEquals(700, review.removed)
        assertEquals(700, review.added)
        assertTrue(review.text.contains("first 500 visible rows"))
        assertFalse(review.text.contains("- a700"))
    }

    @Test fun skipsUnchangedContextButKeepsBothCoordinates() {
        val old = (1..20).joinToString("\n") { "line$it" }
        val new = old.replace("line10\n", "new\nline10\n")
        val review = RemoteEditLineReview.compare(old, new)
        assertEquals(0, review.removed)
        assertEquals(1, review.added)
        assertTrue(review.text.contains("- | 10 | + new"))
        assertTrue(review.text.contains("10 | 11 |   line10"))
        assertTrue(review.text.contains("unchanged lines"))
    }
}
