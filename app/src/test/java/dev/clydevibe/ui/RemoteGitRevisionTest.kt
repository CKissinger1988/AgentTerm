package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteGitRevisionTest {
    private val a = "a".repeat(40)
    private val b = "b".repeat(64)

    @Test fun comparesOnlyVerifiedCommitIds() {
        assertEquals(RemoteGitRevision.Comparison.SAME, RemoteGitRevision.compare(a, a))
        assertEquals(RemoteGitRevision.Comparison.DIFFERENT, RemoteGitRevision.compare(a, b))
        assertEquals(RemoteGitRevision.Comparison.UNKNOWN, RemoteGitRevision.compare(a, null))
        assertEquals(a, RemoteGitRevision.localHead("$a\n", 0, null, false))
        assertNull(RemoteGitRevision.localHead("$a\nwarning", 0, null, false))
    }

    @Test fun rejectsMissingDuplicateFailedAndOversizedRemoteEvidence() {
        val marker = "CLYDEVIBE_GIT_HEAD_V1 $a"
        assertEquals(a, RemoteGitRevision.remoteHead("banner\n$marker\n", 0, null, false))
        assertNull(RemoteGitRevision.remoteHead("$marker\n$marker", 0, null, false))
        assertNull(RemoteGitRevision.remoteHead(marker, 255, null, false))
        assertNull(RemoteGitRevision.remoteHead(marker, 0, null, true))
        assertNull(RemoteGitRevision.remoteHead("CLYDEVIBE_GIT_HEAD_V1 bad", 0, null, false))
    }

    @Test fun requiresTrustedNoninteractiveSsh() {
        val command = RemoteGitRevision.remoteCommand(RemoteSshProfile("example.org", "dev", remotePath = "/tmp/a'b"))
        assertTrue(command.contains("BatchMode=yes"))
        assertTrue(command.contains("StrictHostKeyChecking=yes"))
        assertTrue(command.contains("rev-parse --verify HEAD"))
    }
}
