package dev.clydevibe.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalBookmarkRulesTest {
    private fun bookmark(session: Long = 100L) =
        TerminalBookmark("bookmark-id", "Build failure", 5, 5L, 200L, session)

    @Test fun trimsAndBoundsLabels() {
        assertEquals("Build failure", TerminalBookmarkRules.normalizeLabel("  Build failure  "))
        assertEquals(80, TerminalBookmarkRules.normalizeLabel("x".repeat(120))?.length)
        assertNull(TerminalBookmarkRules.normalizeLabel("   "))
    }

    @Test fun rejectsControlCharactersInLabels() {
        assertNull(TerminalBookmarkRules.normalizeLabel("bad\nlabel"))
        assertNull(TerminalBookmarkRules.normalizeLabel("bad\u007flabel"))
    }

    @Test fun bookmarkNavigationRequiresOriginalSessionIdentity() {
        assertTrue(TerminalBookmarkRules.belongsToSession(bookmark(), 100L))
        assertFalse(TerminalBookmarkRules.belongsToSession(bookmark(), 101L))
        assertFalse(TerminalBookmarkRules.belongsToSession(bookmark(session = 0L), 0L))
    }

    @Test fun resolvesOnlyLineSerialsStillRetainedInTheRingBuffer() {
        assertEquals(5, TerminalBookmarkRules.currentLineIndex(5L, 10L, 10, 20))
        assertEquals(9, TerminalBookmarkRules.currentLineIndex(19L, 20L, 10, 20))
        assertNull(TerminalBookmarkRules.currentLineIndex(4L, 20L, 10, 20))
        assertNull(TerminalBookmarkRules.currentLineIndex(100L, 20L, 10, 20))
        assertNull(TerminalBookmarkRules.currentLineIndex(1L, 0L, 0, 0))
    }
}
