package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TerminalTranscriptSnapshotTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun privateSnapshotRestoresByNameAndRejectsUnrelatedPaths() {
        val cache = temporary.root
        val text = "Terminal output • test"
        val snapshot = TerminalTranscriptSnapshot.create(cache, text)
        assertEquals(text, TerminalTranscriptSnapshot.resolve(cache, snapshot.name)?.readText())
        assertNull(TerminalTranscriptSnapshot.resolve(cache, "../${snapshot.name}"))
        val unrelated = File(cache, "unrelated.txt").apply { writeText("keep") }
        assertNull(TerminalTranscriptSnapshot.resolve(cache, unrelated.name))
        assertTrue(snapshot.delete())
        assertNull(TerminalTranscriptSnapshot.resolve(cache, snapshot.name))
    }

    @Test fun boundedExportKeepsNewestText() {
        val recent = "recent-output-marker"
        val oldest = "oldest-output-marker"
        val text = oldest + "n".repeat(1_000_050) + recent
        val exported = TerminalTranscriptSnapshot.boundedExport(text)
        assertEquals(1_000_000, exported.length)
        assertTrue(exported.endsWith(recent))
        assertFalse(exported.contains(oldest))
        assertEquals("token=abc123\nvisible", TerminalTranscriptSnapshot.boundedExport("token=abc123\nvisible"))
    }

    @Test fun pruningKeepsPendingSnapshotAndUnrelatedFiles() {
        val cache = temporary.root
        val keep = TerminalTranscriptSnapshot.create(cache, "keep")
        val stale = TerminalTranscriptSnapshot.create(cache, "old")
        val unrelated = File(cache, "unrelated.txt").apply { writeText("keep") }
        val now = System.currentTimeMillis()
        val old = now - 48L * 60 * 60 * 1000
        assertTrue(keep.setLastModified(old))
        assertTrue(stale.setLastModified(old))
        assertTrue(unrelated.setLastModified(old))
        TerminalTranscriptSnapshot.prune(cache, keep.name, now)
        assertTrue(keep.exists())
        assertFalse(stale.exists())
        assertTrue(unrelated.exists())
    }
}
