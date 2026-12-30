package dev.clydevibe.voice

import org.junit.Assert.*
import org.junit.Test

class WakeDispatchGateTest {
    @Test fun oneFocusedReceiverCanClaimOnlyOnceAndSpoofDoesNotConsume() {
        val gate = WakeDispatchGate()
        val ticket = gate.issue(100)
        assertFalse(gate.claim(ticket, false, 101))
        assertFalse(gate.claim("forged", true, 101))
        assertTrue(gate.claim(ticket, true, 102))
        assertFalse(gate.claim(ticket, true, 103))
    }

    @Test fun newRecognitionInvalidatesOldAndExpiryAndPauseFailClosed() {
        val gate = WakeDispatchGate()
        val first = gate.issue(100)
        val second = gate.issue(200)
        assertFalse(gate.claim(first, true, 201))
        assertTrue(gate.claim(second, true, 12200))
        val expired = gate.issue(300)
        assertFalse(gate.claim(expired, true, 12301))
        val paused = gate.issue(400)
        gate.invalidate()
        assertFalse(gate.claim(paused, true, 401))
    }

    @Test fun apiNavigationIsAnExplicitVoiceAction() {
        assertEquals(VoiceCommandRouter.Action.OPEN_API_WORKBENCH, VoiceCommandRouter.parse("Hey Clyde open API workbench"))
        assertNull(VoiceCommandRouter.parse("dictate open API workbench"))
    }
}
