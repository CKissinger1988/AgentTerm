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
        assertTrue(command.contains("O'\\''Reilly"))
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
}
