package dev.clydevibe.term

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionRecoveryPolicyTest {
    @Test fun remoteLaunchMetadataNeverAuthorizesReplay() {
        assertTrue(SessionRecoveryPolicy.needsRemoteReconnect(true, "Default", "Renamed"))
        assertTrue(SessionRecoveryPolicy.needsRemoteReconnect(false, "Remote", "SSH user@host"))
        assertTrue(SessionRecoveryPolicy.needsRemoteReconnect(false, "Remote", "Sync preview · push · host"))
        assertFalse(SessionRecoveryPolicy.needsRemoteReconnect(false, "Remote", "Local shell"))
        assertFalse(SessionRecoveryPolicy.needsRemoteReconnect(false, "Default", "SSH notes"))
    }

    @Test fun reconnectProjectIsExplicitAndMustExistInsideRootfs() {
        val root = java.nio.file.Files.createTempDirectory("remote-recovery-root").toFile()
        try {
            java.io.File(root, "root/project").mkdirs()
            org.junit.Assert.assertEquals("/root/project", SessionRecoveryPolicy.remoteProject(root, "/root/project"))
            org.junit.Assert.assertNull(SessionRecoveryPolicy.remoteProject(root, null))
            org.junit.Assert.assertNull(SessionRecoveryPolicy.remoteProject(root, "root/project"))
            org.junit.Assert.assertNull(SessionRecoveryPolicy.remoteProject(root, "/root/missing"))
            org.junit.Assert.assertNull(SessionRecoveryPolicy.remoteProject(root, "/root/../root/project"))
        } finally { root.deleteRecursively() }
    }

    @Test fun retainsUnexpectedEarlyFailureOnly() {
        assertTrue(SessionRecoveryPolicy.retainFailedLaunch(true, false, 1, 500))
        assertTrue(SessionRecoveryPolicy.retainFailedLaunch(true, false, 1, 10_000))
        assertFalse(SessionRecoveryPolicy.retainFailedLaunch(true, true, 1, 500))
        assertFalse(SessionRecoveryPolicy.retainFailedLaunch(false, false, 1, 500))
        assertFalse(SessionRecoveryPolicy.retainFailedLaunch(true, false, 0, 500))
        assertFalse(SessionRecoveryPolicy.retainFailedLaunch(true, false, 1, 10_001))
        assertFalse(SessionRecoveryPolicy.retainFailedLaunch(true, false, 1, -1))
    }
}
