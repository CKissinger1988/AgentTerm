package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteConnectionProbeTest {
    @Test fun parsesOnlyCompleteSuccessfulUniqueEvidence() {
        val marker = "CLYDEVIBE_SSH_PROBE_V1 1010"
        assertEquals(RemoteConnectionProbe.Evidence(true, false, true, false),
            RemoteConnectionProbe.parse("banner\n$marker\n", 0, null, false))
        assertNull(RemoteConnectionProbe.parse("$marker\n$marker", 0, null, false))
        assertNull(RemoteConnectionProbe.parse(marker, 255, null, false))
        assertNull(RemoteConnectionProbe.parse(marker, 0, "failed", false))
        assertNull(RemoteConnectionProbe.parse(marker, 0, null, true))
        assertNull(RemoteConnectionProbe.parse("CLYDEVIBE_SSH_PROBE_V1 10x0", 0, null, false))
        assertNull(RemoteConnectionProbe.parse("x".repeat(4097), 0, null, false))
    }

    @Test fun commandRequiresTrustedNoninteractiveConnectionAndQuotesPath() {
        val command = RemoteConnectionProbe.command(RemoteSshProfile("example.org", "dev", remotePath = "/tmp/a'b"))
        assertTrue(command.startsWith("exec /usr/bin/ssh "))
        assertTrue(command.contains("ClearAllForwardings=yes"))
        assertTrue(command.contains("ForwardAgent=no"))
        assertTrue(command.contains("BatchMode=yes"))
        assertTrue(command.contains("StrictHostKeyChecking=yes"))
        assertTrue(command.contains("ConnectTimeout=15"))
        assertFalse(command.contains("StrictHostKeyChecking=ask"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidProfile() {
        RemoteConnectionProbe.command(RemoteSshProfile("-oProxyCommand=x", "dev"))
    }
}
