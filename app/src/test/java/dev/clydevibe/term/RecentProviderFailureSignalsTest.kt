package dev.clydevibe.term

import org.junit.Assert.*
import org.junit.Test

class RecentProviderFailureSignalsTest {
    private fun RecentProviderFailureSignals.feed(text: String, at: Long) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        append(bytes, bytes.size, at)
    }

    @Test fun separateLinesCannotCombineIntoQuota() {
        val signals = RecentProviderFailureSignals()
        signals.feed("429 unrelated request\nrate limit settings\n", 100)
        assertNull(signals.recent(101))
        signals.feed("You have exceeded the usage ", 200)
        signals.feed("limit\n", 201)
        assertEquals(ProviderFailoverPolicy.FailureClass.QUOTA, signals.recent(202)!!.failure)
    }

    @Test fun usesLatestLineAndExpiresWithoutKeepingRawOutput() {
        val signals = RecentProviderFailureSignals()
        signals.feed("quota exceeded\n", 100)
        signals.feed("connection refused\n", 200)
        assertEquals(ProviderFailoverPolicy.FailureClass.NETWORK, signals.recent(201)!!.failure)
        assertNull(signals.recent(200 + RecentProviderFailureSignals.MAX_AGE_MS + 1))
        assertNull(signals.recent(199))
        signals.reset()
        assertNull(signals.recent(201))
    }

    @Test fun stripsColorButRejectsCursorSplicingAndOversizedLines() {
        val signals = RecentProviderFailureSignals()
        signals.feed("\u001b[31mAuthentication required\u001b[0m\n", 100)
        assertEquals(ProviderFailoverPolicy.FailureClass.AUTHENTICATION, signals.recent(101)!!.failure)
        signals.reset()
        signals.feed("429\u001b[2Crate limit\n", 200)
        signals.feed("quota exceeded " + "x".repeat(1100) + "\n", 201)
        assertNull(signals.recent(202))
    }

    @Test fun incompleteChunksAndOscNeverJoinUnrelatedLines() {
        val signals = RecentProviderFailureSignals()
        signals.feed("\u001b]0;quota exceeded", 100)
        signals.feed("\u0007ordinary\n", 101)
        assertNull(signals.recent(102))
        signals.feed("connection ", 200)
        signals.feed("refused", 201)
        assertEquals(ProviderFailoverPolicy.FailureClass.NETWORK, signals.recent(202)!!.failure)
    }
    @Test fun stalePartialLineCannotBecomeFreshFailure() {
        val signals = RecentProviderFailureSignals()
        signals.feed("quota ", 100)
        signals.feed("exceeded\n", 100 + RecentProviderFailureSignals.MAX_AGE_MS + 1)
        assertNull(signals.recent(100 + RecentProviderFailureSignals.MAX_AGE_MS + 2))
    }
}
