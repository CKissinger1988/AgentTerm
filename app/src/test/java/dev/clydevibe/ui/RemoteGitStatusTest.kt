package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteGitStatusTest {
    @Test fun acceptsOnlySuccessfulUniqueBoundedCounts() {
        val line = "CLYDEVIBE_GIT_STATUS_V1 1 2 3 4"
        assertEquals(RemoteGitStatus.Summary(1, 2, 3, 4), RemoteGitStatus.parse(line, 0, null, false))
        assertNull(RemoteGitStatus.parse("$line\n$line", 0, null, false))
        assertNull(RemoteGitStatus.parse(line, 255, null, false))
        assertNull(RemoteGitStatus.parse(line, 0, null, true))
        assertNull(RemoteGitStatus.parse("CLYDEVIBE_GIT_STATUS_V1 -1 0 0 0", 0, null, false))
        assertNull(RemoteGitStatus.parse("CLYDEVIBE_GIT_STATUS_V1 999999999 0 0 0", 0, null, false))
    }

    @Test fun usesTrustedReadOnlyStatusCommand() {
        val command = RemoteGitStatus.remoteCommand(RemoteSshProfile("example.org", "dev", remotePath = "/tmp/a'b"))
        assertTrue(command.contains("StrictHostKeyChecking=yes"))
        assertTrue(command.contains("BatchMode=yes"))
        assertTrue(command.contains("GIT_OPTIONAL_LOCKS=0"))
        assertTrue(command.contains("--porcelain=v1"))
    }
}
