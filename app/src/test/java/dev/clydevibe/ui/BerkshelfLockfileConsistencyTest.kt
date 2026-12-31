package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class BerkshelfLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "berkshelf" }.associate { it.name to it.status }

    @Test fun comparesExactPinsAndLeavesRangesUnchecked() {
        put(
            "Berksfile",
            """
            source 'https://supermarket.chef.io'
            cookbook 'match', '= 1.2.3'
            cookbook "plain", "2.0.0"
            cookbook 'diff', '= 1.0.0'
            cookbook 'range', '~> 1.2'
            cookbook 'open'
            cookbook 'gitdep',
                     git: 'https://example.invalid/gitdep.git',
                     ref: 'v1'
            cookbook 'missing', '= 0.1.0'
            """.trimIndent() + "\n",
        )
        put(
            "Berksfile.lock",
            """
            DEPENDENCIES
              match (= 1.2.3)
              plain (2.0.0)
              diff (= 1.0.0)
              range (~> 1.2)
              open
              gitdep

            GRAPH
              match (1.2.3)
              plain (2.0.0)
              diff (1.0.1)
                other (>= 0.0.0)
              range (1.4.0)
              open (0.2.0)
              gitdep (1.0.0)
            """.trimIndent() + "\n",
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["match"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["plain"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["diff"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["range"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["open"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["gitdep"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missing"])
        assertTrue(report.notes.any { it.contains("No berks command was executed") })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun groupsAndMalformedLocksFailClosed() {
        put("Berksfile", "group :development do\n  cookbook 'match'\nend\n")
        put("Berksfile.lock", "GRAPH\n  match (1.0.0)\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("berkshelf: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("Berksfile", "cookbook 'match', '= 1.0.0'\n")
        put("real.lock", "GRAPH\n  match (1.0.0)\n")
        Files.createSymbolicLink(File(temp.root, "Berksfile.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
