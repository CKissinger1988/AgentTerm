package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class TaskReadinessTest {
    private val destination = TaskReadiness.Destination(1, SessionKind.CODEX, "Work", "/root/project", 42, 100, 12, null, null)
    @Test fun readinessExpiresAndBindsExactDestination() {
        val report = TaskReadiness.Report(200, destination, null, null, null, null)
        assertTrue(TaskReadiness.current(report, destination, 200))
        assertTrue(TaskReadiness.current(report, destination, 200 + TaskReadiness.MAX_AGE_MS))
        assertFalse(TaskReadiness.current(report, destination, 201 + TaskReadiness.MAX_AGE_MS))
        assertFalse(TaskReadiness.current(report, destination, 199))
        assertFalse(TaskReadiness.current(report, destination.copy(directory = "/root/other"), 201))
        assertFalse(TaskReadiness.current(report, destination.copy(startTicks = 13), 201))
        assertFalse(TaskReadiness.current(report, destination.copy(remoteReview = true), 201))
        assertTrue(TaskReadiness.describe(report).contains("sign-in"))
        assertTrue(TaskReadiness.describe(report).contains("unknown"))
    }

    @Test fun dirtyGitAndProviderLimitsAreAdvisoryRemoteNeverClaimed() {
        val git = HandoffGitSnapshot("a".repeat(64), "b".repeat(40), 2, "c".repeat(64), "d".repeat(64), "e".repeat(64))
        val provider = ProviderLocalStatus.Entry(SessionKind.CODEX, true, "1.0.0", ProviderLocalStatus.Architecture.LAUNCHER)
        val report = TaskReadiness.Report(200, destination, git, 1024L * 1024, true, provider)
        assertTrue(TaskReadiness.describe(report).contains("2 changed path"))
        assertTrue(TaskReadiness.describe(report).contains("native payload unverified"))
        val remote = TaskReadiness.describe(report.copy(destination = destination.copy(remoteReview = true)))
        assertTrue(remote.contains("Remote Git state unknown"))
        assertFalse(remote.contains("2 changed path"))
        assertFalse(remote.contains("1.0.0"))
    }
    @Test fun configuredToolsDistinguishMissingAndUnknownAndNeverAttestRemote() {
        val report = TaskReadiness.Report(200, destination, null, null, null, null,
            setOf("git", "node", "go"), mapOf("git" to true, "node" to false))
        val local = TaskReadiness.describe(report)
        assertTrue(local.contains("git: Found"))
        assertTrue(local.contains("node: Missing"))
        assertTrue(local.contains("go: Unknown"))
        assertFalse(local.contains("java:"))
        assertTrue(local.contains("active CLI PATH may differ"))
        val remote = TaskReadiness.describe(report.copy(destination = destination.copy(remoteReview = true)))
        assertTrue(remote.contains("remote state unknown"))
        assertFalse(remote.contains("git: Found"))
    }
}
