package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessInventoryRulesTest {
    @Test fun parsesBoundedProcpsRowsAndSkipsHeaderOrMalformedLines() {
        val output = """
            PID  PPID  STATE  ELAPSED  CPU%  MEM%  COMMAND
              123     1 S    00:01  0.0  0.1 bash            bash -l
                1     0 Ss   1-00:00 0.0  0.1 init            /sbin/init
              bad     1 S    00:01  0.0  0.1 node            node server.js
        """.trimIndent()
        val entries = ProcessInventoryRules.parse(output)
        assertEquals(2, entries.size)
        assertEquals(123, entries.first().pid)
        assertEquals("bash -l", entries.first().commandLine)
    }

    @Test fun protectsAndroidAndRuntimeProcesses() {
        val entries = ProcessInventoryRules.parse(
            "123 1 S 00:01 0.0 0.1 proot /usr/bin/proot\n" +
                "124 1 S 00:01 0.0 0.1 com.android.systemui com.android.systemui\n" +
                "125 1 S 00:01 0.0 0.1 dev.clydevibe dev.clydevibe\n" +
                "126 1 S 00:01 0.0 0.1 com.samsung.android.system com.samsung.android.system"
        )
        assertEquals(4, entries.size)
        assertTrue(entries.all(ProcessInventoryRules::isProtected))
        assertThrows(IllegalArgumentException::class.java) {
            ProcessInventoryRules.stopCommand(entries.first())
        }
    }

    @Test fun stopCommandRevalidatesPidIdentityAndOnlySendsGracefulSignal() {
        val entry = ProcessInventoryRules.Entry(
            pid = 4321,
            ppid = 100,
            state = "S",
            elapsed = "00:12",
            cpuPercent = "0.2",
            memoryPercent = "1.0",
            comm = "node",
            commandLine = "node 'server.js'",
            startedAt = "Wed Dec 30 22:12:02 2026",
        )
        val command = ProcessInventoryRules.stopCommand(entry)
        assertTrue(command.contains("ps -ww -p"))
        assertTrue(command.contains("expected_start"))
        assertTrue(command.contains("-o lstart="))
        assertFalse(command.contains("-o etime="))
        assertTrue(command.contains("PID identity changed; refusing to signal"))
        assertTrue(command.contains("kill -TERM"))
        assertTrue(command.contains("expected=") && command.contains("server.js") && command.contains("\\'"))
        assertFalse(command.contains("kill -KILL"))
        assertFalse(command.contains("kill -9"))
    }

    @Test fun processInventoryIsCappedAtSixtyEntries() {
        val rows = (2..80).joinToString("\n") { pid ->
            "$pid 1 S 00:01 0.0 0.1 node node worker-$pid"
        }
        assertEquals(60, ProcessInventoryRules.parse(rows).size)
    }

    @Test fun rejectsUnsafeProcessEntries() {
        val entry = ProcessInventoryRules.Entry(
            pid = 4321, ppid = 100, state = "S", elapsed = "00:12",
            cpuPercent = "0.0", memoryPercent = "0.0", comm = "node",
            commandLine = "node server.js\nkill 1",
        )
        assertThrows(IllegalArgumentException::class.java) {
            ProcessInventoryRules.stopCommand(entry)
        }
    }
    @Test fun stableStartIdentityIsRequiredForStopCandidates() {
        val rows = ProcessInventoryRules.parse(
            "123 100 S 00:12 0.2 1.0 Wed Dec  2 22:12:02 2026 node node server.js\n" +
                "124 100 S 00:12 0.2 1.0 node node server.js"
        )
        assertEquals("Wed Dec 2 22:12:02 2026", rows[0].startedAt)
        assertTrue(ProcessInventoryRules.canStop(rows[0]))
        assertFalse(ProcessInventoryRules.canStop(rows[1]))
        assertThrows(IllegalArgumentException::class.java) { ProcessInventoryRules.stopCommand(rows[1]) }
    }
}
