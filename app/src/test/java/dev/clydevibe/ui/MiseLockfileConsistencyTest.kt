package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class MiseLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "mise" }.associate { it.name to it.status }

    @Test fun comparesExactMisePins() {
        put(
            "mise.toml",
            """
            [tools]
            match = "1.2.3"
            diff = "1.0.0"
            prefix = "24"
            missing = "2.0.0"
            latest = "latest"
            quoted = { version = "3.1.0", lazy = true }
            "aqua:example/tool" = "4.5.6"
            """.trimIndent() + "\n",
        )
        put(
            "mise.lock",
            """
            lockfile_version = 5
            [[tools.match]]
            version = "1.2.3"
            backend = "core:match"
            specifiers = ["1.2.3"]
            [tools.match."platforms.linux-x64"]
            checksum = "sha256:abc"
            [[tools.diff]]
            version = "1.0.1"
            [[tools.prefix]]
            version = "24.1.0"
            specifiers = ["24"]
            [[tools.latest]]
            version = "9.9.9"
            [[tools.quoted]]
            version = "3.1.0"
            [[tools."aqua:example/tool"]]
            version = "4.5.6"
            [[tools.lockonly]]
            version = "8.0.0"
            """.trimIndent() + "\n",
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["match"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["diff"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["prefix"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missing"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["latest"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["quoted"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["aqua:example/tool"])
        assertFalse(statuses.containsKey("lockonly"))
        assertTrue(report.notes.any { it.contains("No mise or package manager command was executed") })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun dottedManifestPlatformsAndConflicts() {
        put(".mise.toml", "[tools]\nnode = \"20.11.0\"\npython = \"3.12.1\"\n")
        put(
            "mise.lock",
            """
            [[tools.node]]
            version = "20.11.0"
            [[tools.node]]
            version = "20.11.0"
            [[tools.python]]
            version = "3.12.1"
            unsupported_platforms = [
              "linux-arm64",
            ]
            [[tools.python]]
            version = "3.12.2"
            """.trimIndent() + "\n",
        )
        val statuses = statuses(LockfileConsistencyCheck.inspectAll(temp.root))
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["node"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["python"])
    }

    @Test fun overridesDuplicatesAndMalformedLocksFailClosed() {
        put("mise.toml", "[tools]\nnode = \"20.11.0\"\n")
        put(".mise.toml", "[tools]\nnode = \"20.11.0\"\n")
        put("mise.lock", "[[tools.node]]\nversion = \"20.11.0\"\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("mise: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("mise.toml", "[tools]\nnode = \"20.11.0\"\n")
        put("mise.local.toml", "[tools]\nnode = \"22.0.0\"\n")
        put("mise.lock", "[[tools.node]]\nversion = \"20.11.0\"\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("mise.toml", "[tools]\nnode = \"20.11.0\"\nnode = \"20.11.0\"\n")
        put("mise.lock", "[[tools.node]]\nversion = \"20.11.0\"\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("mise.toml", "[tools]\nnode = \"20.11.0\"\n")
        put("mise.lock", "lockfile_version = 9\n[[tools.node]]\nversion = \"20.11.0\"\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("mise.toml", "[tools]\nnode = \"20.11.0\"\n")
        put("real.lock", "[[tools.node]]\nversion = \"20.11.0\"\n")
        Files.createSymbolicLink(File(temp.root, "mise.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }

    @Test fun missingManifestDoesNotInventRows() {
        put("mise.lock", "[[tools.node]]\nversion = \"20.11.0\"\n")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(statuses(report).isEmpty())
        assertTrue(report.notes.any { it.startsWith("mise: no mise.toml present") })
    }
}
