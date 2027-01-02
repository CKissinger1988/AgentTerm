package dev.clydevibe.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoFailoverPolicyTest {
    @Test fun encodeDecodeRoundTrip() {
        val original = AutoFailoverPolicy.FailoverDecision(
            eligible = true,
            nextProvider = ProviderOrder.CLAUDE,
            reason = "Quota exhausted and model rejected",
            shouldPause = false
        )
        val encoded = AutoFailoverPolicy.encode(original)
        val decoded = AutoFailoverPolicy.decode(encoded)
        assertNotNull("decode not null", decoded)
        assertEquals("eligible", original.eligible, decoded.get().eligible)
        assertEquals("nextProvider", original.nextProvider, decoded.get().nextProvider)
        assertEquals("reason", original.reason, decoded.get().reason)
        assertEquals("shouldPause", original.shouldPause, decoded.get().shouldPause)
    }

    @Test fun decodeNullAndBlank() {
        assertNull("null input", AutoFailoverPolicy.decode(null))
        assertNull("blank input", AutoFailoverPolicy.decode(""))
    }

    @Test fun decide_quotaExhaustedModelRejected_eligible() {
        val state = mockProviderFailoverState(paused = false)
        val signal = AutoFailoverPolicy.ModelSignal.Rejected(reason = "AgentProfileRules rejected --model for this kind")
        val quota = AutoFailoverPolicy.QuotaStatus(remaining = 0)
        val decision = AutoFailoverPolicy.decide(ProviderOrder.defaults.head(), quota, signal, state)
        assertEquals("eligible=true", true, decision.eligible)
        assertNotNull("nextProvider set", decision.nextProvider)
        assertEquals("reason correct", "Quota exhausted and model rejected", decision.reason)
        assertEquals("shouldPause=false", false, decision.shouldPause)
    }

    @Test fun decide_quotaRemaining_NotEligible() {
        val state = mockProviderFailoverState(paused = false)
        val signal = AutoFailoverPolicy.ModelSignal.Supported
        val quota = AutoFailoverPolicy.QuotaStatus(remaining = 3)
        val decision = AutoFailoverPolicy.decide(ProviderOrder.defaults.head(), quota, signal, state)
        assertEquals("eligible=false", false, decision.eligible)
        assertNull("nextProvider=null", decision.nextProvider)
        assertEquals("reason has quota text", "Quota has 3 tasks remaining; no failover.", decision.reason)
        assertEquals("shouldPause=false", false, decision.shouldPause)
    }

    @Test fun decide_paused_NotEligible() {
        val state = mockProviderFailoverState(paused = true)
        val signal = AutoFailoverPolicy.ModelSignal.Rejected(reason = "model rejected")
        val quota = AutoFailoverPolicy.QuotaStatus(remaining = 0)
        val decision = AutoFailoverPolicy.decide(ProviderOrder.defaults.head(), quota, signal, state)
        assertEquals("eligible=false (paused)", false, decision.eligible)
        assertEquals("reason mentions pause", "Workspace-wide pause is active; resume before considering failover.", decision.reason)
        assertEquals("shouldPause=true", true, decision.shouldPause)
    }

    @Test fun reasonString_quotaRemaining() {
        val signal = AutoFailoverPolicy.ModelSignal.Supported
        val quota = AutoFailoverPolicy.QuotaStatus(remaining = 5)
        val r = AutoFailoverPolicy.reasonString(signal, quota)
        assertTrue("contains quota text", r.contains("5 tasks remaining"))
    }

    @Test fun reasonString_quotaExhaustedModelRejected() {
        val signal = AutoFailoverPolicy.ModelSignal.Rejected(reason = "Model not supported")
        val quota = AutoFailoverPolicy.QuotaStatus(remaining = 0)
        val r = AutoFailoverPolicy.reasonString(signal, quota)
        assertTrue("contains exhaust+reject text", r.contains("exhausted") && r.contains("rejected"))
    }

    private fun mockProviderFailoverState(paused: Boolean): ProviderFailoverState {
        object TestProviderFailoverState : ProviderFailoverState() {
            override val KEY_PAUSED: String = "paused"
            override fun isPaused(): Boolean = paused
            override fun decodeCooldowns(value: String?): List<Cooldown> = emptyList()
            override fun encodeCooldowns(current: List<Cooldown>): String = ""
            override fun retainedCheckpoints(value: String?): Map<String, StoredCheckpoint> = emptyMap()
            override fun checkpointForTask(value: String?, taskId: String?): StoredCheckpoint? = null
            override fun recordCheckpoint(value: String?, checkpoint: ProviderFailoverCheckpoint, kind: SessionKind,
                                          snapshot: HandoffGitSnapshot? = null): String = ""
            override fun removeCheckpoint(value: String?, taskId: String): String = ""
            override fun decodeCheckpoint(value: String?): StoredCheckpoint? = null
        }
        return TestProviderFailoverState
    }
}