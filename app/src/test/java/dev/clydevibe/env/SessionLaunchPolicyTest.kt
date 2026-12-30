package dev.clydevibe.env

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.spec.SecretKeySpec

class SessionLaunchPolicyTest {
    private val secret = ByteArray(32) { (it * 7 + 11).toByte() }
    private val signingKey = SecretKeySpec(secret, "HmacSHA256")
    private val now = 1_800_000_000_000L

    @Test fun preservesExistingWorkingDirectoryExtra() {
        assertTrue(SessionLaunchPolicy.WORKING_DIRECTORY_EXTRA == "dev.clydevibe.ide.WORKING_DIRECTORY")
    }

    @Test fun acceptsFreshAuthenticatedInternalLaunch() {
        val token = SessionLaunchPolicy.issue(signingKey, "OPENCODE", "/root/projects/app", now)
        assertTrue(SessionLaunchPolicy.accepts(secret, "OPENCODE", "/root/projects/app", now, token, now + 1_000))
    }

    @Test fun rejectsTamperedFieldsAndWrongSecret() {
        val token = SessionLaunchPolicy.issue(signingKey, "OPENCODE", "/root/projects/app", now)
        assertFalse(SessionLaunchPolicy.accepts(secret, "SHELL", "/root/projects/app", now, token, now + 1_000))
        assertFalse(SessionLaunchPolicy.accepts(secret, "OPENCODE", "/root/other", now, token, now + 1_000))
        assertFalse(SessionLaunchPolicy.accepts(ByteArray(32), "OPENCODE", "/root/projects/app", now, token, now + 1_000))
    }

    @Test fun rejectsExpiredFutureMalformedAndBadDirectoryLaunches() {
        val token = SessionLaunchPolicy.issue(signingKey, "CODEX", "/root", now)
        assertFalse(SessionLaunchPolicy.accepts(secret, "CODEX", "/root", now, token, now + 300_001))
        assertFalse(SessionLaunchPolicy.accepts(secret, "CODEX", "/root", now, token, now - 1))
        assertFalse(SessionLaunchPolicy.accepts(secret, "CODEX", "/root", now, "not-a-token", now))
        assertFalse(SessionLaunchPolicy.accepts(secret, "UNKNOWN", "/root", now, token, now))
        assertFalse(SessionLaunchPolicy.accepts(secret, "CODEX", "/root/../etc", now, token, now))
        assertFalse(SessionLaunchPolicy.accepts(secret, "CODEX", "/root/bi\u202Edir", now, token, now))
        assertFalse(SessionLaunchPolicy.accepts(secret, "CODEX", "/root", now, "x".repeat(100_000), now))
    }

    @Test fun notificationTokensStayValidAndAreNarrowlyScoped() {
        val purpose = SessionLaunchPolicy.Purpose.NOTIFICATION
        val token = SessionLaunchPolicy.issue(signingKey, "OPENCODE", "/root", now, purpose)
        assertTrue(SessionLaunchPolicy.accepts(secret, "OPENCODE", "/root", now, token,
            now + 365L * 24 * 60 * 60 * 1000, purpose))
        assertFalse(SessionLaunchPolicy.accepts(secret, "CODEX", "/root", now, token, now, purpose))
        assertFalse(SessionLaunchPolicy.accepts(secret, "SHELL", "/root/projects", now, token, now, purpose))
        assertFalse(SessionLaunchPolicy.accepts(secret, "OPENCODE", "/root", now, token, now,
            SessionLaunchPolicy.Purpose.INTERNAL))
    }
}
