package dev.clydevibe.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSshProfileTest {
    @Test fun buildsInteractiveSshCommandWithoutEmbeddingSecrets() {
        val profile = RemoteSshProfile(
            host = "dev.example.com",
            username = "builder",
            port = 2222,
            remotePath = "/srv/dev/O'Reilly project",
        )
        assertTrue(profile.validationError().orEmpty().isEmpty())
        val command = profile.command()
        assertTrue(command.startsWith("exec ssh -tt -p 2222"))
        assertTrue(command.contains("-o StrictHostKeyChecking=ask"))
        assertTrue(command.contains("builder@dev.example.com"))
        val remotePathArgument = profile.shellQuote("/srv/dev/O'Reilly project")
        val nestedRemoteCommand = "cd -- " + remotePathArgument + " && exec bash -l"
        assertTrue(command.contains(profile.shellQuote(nestedRemoteCommand)))
        assertTrue(command.contains("exec bash -l"))
        assertFalse(command.contains("password"))
        assertFalse(command.contains("private-key"))
    }

    @Test fun acceptsBracketedIpv6AndDefaultPort() {
        val profile = RemoteSshProfile("[2001:db8::1]", "dev")
        assertTrue(profile.validationError().orEmpty().isEmpty())
        assertTrue(profile.command().contains("dev@[2001:db8::1]"))
        assertTrue(profile.command().contains("-p 22"))
    }

    @Test fun buildsInteractiveRemoteTaskAndReportsExitStatus() {
        val profile = RemoteSshProfile("dev.example.com", "builder", 2222, "/srv/remote project")
        val command = profile.taskCommand("npm test && npm run build")
        assertTrue(command.contains("-tt -p 2222"))
        assertTrue(command.contains("-o StrictHostKeyChecking=ask"))
        assertTrue(command.contains("bash -lc"))
        assertTrue(command.contains("npm test && npm run build"))
        assertTrue(command.contains("ClydeVibe remote task exit"))
        assertTrue(command.contains("exec bash -l"))
    }

    @Test fun rejectsEmptyMultilineAndOversizedRemoteTasks() {
        val profile = RemoteSshProfile("dev.example.com", "builder")
        assertTrue(runCatching { profile.taskCommand("") }.isFailure)
        assertTrue(runCatching { profile.taskCommand("npm test\nrm -rf /") }.isFailure)
        assertTrue(runCatching { profile.taskCommand("x".repeat(4097)) }.isFailure)
    }

    @Test fun buildsDryRunPushAndPullWithoutDeletingOrCopyingSecrets() {
        val profile = RemoteSshProfile("dev.example.com", "builder", 2222, "/srv/remote project")
        val push = profile.rsyncCommand("/root/projects/My App", RemoteSyncDirection.PUSH, dryRun = true)
        assertTrue(push.contains("--dry-run"))
        assertTrue(push.contains("--exclude='.env'"))
        assertTrue(push.contains("--exclude='*.pem'"))
        assertFalse(push.contains("--delete"))
        assertTrue(push.indexOf("'/root/projects/My App/'") < push.indexOf("builder@dev.example.com:"))

        val pull = profile.rsyncCommand("/root/projects/My App", RemoteSyncDirection.PULL, dryRun = false)
        assertFalse(pull.contains("--dry-run"))
        assertTrue(pull.indexOf("builder@dev.example.com:") < pull.indexOf("'/root/projects/My App/'"))
        assertFalse(pull.contains("--delete"))
    }

    @Test fun remoteSyncApplyRequiresTheExactSuccessfulRecentPreviewSession() {
        assertTrue(RemoteSyncPreviewGate.canApply("push-a", "push-a", 7, 7, 100L, 100L, false, 0, 200L))
        assertFalse(RemoteSyncPreviewGate.canApply("push-a", "push-b", 7, 7, 100L, 100L, false, 0, 200L))
        assertFalse(RemoteSyncPreviewGate.canApply("push-a", "push-a", 7, 8, 100L, 100L, false, 0, 200L))
        assertFalse(RemoteSyncPreviewGate.canApply("push-a", "push-a", 7, 7, 100L, 101L, false, 0, 200L))
        assertFalse(RemoteSyncPreviewGate.canApply("push-a", "push-a", 7, 7, 100L, 100L, true, null, 200L))
        assertFalse(RemoteSyncPreviewGate.canApply("push-a", "push-a", 7, 7, 100L, 100L, false, 23, 200L))
        assertFalse(RemoteSyncPreviewGate.canApply(null, "push-a", null, 7, null, 100L, false, 0, 200L))
        assertFalse(RemoteSyncPreviewGate.canApply("push-a", "push-a", 7, 7, 100L, 100L, false, 0, 300_101L))
        assertFalse(RemoteSyncPreviewGate.canApply("push-a", "push-a", 7, 7, 0L, 0L, false, 0, 200L))
        assertFalse(RemoteSyncPreviewGate.canApply("push-a", "push-a", 7, 7, 300L, 300L, false, 0, 200L))
    }

    @Test fun rejectsLocalProjectPathTraversalInSyncCommands() {
        val profile = RemoteSshProfile("dev.example.com", "builder")
        val rejected = runCatching {
            profile.rsyncCommand("/root/projects/../private", RemoteSyncDirection.PUSH, dryRun = true)
        }.isFailure
        assertTrue(rejected)
    }

    @Test fun rejectsHostAndUsernameShellInjection() {
        assertFalse(RemoteSshProfile("host;touch /tmp/pwned", "dev").validationError().isNullOrEmpty())
        assertFalse(RemoteSshProfile("dev.example.com", "dev;id").validationError().isNullOrEmpty())
        assertFalse(RemoteSshProfile("-oProxyCommand=sh", "dev").validationError().isNullOrEmpty())
        assertFalse(RemoteSshProfile("dev..example.com", "dev").validationError().isNullOrEmpty())
    }

    @Test fun rejectsInvalidPortsAndRemotePathTraversal() {
        assertFalse(RemoteSshProfile("dev.example.com", "dev", 0).validationError().isNullOrEmpty())
        assertFalse(RemoteSshProfile("dev.example.com", "dev", 65536).validationError().isNullOrEmpty())
        assertFalse(RemoteSshProfile("dev.example.com", "dev", remotePath = "relative/path").validationError().isNullOrEmpty())
        assertFalse(RemoteSshProfile("dev.example.com", "dev", remotePath = "/srv/../etc").validationError().isNullOrEmpty())
        assertFalse(RemoteSshProfile("dev.example.com", "dev", remotePath = "/srv/secret\ncommand").validationError().isNullOrEmpty())
    }

    @Test fun reconnectMatchesExactSavedProfileOnly() {
        val original = RemoteSshProfile("build.example", "dev", 2222, "/srv/z")
        val binding = RemoteTaskRecipePolicy.profileBinding(original)
        val others = listOf(original.copy(remotePath = "/srv/a"), original.copy(port = 22),
            original.copy(username = "other"), original.copy(host = "other.example"))
        val saved = others + original + original + original.copy(host = "bad host")
        val choices = RemoteReconnectPicker.choices(saved, binding)
        assertTrue(choices.size == 5 && choices.first().profile == original)
        assertTrue(choices.single { it.original }.profile == original)
        assertFalse(RemoteReconnectPicker.choices(others, binding).any { it.original })
        assertFalse(RemoteReconnectPicker.choices(saved, null).any { it.original })
    }
}
