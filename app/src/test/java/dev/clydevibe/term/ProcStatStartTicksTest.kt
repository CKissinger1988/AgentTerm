package dev.clydevibe.term

import org.junit.Assert.*
import org.junit.Test

class ProcStatStartTicksTest {
    private fun statLine(pid: Int, comm: String, startTicks: Long): String =
        "$pid ($comm) S 1 $pid $pid 0 -1 4194560 0 0 0 0 0 0 0 20 0 1 0 0 $startTicks 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0"

    @Test fun parsesNormalStatLine() {
        assertEquals(555_666_777L, ProcStatStartTicks.parseStatContent(statLine(99, "bash", 555_666_777L)))
    }

    @Test fun parsesCommWithSpacesAndParentheses() {
        val comm = "my (weird) proc name"
        assertEquals(42L, ProcStatStartTicks.parseStatContent(statLine(100, comm, 42L)))
    }

    @Test fun rejectsMissingMalformedOrNonPositiveStartTicks() {
        assertNull(ProcStatStartTicks.parseStatContent(""))
        assertNull(ProcStatStartTicks.parseStatContent("no-parens"))
        assertNull(ProcStatStartTicks.parseStatContent("1 (x) S"))
        assertNull(ProcStatStartTicks.parseStatContent(statLine(1, "a", 0L)))
        assertNull(ProcStatStartTicks.parseStatContent(statLine(1, "a", -3L)))
        assertNull(ProcStatStartTicks.parseStatContent(
            "2 (x) S 1 2 2 0 -1 4194560 0 0 0 0 0 0 0 20 0 1 0 0 notanumber 0",
        ))
        assertNull(ProcStatStartTicks.readForPid(0))
        assertNull(ProcStatStartTicks.readForPid(-1))
        assertNull(ProcStatStartTicks.parseStatContent(statLine(99, "bash", 12L), expectedPid = 100))
        assertNull(ProcStatStartTicks.parseStatContent("x".repeat(4097)))
        assertNull(ProcStatStartTicks.parseStatContent("0 (a) S 1 0 0 0 -1 4194560 0 0 0 0 0 0 0 20 0 1 0 0 12 0"))
        assertNull(ProcStatStartTicks.parseStatContent("(a) S 1 1 1 0 -1 4194560 0 0 0 0 0 0 0 20 0 1 0 0 12 0"))
    }
}
