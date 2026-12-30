package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class SnapshotRestorePreviewTest {
    @Test fun acceptsOnlyFinalDigestMarker() {
        val hash = "a".repeat(64)
        assertEquals(hash, SnapshotRestorePreview.reviewedHash("Entries: 5\nClydevibe-SHA256: $hash\n"))
        assertNull(SnapshotRestorePreview.reviewedHash(hash))
        assertNull(SnapshotRestorePreview.reviewedHash("Clydevibe-SHA256: $hash\nother"))
        assertNull(SnapshotRestorePreview.reviewedHash("Clydevibe-SHA256: invalid"))
    }

    @Test fun previewDoesNotExtractAndLimitsDisplayedEntries() {
        val cmd = SnapshotRestorePreview.previewCommand("/root/path with 'quote'.tar.gz")
        assertTrue(cmd.contains("--list"))
        assertFalse(cmd.contains("--extract"))
        assertTrue(cmd.contains("NR<=100"))
        assertTrue(cmd.contains("pipefail"))
        assertTrue(cmd.contains("sha256sum"))
        assertTrue(cmd.contains("path with "))
    }

    @Test fun restoreChecksHashBeforeCreatingSeparateDestination() {
        val hash = "b".repeat(64)
        val cmd = SnapshotRestorePreview.restoreCommand("/root/copy.tar.gz", "/root/restored", hash)
        assertTrue(cmd.indexOf(hash) < cmd.indexOf("mkdir --"))
        assertTrue(cmd.indexOf("mkdir --") < cmd.indexOf("--extract"))
        assertTrue(cmd.contains("--no-same-owner"))
        assertFalse(cmd.contains("mkdir -p"))
        assertTrue(runCatching { SnapshotRestorePreview.restoreCommand("archive", "target", "invalid") }.isFailure)
    }
}
