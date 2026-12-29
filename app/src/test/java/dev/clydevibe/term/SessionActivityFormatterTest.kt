package dev.clydevibe.term

import org.junit.Assert.assertEquals
import org.junit.Test

class SessionActivityFormatterTest {
    @Test fun reportsRuntimeAndRecentOutput() {
        assertEquals("up 2m 5s · output 8s ago", SessionActivityFormatter.summary(1000L, 118000L, 126000L))
    }

    @Test fun handlesNoOutputAndUnstartedSessions() {
        assertEquals("up 0s · no output yet", SessionActivityFormatter.summary(1000L, 0L, 1000L))
        assertEquals("not started", SessionActivityFormatter.summary(0L, 0L, 1000L))
    }

    @Test fun clampsFutureTimestampsAndFormatsLongRuns() {
        assertEquals("up 1d 1h · output 0s ago", SessionActivityFormatter.summary(1000L, 90003000L, 90002000L))
    }
}
