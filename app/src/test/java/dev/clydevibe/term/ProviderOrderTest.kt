package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class ProviderOrderTest {
    private val providers = SessionKind.menuOrder.filter { it != SessionKind.SHELL }

    @Test
    fun defaultsFollowMenuOrderAndExcludeShell() {
        assertEquals(providers, ProviderOrder.defaults)
    }

    @Test
    fun encodeAndDecodePreserveEnabledOrder() {
        val enabled = listOf(SessionKind.GROK, SessionKind.OPENCODE, SessionKind.FREEBUFF)

        assertEquals(enabled, ProviderOrder.decode(ProviderOrder.encode(enabled)))
    }

    @Test
    fun nullUsesDefaultsAndEmptyStringDisablesAll() {
        assertEquals(providers, ProviderOrder.decode(null))
        assertEquals(emptyList<SessionKind>(), ProviderOrder.decode(""))
    }

    @Test
    fun malformedListsFailClosed() {
        listOf(
            "GROK,GROK",
            "GROK,UNKNOWN",
            "GROK,SHELL",
            "UNKNOWN",
        ).forEach { value ->
            assertEquals("value=$value", emptyList<SessionKind>(), ProviderOrder.decode(value))
        }
    }

    @Test
    fun targetsRotateAfterCurrentAndExcludeCurrent() {
        assertEquals(
            listOf(SessionKind.CLAUDE, SessionKind.GROK, SessionKind.FREEBUFF, SessionKind.OPENCODE),
            ProviderOrder.targets(providers, SessionKind.CODEX),
        )
    }

    @Test
    fun targetsKeepOrderWhenCurrentIsAbsent() {
        val enabled = listOf(SessionKind.GROK, SessionKind.FREEBUFF)

        assertEquals(enabled, ProviderOrder.targets(enabled, SessionKind.CLAUDE))
    }

    @Test
    fun shellHasNoProviderTargets() {
        assertEquals(emptyList<SessionKind>(), ProviderOrder.targets(providers, SessionKind.SHELL))
    }

    @Test fun invalidOrdersAndSelfHandoffsAreRejected() {
        for (invalid in listOf(listOf(SessionKind.SHELL), listOf(SessionKind.GROK, SessionKind.GROK))) {
            assertTrue(runCatching { ProviderOrder.encode(invalid) }.isFailure)
            assertTrue(ProviderOrder.targets(invalid, SessionKind.CODEX).isEmpty())
        }
        assertTrue(ProviderOrder.targets(listOf(SessionKind.GROK), SessionKind.GROK).isEmpty())
        assertTrue(ProviderOrder.decode(ProviderOrder.encode(emptyList())).isEmpty())
    }
}
