package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class SoldeerLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "soldeer" }.associate { it.name to it.status }

    @Test fun comparesExactPinsAndLeavesRangesUnchecked() {
        put(
            "foundry.toml",
            """
            [dependencies]
            match = "1.2.3"
            diff = "1.0.0"
            table = { version = "2.0.0", git = "https://example.invalid/table.git" }
            range = "^1.0.0"
            missing = "0.1.0"
            "@scope/pkg" = "5.6.1"
            """.trimIndent() + "\n",
        )
        put(
            "soldeer.lock",
            """
            version = 2
            [[dependencies]]
            name = "match"
            version = "1.2.3"
            [[dependencies]]
            name = "diff"
            version = "1.0.1"
            [[dependencies]]
            name = "table"
            version = "2.0.0"
            git = "https://example.invalid/table.git"
            rev = "0123456789abcdef0123456789abcdef01234567"
            [[dependencies]]
            name = "range"
            version = "1.4.0"
            [[dependencies]]
            name = "@scope/pkg"
            version = "5.6.1"
            """.trimIndent() + "\n",
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["match"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["diff"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["table"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["range"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missing"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["@scope/pkg"])
        assertTrue(report.notes.any { it.contains("No forge or soldeer command was executed") })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun malformedAndLinkedLocksFailClosed() {
        put("foundry.toml", "[dependencies]\nmatch = \"1.0.0\"\n")
        put("soldeer.lock", "version = 9\n[[dependencies]]\nname = \"match\"\nversion = \"1.0.0\"\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("soldeer: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("foundry.toml", "[dependencies]\nmatch = \"1.0.0\"\n")
        put("real.lock", "[[dependencies]]\nname = \"match\"\nversion = \"1.0.0\"\n")
        Files.createSymbolicLink(File(temp.root, "soldeer.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
