package dev.clydevibe.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoFailoverPolicyTest {
    @Test fun decodeRoundTrip() {
        val original = AutoFailoverPolicy.FailoverDecision(
            eligible = true,
            nextProvider = ProviderOrder.CLAUDE,
            reason = "Quota exhausted and model rejected",
            shouldPause = false
        )
        val encoded = AutoFailoverPolicy.encode(original)
        val decoded = AutoFailoverPolicy.decode(encoded)
        assertEquals("Round-trip encode/decode", original, decoded.get())
    }

    @Test fun decodeNullAndBlank() {
        assertNull("null input", AutoFailoverPolicy.decode(null))
        assertNull("blank input", AutoFailoverPolicy.decode(""))
        assertNull("whitespace input", AutoFailoverPolicy.decode("  "))
    }

    @Test fun decide_quotaExhaustedModelRejected_eligible() {
        val state = mockProviderFailoverState(paused = false)
        val signal = AutoFailoverPolicy.ModelSignal(supported = false, reason = "AgentProfileRules rejected --model for this kind")
        val quota = AutoFailoverPolicy.QuotaStatus(remaining = 0)
        val order = ProviderOrder.defaults.head // CLAUDE
        val decision = AutoFailoverPolicy.decide(order, quota, signal, state)
        assertEquals("eligible=true", true, decision.eligible)
        assertNotNull("nextProvider set", decision.nextProvider)
        assertEquals("reason correct", "Quota exhausted and model rejected", decision.reason)
        assertEquals("shouldPause=false", false, decision.shouldPause)
    }

    @Test fun decide_quotaRemaining_NotEligible() {
        val state = mockProviderFailoverState(paused = false)
        val signal = AutoFailoverPolicy.ModelSignal(supported = true, reason = null)
        val quota = AutoFailoverPolicy.QuotaStatus(remaining = 3)
        val order = ProviderOrder.defaults.head
        val decision = AutoFailoverPolicy.decide(order, quota, signal, state)
        assertEquals("eligible=false", false, decision.eligible)
        assertNull("nextProvider=null", decision.nextProvider)
        assertEquals("reason has quota text", "Quota has 3 tasks remaining; no failover.", decision.reason)
        assertEquals("shouldPause=false", false, decision.shouldPause)
    }

    @Test fun decide_paused_NotEligible() {
        val state = mockProviderFailoverState(paused = true)
        val signal = AutoFailoverPolicy.ModelSignal(supported = false, reason = "model rejected")
        val quota = AutoFailoverPolicy.QuotaStatus(remaining = 0)
        val order = ProviderOrder.defaults.head
        val decision = AutoFailoverPolicy.decide(order, quota, signal, state)
        assertEquals("eligible=false (paused)", false, decision.eligible)
        assertEquals("reason mentions pause", "Workspace-wide pause is active; resume before considering failover.", decision.reason)
        assertEquals("shouldPause=true", true, decision.shouldPause)
    }

    @Test fun reasonString_quotaRemaining() {
        val signal = AutoFailoverPolicy.ModelSignal(supported = true, reason = null)
        val quota = AutoFailoverPolicy.QuotaStatus(remaining = 5)
        val r = AutoFailoverPolicy.reasonString(signal, quota)
        assertTrue("contains quota text", r.contains("5 tasks remaining"))
    }

    @Test fun reasonString_quotaExhaustedModelRejected() {
        val signal = AutoFailoverPolicy.ModelSignal(supported = false, reason = "Model not supported")
        val quota = AutoFailoverPolicy.QuotaStatus(remaining = 0)
        val r = AutoFailoverPolicy.reasonString(signal, quota)
        assertTrue("contains exhaust+reject text", r.contains("exhausted") && r.contains("rejected"))
    }

    private fun mockProviderFailoverState(paused: Boolean): ProviderFailoverState {
        // Minimal mock: just return the paused flag. In real tests, ProviderFailoverState.isPaused()
        // reads from preferences. Here we just construct a state where isPaused returns the value.
        // The real test would use @RunWith(Parameterized::class) or prefer running via Android CI.
        object TestProviderFailoverState : ProviderFailoverState() {
            override val KEY_PAUSED: String = "paused"
            override fun isPaused(): Boolean = paused
        }
        return TestProviderFailoverState
    }
}