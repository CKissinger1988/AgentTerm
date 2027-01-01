package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class CondaLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "conda-lock" }.associate { it.name to it.status }

    private fun lock(vararg packages: String) = buildString {
        append("metadata:\n  channels:\n  - url: conda-forge\npackage:\n")
        packages.forEach { append(it) }
        append("version: 1\n")
    }

    private fun pkg(name: String, version: String, manager: String = "conda", platform: String = "linux-64") =
        "- category: main\n  manager: $manager\n  name: $name\n  platform: $platform\n  version: $version\n"

    @Test fun comparesExactCondaAndPipPins() {
        put(
            "environment.yml",
            """
            channels:
              - conda-forge
            dependencies:
              - matchpkg==1.2.3
              - diffpkg==2.0.0
              - missingpkg==3.0.0
              - barepkg
              - prefixpkg=1.4
              - rangepkg>=1.0
              - conda-forge::channelpkg==4.5.6
              - pip:
                - Match_Pip==9.9.9
                - bare-pip
            """.trimIndent() + "\n",
        )
        put(
            "conda-lock.yml",
            lock(
                pkg("matchpkg", "1.2.3"),
                pkg("diffpkg", "9.9.9"),
                pkg("barepkg", "'1.4.0'"),
                pkg("prefixpkg", "1.4.2"),
                pkg("rangepkg", "1.1.0"),
                pkg("channelpkg", "4.5.6"),
                pkg("match-pip", "9.9.9", "pip"),
                pkg("bare-pip", "1.0.0", "pip"),
                pkg("lockonly", "1.0.0"),
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["matchpkg"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["diffpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missingpkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["barepkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["prefixpkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["rangepkg"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["channelpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["match-pip"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["bare-pip"])
        assertFalse(statuses.containsKey("lockonly"))
        assertTrue(report.notes.any { it.contains("No conda, conda-lock, or package manager command was executed") })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun malformedLockDuplicateConflictAndSymlinkFailClosed() {
        put("environment.yml", "dependencies:\n  - zlib\n")
        put("conda-lock.yml", "package:\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("conda-lock: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("environment.yml", "dependencies:\n  - zlib\n  - zlib\n")
        put("conda-lock.yml", lock(pkg("zlib", "1.2.11")))
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("environment.yml", "dependencies:\n  - zlib==1.2.11\n")
        put(
            "conda-lock.yml",
            lock(
                pkg("zlib", "1.2.11", platform = "linux-64"),
                pkg("zlib", "1.2.12", platform = "osx-64"),
            ),
        )
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("environment.yml", "dependencies:\n  - zlib\n")
        put("real-lock.yml", lock(pkg("zlib", "1.2.11")))
        Files.createSymbolicLink(File(temp.root, "conda-lock.yml").toPath(), File(temp.root, "real-lock.yml").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("environment.yml", "dependencies:\n  - zlib\n")
        put("environment.yaml", "dependencies:\n  - zlib\n")
        put("conda-lock.yml", lock(pkg("zlib", "1.2.11")))
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
