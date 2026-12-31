package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class EsyLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "esy" }.associate { it.name to it.status }

    @Test fun comparesExactPinsAndLeavesRangesUnchecked() {
        put(
            "esy.json",
            """
            {
              "dependencies": {
                "match": "1.2.3",
                "diff": "1.0.0",
                "opamdep": "0.8.4",
                "range": "^1.0.0",
                "missing": "0.1.0"
              },
              "devDependencies": {
                "ocaml": "~4.6.0"
              }
            }
            """.trimIndent(),
        )
        put(
            "esy.lock.json",
            """
            {
              "root": "root@path:./esy.json",
              "node": {
                "root@path:./esy.json": {
                  "dependencies": [
                    "match@1.2.3",
                    "diff@1.0.1",
                    "opamdep@opam:0.8.4",
                    "range@1.4.0",
                    "ocaml@4.6.7"
                  ]
                }
              }
            }
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["match"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["diff"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["opamdep"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["range"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missing"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["ocaml"])
        assertTrue(report.notes.any { it.contains("No esy command was executed") })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun packageJsonIsUsedWhenEsyJsonIsAbsent() {
        put("package.json", """{"dependencies":{"match":"1.2.3"}}""")
        put(
            "esy.lock.json",
            """{"root":"root@path:./package.json","node":{"root@path:./package.json":{"dependencies":["match@1.2.3"]}}}""",
        )
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(LockfileConsistencyCheck.inspectAll(temp.root))["match"])
    }

    @Test fun malformedAndLinkedLocksFailClosed() {
        put("esy.json", """{"dependencies":{"match":"1.0.0"}}""")
        put("esy.lock.json", """{"root":"root@path:./esy.json","node":{}}""")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("esy: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("esy.json", """{"dependencies":{"match":"1.0.0"}}""")
        put("real.lock", """{"root":"root@path:./esy.json","node":{"root@path:./esy.json":{"dependencies":["match@1.0.0"]}}}""")
        Files.createSymbolicLink(File(temp.root, "esy.lock.json").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
