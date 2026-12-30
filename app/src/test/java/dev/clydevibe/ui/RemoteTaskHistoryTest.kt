package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class RemoteTaskHistoryTest {
    @Test fun retainsMetadataOnlyAndTransportFailureIsUnknown() {
        val profile = RemoteSshProfile("example.test", "dev", 2222, "/srv/private")
        val start = RemoteTaskHistory.begin(profile, 100)
        assertEquals(RemoteTaskHistory.Outcome.PENDING, start.outcome)
        assertEquals(RemoteTaskHistory.Outcome.SUCCESS, RemoteTaskHistory.finish(start, 200, 0, false).outcome)
        assertEquals(RemoteTaskHistory.Outcome.FAILURE, RemoteTaskHistory.finish(start, 200, 2, false).outcome)
        assertEquals(RemoteTaskHistory.Outcome.UNKNOWN, RemoteTaskHistory.finish(start, 200, 255, false).outcome)
        assertEquals(RemoteTaskHistory.Outcome.UNKNOWN, RemoteTaskHistory.finish(start, 200, 0, true).outcome)
        val stopped = RemoteTaskHistory.finish(start, 200, null, false, stopped = true)
        assertEquals(RemoteTaskHistory.Outcome.STOPPED, stopped.outcome)
        val raw = RemoteTaskHistory.encode(RemoteTaskHistory.update(listOf(start), stopped))
        assertFalse(raw.contains("example.test"))
        assertFalse(raw.contains("/srv/private"))
        assertEquals(listOf(stopped), RemoteTaskHistory.decode(raw))
    }

    @Test fun nativeCommandIsNonInteractiveAndDoesNotOpenAnIdleShell() {
        val profile = RemoteSshProfile("example.test", "dev", 2222, "/srv/my project")
        val command = profile.nativeTaskCommand("npm test")
        assertTrue(command.contains("ssh -T -p 2222"))
        assertTrue(command.contains("BatchMode=yes"))
        assertTrue(command.contains("StrictHostKeyChecking=yes"))
        assertFalse(command.contains("exec bash -l"))
        assertTrue(profile.taskCommand("npm test").contains("ssh -tt"))
        assertThrows(IllegalArgumentException::class.java) { profile.nativeTaskCommand("bad\ncommand") }
    }
}
