package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class ExternalLaunchReviewTest {
    @Test fun exactBoundedPreviewRejectsHiddenControlSequences() {
        assertEquals("one\ntwo\nthree", ExternalLaunchReview.command("one\r\ntwo\rthree"))
        assertEquals("a\tb", ExternalLaunchReview.command("a\tb"))
        assertNull(ExternalLaunchReview.command("a\u001b[2Jb"))
        assertNull(ExternalLaunchReview.command("a\u202Eb"))
        assertNull(ExternalLaunchReview.command("x".repeat(4097)))
        assertNull(ExternalLaunchReview.command(" "))
        assertNull(ExternalLaunchReview.sharedText("a\u0000b"))
        assertNull(ExternalLaunchReview.sharedText("x".repeat(32001)))
        assertNotNull(ExternalLaunchReview.sharedText("x".repeat(32000)))
    }

    @Test fun internalVoiceCapabilityIsExactOneTimeBoundedAndExpires() {
        val handoffs = ExternalLaunchReview.VoiceHandoffs()
        val token = handoffs.issue("new_shell", 100)!!
        assertFalse(handoffs.consume(null, "new_shell", 101))
        assertFalse(handoffs.consume("forged", "new_shell", 101))
        assertTrue(handoffs.consume(token, "new_shell", 101))
        assertFalse(handoffs.consume(token, "new_shell", 101))
        val wrong = handoffs.issue("new_shell", 100)!!
        assertFalse(handoffs.consume(wrong, "obd_clear", 101))
        assertFalse(handoffs.consume(wrong, "new_shell", 101))
        val expired = handoffs.issue("new_shell", 100)!!
        assertFalse(handoffs.consume(expired, "new_shell", 30101))
        assertNull(handoffs.issue("arbitrary_shell", 100))
        val evicted = handoffs.issue("new_shell", 100)!!
        repeat(16) { handoffs.issue("new_shell", 100) }
        assertFalse(handoffs.consume(evicted, "new_shell", 101))
    }
}
