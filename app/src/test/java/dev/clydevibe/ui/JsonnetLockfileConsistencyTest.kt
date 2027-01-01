package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class JsonnetLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "jsonnet" }.associate { it.name to it.status }

    @Test fun comparesCommitPinsAndLeavesBranchesUnchecked() {
        put(
            "jsonnetfile.json",
            """
            {
              "version": 1,
              "dependencies": [
                {"name":"match","source":{"git":{"remote":"https://github.com/example/match.git","subdir":"lib"}},"version":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"},
                {"name":"diff","source":{"git":{"remote":"https://github.com/example/diff","subdir":""}},"version":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"},
                {"name":"branch","source":{"git":{"remote":"https://github.com/example/branch","subdir":"jsonnet"}},"version":"master"},
                {"name":"missing","source":{"git":{"remote":"https://github.com/example/missing","subdir":""}},"version":"cccccccccccccccccccccccccccccccccccccccc"},
                {"source":{"local":{"directory":"vendor/local"}},"version":""}
              ]
            }
            """.trimIndent() + "\n",
        )
        put(
            "jsonnetfile.lock.json",
            """
            {
              "dependencies": [
                {"name":"match","source":{"git":{"remote":"https://github.com/example/match","subdir":"lib"}},"version":"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA","sum":"abc"},
                {"name":"diff","source":{"git":{"remote":"https://github.com/example/diff.git/","subdir":""}},"version":"dddddddddddddddddddddddddddddddddddddddd"},
                {"name":"branch","source":{"git":{"remote":"https://github.com/example/branch.git","subdir":"jsonnet"}},"version":"eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"},
                {"source":{"local":{"directory":"vendor/local"}},"version":""},
                {"name":"lockonly","source":{"git":{"remote":"https://github.com/example/lockonly","subdir":""}},"version":"ffffffffffffffffffffffffffffffffffffffff"}
              ]
            }
            """.trimIndent() + "\n",
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["match"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["diff"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["branch"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missing"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["vendor/local"])
        assertFalse(statuses.containsKey("lockonly"))
        assertTrue(report.notes.any { it.contains("No jb or jsonnet-bundler command was executed") })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun duplicateSourcesAndMalformedLocksFailClosed() {
        put(
            "jsonnetfile.json",
            """{"dependencies":[{"name":"a","source":{"git":{"remote":"https://github.com/example/a","subdir":""}},"version":"master"},{"name":"b","source":{"git":{"remote":"https://github.com/example/a.git","subdir":""}},"version":"main"}]}""",
        )
        put(
            "jsonnetfile.lock.json",
            """{"dependencies":[{"name":"a","source":{"git":{"remote":"https://github.com/example/a","subdir":""}},"version":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}]}""",
        )
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("jsonnet: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("jsonnetfile.json", """{"version":2,"dependencies":[]}""")
        put("jsonnetfile.lock.json", """{"dependencies":[]}""")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("jsonnetfile.json", """{"dependencies":[{"source":{"git":{"remote":"https://github.com/example/a"}},"version":"master"}]}""")
        put("real.lock", """{"dependencies":[]}""")
        Files.createSymbolicLink(File(temp.root, "jsonnetfile.lock.json").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("jsonnetfile.json", """{"dependencies":[{"source":{"git":{"remote":"https://github.com/example/a"}},"version":"master"}]}""")
        put(
            "jsonnetfile.lock.json",
            """{"dependencies":[{"source":{"git":{"remote":"https://github.com/example/a"}},"version":"master"}]}""",
        )
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
