package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class GemsLockedConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun rows(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "Bundler" }.associate { it.name to it.status }

    @Test fun comparesGemsRbWithGemsLocked() {
        put("gems.rb", "gem \"rake\", \"13.1.0\"\ngem \"minitest\", \"~> 5.0\"\ngem \"missing\"\n")
        put("gems.locked", "GEM\n  specs:\n    rake (13.1.0)\n    minitest (5.20.0)\n")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(
            mapOf(
                "rake" to LockfileConsistencyCheck.Status.MATCH,
                "minitest" to LockfileConsistencyCheck.Status.UNCHECKED,
                "missing" to LockfileConsistencyCheck.Status.MISSING_FROM_LOCK,
            ),
            rows(report),
        )
        assertTrue(report.notes.any { it.contains("gems.locked") && it.contains("No Bundler command was executed") })
    }

    @Test fun gemfileProjectsStillUseGemfileLock() {
        put("Gemfile", "gem \"rake\", \"13.1.0\"\n")
        put("Gemfile.lock", "GEM\n  specs:\n    rake (13.1.0)\n")
        assertEquals(LockfileConsistencyCheck.Status.MATCH, rows(LockfileConsistencyCheck.inspectAll(temp.root))["rake"])
    }

    @Test fun failsClosedWhenBothGemfilesOrLockIsLinked() {
        put("Gemfile", "gem \"rake\", \"13.1.0\"\n")
        put("Gemfile.lock", "GEM\n  specs:\n    rake (13.1.0)\n")
        put("gems.rb", "gem \"rake\", \"13.1.0\"\n")
        put("gems.locked", "GEM\n  specs:\n    rake (13.1.0)\n")
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("Bundler: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("gems.rb", "gem \"rake\", \"13.1.0\"\n")
        put("real.locked", "GEM\n  specs:\n    rake (13.1.0)\n")
        Files.createSymbolicLink(File(temp.root, "gems.locked").toPath(), File(temp.root, "real.locked").toPath())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("Bundler: comparison unavailable") })
    }
}
