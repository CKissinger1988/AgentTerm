package dev.clydevibe.env

import org.junit.Assert.*
import org.junit.Test

class SessionKindTest {
    @Test fun menusAndSavedDefaultsCoverEveryKindOnce() {
        assertEquals(SessionKind.entries.toSet(), SessionKind.menuOrder.toSet())
        assertEquals(SessionKind.entries.size, SessionKind.menuOrder.size)
        SessionKind.entries.forEach { assertEquals(it, SessionKind.fromPreference(it.name)) }
        assertEquals(SessionKind.OPENCODE, SessionKind.fromPreference("obsolete"))
    }

    @Test fun directAgentLaunchReplacesShellAndPlainShellRemainsInteractive() {
        assertNull(LaunchBuilder.loginCommand(SessionKind.SHELL, null))
        for (kind in SessionKind.entries.filter { it != SessionKind.SHELL }) {
            val command = requireNotNull(LaunchBuilder.loginCommand(kind, null))
            assertTrue(command.endsWith("exec ${kind.label}"))
            assertTrue(command.contains("setup.done"))
        }
    }

    @Test fun profileOverridesAutomaticLaunchWithoutStartingTwoAgents() {
        val profile = "cd '/root/work' && exec grok"
        val command = requireNotNull(LaunchBuilder.loginCommand(SessionKind.GROK, profile))
        assertEquals(command.indexOf("exec grok"), command.lastIndexOf("exec grok"))
        assertTrue(command.endsWith(profile))
        assertFalse(SessionKind.FREEBUFF.supportsModelFlag)
        assertFalse(SessionKind.GROK.supportsModelFlag)
    }
}
