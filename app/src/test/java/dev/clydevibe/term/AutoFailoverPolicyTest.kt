package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class AutoFailoverPolicyTest {
    private val rejected = AutoFailoverPolicy.ModelSignal.Rejected("Model not supported")
    private val exhausted = AutoFailoverPolicy.QuotaStatus(0)

    @Test fun encodeDecodeRoundTrip() {
        val original = AutoFailoverPolicy.FailoverDecision(true, SessionKind.CODEX, "Quota exhausted", false)
        assertEquals(original, AutoFailoverPolicy.decode(AutoFailoverPolicy.encode(original)))
    }

    @Test fun decodeRejectsMalformed() {
        listOf(null, "", "true", "yes\tCODEX\treason\tfalse", "true\tSHELL\treason\tfalse",
            "true\tMISSING\treason\tfalse", "true\tCODEX\treason\ttrue").forEach {
            assertNull(AutoFailoverPolicy.decode(it))
        }
    }

    @Test fun decidesOnlyWithAlternateAndExplicitRejection() {
        val order = listOf(SessionKind.OPENCODE, SessionKind.CODEX)
        val decision = AutoFailoverPolicy.decide(false, order, exhausted, rejected)
        assertTrue(decision.eligible)
        assertEquals(SessionKind.CODEX, decision.nextProvider)
        assertEquals("Model not supported", decision.reason)
        assertFalse(decision.shouldPause)
        assertFalse(AutoFailoverPolicy.decide(false, order, AutoFailoverPolicy.QuotaStatus(3), rejected).eligible)
        assertFalse(AutoFailoverPolicy.decide(false, order, exhausted, AutoFailoverPolicy.ModelSignal.Supported).eligible)
        assertTrue(AutoFailoverPolicy.decide(true, order, exhausted, rejected).shouldPause)
        val noAlternate = AutoFailoverPolicy.decide(false, order.take(1), exhausted, rejected)
        assertFalse(noAlternate.eligible)
        assertNull(noAlternate.nextProvider)
        assertTrue(noAlternate.shouldPause)
        assertFalse(AutoFailoverPolicy.decide(false, order + order.first(), exhausted, rejected).eligible)
    }

    @Test fun unknownQuotaNeverTriggersNumericDecision() {
        assertFalse(AutoFailoverPolicy.decide(false, listOf(SessionKind.OPENCODE, SessionKind.CODEX),
            AutoFailoverPolicy.QuotaStatus(-1), rejected).eligible)
    }

    @Test fun observedQuotaSuggestsOnlyAlreadyEligibleAlternate() {
        val current = SessionKind.CLAUDE
        val targets = listOf(SessionKind.CODEX, SessionKind.OPENCODE)
        val quota = ProviderFailoverPolicy.FailureClass.QUOTA
        assertEquals(SessionKind.CODEX, AutoFailoverPolicy.suggestFromObservedFailure(false, current, targets, quota).nextProvider)
        assertFalse(AutoFailoverPolicy.suggestFromObservedFailure(true, current, targets, quota).eligible)
        assertFalse(AutoFailoverPolicy.suggestFromObservedFailure(false, current, targets, ProviderFailoverPolicy.FailureClass.NETWORK).eligible)
        assertFalse(AutoFailoverPolicy.suggestFromObservedFailure(false, current, emptyList(), quota).eligible)
        assertFalse(AutoFailoverPolicy.suggestFromObservedFailure(false, current, targets + current, quota).eligible)
    }

    @Test fun reasonReflectsSignals() {
        assertTrue(AutoFailoverPolicy.reasonString(AutoFailoverPolicy.ModelSignal.Supported,
            AutoFailoverPolicy.QuotaStatus(5)).contains("5 tasks remaining"))
        assertEquals("Model not supported", AutoFailoverPolicy.reasonString(rejected, exhausted))
        assertTrue(AutoFailoverPolicy.reasonString(AutoFailoverPolicy.ModelSignal.Supported, exhausted).contains("supported"))
    }
}
