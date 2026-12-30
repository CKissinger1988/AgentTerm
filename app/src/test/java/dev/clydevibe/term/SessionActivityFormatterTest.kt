package dev.clydevibe.term

import org.junit.Assert.assertEquals
import org.junit.Test

class SessionActivityFormatterTest {
    @Test fun liveSignalsDescribeTransportNotTaskSuccess() {
        assertEquals("recent output · up 20s · output 5s ago · PTY input 10s ago · 2 KiB output",
            SessionActivityFormatter.liveSummary(1000, 16000, 11000, 2048, true, 21000))
        assertEquals("PTY ended · last output 5s ago · no PTY input yet · 1 B output",
            SessionActivityFormatter.liveSummary(1000, 16000, 0, 1, false, 21000))
    }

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
