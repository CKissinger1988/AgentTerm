package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class NimbleLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "Nimble" }.associate { it.name to it.status }

    @Test fun comparesExactRequiresPins() {
        put(
            "demo.nimble",
            """
            version = "0.1.0"
            requires "nim >= 2.0.0"
            requires "matchpkg == 1.2.3"
            requires "differentpkg == 2.0.0"
            requires "missingpkg == 3.0.0"
            requires "rangepkg >= 1.0.0"
            requires "https://github.com/example/urlpkg >= 1.0.0"
            """.trimIndent(),
        )
        put(
            "nimble.lock",
            """
            {
              "version": 2,
              "packages": {
                "matchpkg": { "version": "1.2.3", "vcsRevision": "abc", "url": "https://example.com/match", "downloadMethod": "git", "dependencies": [], "checksums": { "sha1": "aa" } },
                "differentpkg": { "version": "9.9.9", "vcsRevision": "def", "url": "https://example.com/diff", "downloadMethod": "git", "dependencies": [], "checksums": { "sha1": "bb" } },
                "rangepkg": { "version": "1.4.0", "vcsRevision": "ghi", "url": "https://example.com/range", "downloadMethod": "git", "dependencies": [], "checksums": { "sha1": "cc" } },
                "lockonly": { "version": "1.0.0", "vcsRevision": "jkl", "url": "https://example.com/lock", "downloadMethod": "git", "dependencies": [], "checksums": { "sha1": "dd" } }
              }
            }
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["matchpkg"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["differentpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missingpkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["nim"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["rangepkg"])
        assertFalse(statuses.containsKey("lockonly"))
        assertTrue(report.notes.any { it.contains("does not prove installed packages") })
    }

    @Test fun duplicatesConditionalSymlinkAndMalformedFailClosed() {
        put("demo.nimble", "requires \"dup == 1.0.0\"\nrequires \"dup == 1.0.1\"\n")
        put("nimble.lock", """{"version":2,"packages":{"dup":{"version":"1.0.0"}}}""")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("demo.nimble", "when defined(windows):\n  requires \"child == 1.0.0\"\n")
        put("nimble.lock", """{"version":2,"packages":{"child":{"version":"1.0.0"}}}""")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("demo.nimble", "requires \"linked == 1.0.0\"\n")
        put("real.lock", """{"version":2,"packages":{"linked":{"version":"1.0.0"}}}""")
        Files.createSymbolicLink(File(temp.root, "nimble.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("demo.nimble", "requires \"broken == 1.0.0\"\n")
        put("nimble.lock", """{"version":1,"packages":{"broken":{"version":"1.0.0"}}}""")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }

    @Test fun missingManifestAndAbsentLockStayQuiet() {
        put("nimble.lock", """{"version":2,"packages":{}}""")
        val missing = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(missing.rows.none { it.ecosystem == "Nimble" })
        assertTrue(missing.notes.any { it.contains("no root .nimble") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("demo.nimble", "requires \"child == 1.0.0\"\n")
        val absent = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(absent.rows.none { it.ecosystem == "Nimble" })
    }
}
