package dev.clydevibe.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalBookmarkRulesTest {
    private fun bookmark(line: Int = 5, session: Long = 100L, label: String = "Build failure") =
        TerminalBookmark("bookmark-id", label, line, 5L, 200L, session)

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
        assertTrue(TerminalBookmarkRules.belongsToSession(bookmark(session = 100L), 100L))
        assertFalse(TerminalBookmarkRules.belongsToSession(bookmark(session = 100L), 101L))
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
