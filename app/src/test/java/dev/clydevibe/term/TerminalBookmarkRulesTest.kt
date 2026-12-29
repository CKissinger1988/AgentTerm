package dev.clydevibe.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalBookmarkRulesTest {
    private fun bookmark(line: Int = 5, session: Long = 100L, label: String = "Build failure") =
        TerminalBookmark("bookmark-id", label, line, 200L, session)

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

    @Test fun clampsReferencesToAvailableScrollback() {
        assertEquals(5, TerminalBookmarkRules.clampLine(bookmark(line = 5), 20))
        assertEquals(9, TerminalBookmarkRules.clampLine(bookmark(line = 50), 10))
        assertNull(TerminalBookmarkRules.clampLine(bookmark(line = 0), 0))
        assertNull(TerminalBookmarkRules.clampLine(bookmark(line = -1), 10))
    }
}
