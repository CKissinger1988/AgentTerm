package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderFailoverPolicyTest {
    @Test fun classifiesQuotaSeparatelyFromOtherFailures() {
        assertEquals(ProviderFailoverPolicy.FailureClass.QUOTA,
            ProviderFailoverPolicy.classify("You have exceeded the usage limit"))
        assertEquals(ProviderFailoverPolicy.FailureClass.QUOTA,
            ProviderFailoverPolicy.classify("Insufficient quota"))
        assertEquals(ProviderFailoverPolicy.FailureClass.QUOTA,
            ProviderFailoverPolicy.classify("429 Too Many Requests: rate limit"))
        assertEquals(ProviderFailoverPolicy.FailureClass.QUOTA,
            ProviderFailoverPolicy.classify("billing limit reached for plan"))
        assertEquals(ProviderFailoverPolicy.FailureClass.QUOTA,
            ProviderFailoverPolicy.classify("Your plan limit has been exceeded"))
        assertEquals(ProviderFailoverPolicy.FailureClass.QUOTA,
            ProviderFailoverPolicy.classify("You have reached the billing limit"))
        assertEquals(ProviderFailoverPolicy.FailureClass.UNKNOWN,
            ProviderFailoverPolicy.classify("The plan limit is described in the docs"))
        assertEquals(ProviderFailoverPolicy.FailureClass.UNKNOWN,
            ProviderFailoverPolicy.classify("Billing limit options are available"))
        assertEquals(ProviderFailoverPolicy.FailureClass.AUTHENTICATION,
            ProviderFailoverPolicy.classify("Authentication required"))
        assertEquals(ProviderFailoverPolicy.FailureClass.NETWORK,
            ProviderFailoverPolicy.classify("Connection refused"))
        assertEquals(ProviderFailoverPolicy.FailureClass.TOOL,
            ProviderFailoverPolicy.classify("MCP error: tool failed"))
        assertEquals(ProviderFailoverPolicy.FailureClass.TASK,
            ProviderFailoverPolicy.classify("Build failed"))
        assertEquals(ProviderFailoverPolicy.FailureClass.UNKNOWN,
            ProviderFailoverPolicy.classify(""))
    }

    @Test fun onlyEnabledQuotaFailureTriggersAutomaticFailover() {
        assertTrue(ProviderFailoverPolicy.shouldFailOver(ProviderFailoverPolicy.FailureClass.QUOTA, true))
        assertFalse(ProviderFailoverPolicy.shouldFailOver(ProviderFailoverPolicy.FailureClass.NETWORK, true))
        assertFalse(ProviderFailoverPolicy.shouldFailOver(ProviderFailoverPolicy.FailureClass.QUOTA, false))
    }

    @Test fun picksNextEligibleProviderAndWrapsInConfiguredOrder() {
        val providers = listOf(
            ProviderFailoverPolicy.Provider(SessionKind.OPENCODE),
            ProviderFailoverPolicy.Provider(SessionKind.CODEX, cooldownUntilMs = 500L),
            ProviderFailoverPolicy.Provider(SessionKind.CLAUDE, enabled = false),
            ProviderFailoverPolicy.Provider(SessionKind.GROK),
            ProviderFailoverPolicy.Provider(SessionKind.FREEBUFF),
        )
        assertEquals(SessionKind.GROK, ProviderFailoverPolicy.next(providers, SessionKind.OPENCODE, 100L))
        assertEquals(SessionKind.FREEBUFF, ProviderFailoverPolicy.next(
            providers, SessionKind.GROK, 100L, setOf(SessionKind.OPENCODE)))
        assertEquals(SessionKind.OPENCODE, ProviderFailoverPolicy.next(providers, SessionKind.FREEBUFF, 100L))
    }

    @Test fun returnsNullWhenNoAlternativeIsAvailable() {
        val providers = listOf(
            ProviderFailoverPolicy.Provider(SessionKind.OPENCODE),
            ProviderFailoverPolicy.Provider(SessionKind.CODEX, enabled = false),
        )
        assertNull(ProviderFailoverPolicy.next(providers, SessionKind.OPENCODE, 100L))
    }

    @Test fun ordinaryShellCannotStartOrReceiveFailover() {
        val order = listOf(SessionKind.CODEX, SessionKind.SHELL, SessionKind.GROK)
            .map { ProviderFailoverPolicy.Provider(it) }
        assertNull(ProviderFailoverPolicy.next(order, SessionKind.SHELL, 100))
        assertEquals(SessionKind.GROK, ProviderFailoverPolicy.next(order, SessionKind.CODEX, 100))
    }

    @Test fun duplicateEntriesCannotBypassCooldown() {
        val order = listOf(
            ProviderFailoverPolicy.Provider(SessionKind.CODEX),
            ProviderFailoverPolicy.Provider(SessionKind.GROK, cooldownUntilMs = 500),
            ProviderFailoverPolicy.Provider(SessionKind.GROK),
        )
        assertNull(ProviderFailoverPolicy.next(order, SessionKind.CODEX, 100))
    }
}
