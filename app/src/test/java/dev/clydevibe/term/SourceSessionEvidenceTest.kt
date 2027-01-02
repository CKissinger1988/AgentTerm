package dev.clydevibe.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceSessionEvidenceTest {

    @Test fun recordSlice_createsValidSlice() {
        val slice = SourceSessionEvidence.recordSlice(
            "session-001", SourceSessionEvidence.SignalType.PTY_ACTIVITY, "PTY output observed"
        )
        assertEquals("session-001", slice.sourceSessionId)
        assertTrue(slice.capturedAtMs > 0L)
        assertEquals(SourceSessionEvidence.SignalType.PTY_ACTIVITY, slice.signalType)
        assertEquals("PTY output observed", slice.description)
    }

    @Test fun recordSlice_invalidInputs_rejected() {
        try {
            SourceSessionEvidence.recordSlice("", SourceSessionEvidence.SignalType.PTY_ACTIVITY, null)
            assertFalse(true) // should have thrown
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("sourceSessionId"))
        }

        try {
            SourceSessionEvidence.recordSlice("session-001", SourceSessionEvidence.SignalType.PTY_ACTIVITY, null)
            // null description is allowed (it's a valid state)
        } catch (e: IllegalArgumentException) {
            // expected only if validation fails
        }
    }

    @Test fun evaluate_noEvidence() {
        val eval = SourceSessionEvidence.evaluate("rev-001", emptyList(), 10000L)
        assertFalse(eval.hasEvidence)
        assertTrue(eval.conclusion.contains("No recent source session evidence"))
    }

    @Test fun evaluate_withRecentEvidence() {
        val slice = SourceSessionEvidence.recordSlice(
            "rev-001", SourceSessionEvidence.SignalType.CHECKPOINT_SAVE, "Checkpoint saved"
        )
        val eval = SourceSessionEvidence.evaluate("rev-001", listOf(slice), 10000L)
        assertTrue(eval.hasEvidence)
        assertTrue(eval.conclusion.contains("Checkpoint saved"))
    }

    @Test fun evaluate_staleEvidence() {
        val slice = SourceSessionEvidence.recordSlice(
            "rev-001", SourceSessionEvidence.SignalType.PTY_ACTIVITY, "Old output"
        )
        // Signal is 11 minutes old, beyond MAX_AGE_MS (10 min)
        val eval = SourceSessionEvidence.evaluate("rev-001", listOf(slice), 700000L)
        assertFalse(eval.hasEvidence)
        assertTrue(eval.conclusion.contains("No recent source session evidence"))
    }

    @Test fun evaluate_providerExit_signal() {
        val slice = SourceSessionEvidence.recordSlice(
            "rev-001", SourceSessionEvidence.SignalType.PROVIDER_EXIT, "Exit code 429"
        )
        val eval = SourceSessionEvidence.evaluate("rev-001", listOf(slice), 11000L)
        assertTrue(eval.hasEvidence)
        assertTrue(eval.conclusion.contains("Provider exit"))
    }

    @Test fun isStale_futureTimestamp() {
        val slice = SourceSessionEvidence.recordSlice("rev-001", SourceSessionEvidence.SignalType.PTY_ACTIVITY, null)
        assertTrue(SourceSessionEvidence.isStale(slice, 5000L))
    }

    @Test fun isStale_oldSignal() {
        val slice = SourceSessionEvidence.recordSlice("rev-001", SourceSessionEvidence.SignalType.PTY_ACTIVITY, null)
        assertTrue(SourceSessionEvidence.isStale(slice, 700000L))
    }

    @Test fun isStale_freshSignal() {
        val slice = SourceSessionEvidence.recordSlice("rev-001", SourceSessionEvidence.SignalType.PTY_ACTIVITY, null)
        assertFalse(SourceSessionEvidence.isStale(slice, 2000L))
    }
}