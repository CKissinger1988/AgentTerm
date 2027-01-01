package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class PylockLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "pylock" }.associate { it.name to it.status }

    @Test fun comparesExactPylockPins() {
        put(
            "pyproject.toml",
            """
            [project]
            name = "demo"
            dependencies = [
              "Match_Pkg==1.2.3",
              "diff==1.0.0",
              "range>=2",
              "missing==1.0.0",
              "extra[tls]==3.0.0",
            ]
            """.trimIndent(),
        )
        put(
            "pylock.toml",
            """
            lock-version = "1.0"
            [[packages]]
            name = "match-pkg"
            version = "1.2.3"
            [[packages]]
            name = "diff"
            version = "1.0.1"
            [[packages]]
            name = "range"
            version = "2.1.0"
            [[packages]]
            name = "extra"
            version = "3.0.0"
            [[packages]]
            name = "lockonly"
            version = "9.9.9"
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["Match_Pkg"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["diff"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["range"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missing"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["extra"])
        assertFalse(statuses.containsKey("lockonly"))
        assertTrue(report.notes.any { it.contains("No pip, uv, or package manager command was executed") })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun wheelTablesAndMalformedLocksFailClosed() {
        put("pyproject.toml", "[project]\ndependencies = [\"click==8.1.8\"]\n")
        put(
            "pylock.toml",
            """
            lock-version = '1.0'
            [[packages]]
            name = "click"
            version = "8.1.8"
            [packages.sdist]
            name = "click-8.1.8.tar.gz"
            [[packages.wheels]]
            name = "click-8.1.8-py3-none-any.whl"
            """.trimIndent(),
        )
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(LockfileConsistencyCheck.inspectAll(temp.root))["click"])

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("pyproject.toml", "[project]\ndependencies = [\"click==8.1.8\", \"Click==8.1.8\"]\n")
        put("pylock.toml", "lock-version = \"1.0\"\n[[packages]]\nname = \"click\"\nversion = \"8.1.8\"\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("pylock: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("pyproject.toml", "[project]\ndependencies = [\"click==8.1.8\"]\n")
        put("real.toml", "lock-version = \"1.0\"\n[[packages]]\nname = \"click\"\nversion = \"8.1.8\"\n")
        Files.createSymbolicLink(File(temp.root, "pylock.toml").toPath(), File(temp.root, "real.toml").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
