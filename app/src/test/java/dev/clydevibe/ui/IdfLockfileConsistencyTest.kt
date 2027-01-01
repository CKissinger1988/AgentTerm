package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class IdfLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply {
        parentFile?.mkdirs()
        writeText(text)
    }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "idf" }.associate { it.name to it.status }

    @Test fun comparesCaretExactAndRebuildSuffix() {
        put(
            "main/idf_component.yml",
            """
            dependencies:
              espressif/cjson: "^1.7.19"
              exact: "1.2.3"
              diff: "1.0.0"
              idf:
                version: ">=5.0.0"
              missing: "0.1.0"
            """.trimIndent() + "\n",
        )
        put(
            "dependencies.lock",
            """
            dependencies:
              espressif/cjson:
                version: 1.7.19~2
              exact:
                version: 1.2.3
              diff:
                version: 1.0.1
              idf:
                version: 6.0.0
            direct_dependencies:
            - espressif/cjson
            manifest_hash: abc
            target: esp32s3
            version: 3.0.0
            """.trimIndent() + "\n",
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["espressif/cjson"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["exact"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["diff"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["idf"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missing"])
        assertTrue(report.notes.any { it.contains("No idf.py command was executed") })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun bothManifestsAndMalformedLocksFailClosed() {
        put("idf_component.yml", "dependencies:\n  exact: \"1.0.0\"\n")
        put("main/idf_component.yml", "dependencies:\n  exact: \"1.0.0\"\n")
        put("dependencies.lock", "dependencies:\n  exact:\n    version: 1.0.0\nversion: 2.0.0\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("idf: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("main/idf_component.yml", "dependencies:\n  exact: \"1.0.0\"\n")
        put("real.lock", "dependencies:\n  exact:\n    version: 1.0.0\nversion: 2.0.0\n")
        Files.createSymbolicLink(File(temp.root, "dependencies.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
