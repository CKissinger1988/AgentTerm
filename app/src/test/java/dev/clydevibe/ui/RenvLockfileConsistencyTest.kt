package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class RenvLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "renv" }.associate { it.name to it.status }

    private fun lock(packages: String) = """
        {
          "R": { "Version": "4.3.1" },
          "Packages": {
            $packages
          }
        }
        """.trimIndent()

    @Test fun comparesExactDescriptionPins() {
        put(
            "DESCRIPTION",
            """
            Package: demo
            Version: 0.0.1
            Depends: R (>= 4.0)
            Imports: matchpkg (== 1.2.3),
              diffpkg (==2.0.0),
              missingpkg (== 3.0.0),
              rangepkg (>= 1.0),
              barepkg,
              BioCpkg (== 3.18),
              hyphenpkg (== 1.2-3)
            Suggests: ignore.me
            LinkingTo: cpp11 (== 0.4.6)
            """.trimIndent(),
        )
        put(
            "renv.lock",
            lock(
                """
                "matchpkg": { "Package": "matchpkg", "Version": "1.2.3" },
                "diffpkg": { "Package": "diffpkg", "Version": "9.9.9" },
                "rangepkg": { "Package": "rangepkg", "Version": "1.4.0" },
                "barepkg": { "Package": "barepkg", "Version": "1.0.0" },
                "BioCpkg": { "Package": "BioCpkg", "Version": "3.18", "Source": "Bioconductor" },
                "hyphenpkg": { "Package": "hyphenpkg", "Version": "1.2-3" },
                "cpp11": { "Package": "cpp11", "Version": "0.4.6" },
                "lockonly": { "Package": "lockonly", "Version": "0.14.0-69", "Source": "GitHub" }
                """.trimIndent(),
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["matchpkg"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["diffpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missingpkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["rangepkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["barepkg"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["BioCpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["hyphenpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["cpp11"])
        assertFalse(statuses.containsKey("lockonly"))
        assertFalse(statuses.containsKey("R"))
        assertTrue(report.notes.any { it.contains("No R, renv, or package manager command was executed") })
    }

    @Test fun descriptionWithRenvLockIsSupportedManifest() {
        put("DESCRIPTION", "Package: demo\nImports: digest (== 0.6.33)\n")
        put("renv.lock", lock(""""digest": { "Package": "digest", "Version": "0.6.33" }"""))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
        assertEquals(1, report.rows.count { it.ecosystem == "renv" })
    }

    @Test fun missingDescriptionProducesNoteOnly() {
        put("renv.lock", lock(""""digest": { "Package": "digest", "Version": "0.6.33" }"""))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.rows.none { it.ecosystem == "renv" })
        assertTrue(report.notes.any { it == "renv: no DESCRIPTION present." })
    }

    @Test fun duplicateNamesSymlinkAndMalformedLockFailClosed() {
        put(
            "DESCRIPTION",
            """
            Package: demo
            Depends: dup (== 1.0.0)
            Imports: dup (== 1.0.0)
            """.trimIndent(),
        )
        put("renv.lock", lock(""""dup": { "Package": "dup", "Version": "1.0.0" }"""))
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("renv: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put(
            "DESCRIPTION",
            """
            Package: demo
            Imports: first (== 1.0.0)
            Imports: second (== 1.0.0)
            """.trimIndent(),
        )
        put("renv.lock", lock(""""first": { "Package": "first", "Version": "1.0.0" }, "second": { "Package": "second", "Version": "1.0.0" }"""))
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("DESCRIPTION", "Package: demo\nImports: keyed (== 1.0.0)\n")
        put("renv.lock", lock(""""wrong": { "Package": "keyed", "Version": "1.0.0" }"""))
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("DESCRIPTION", "Package: demo\nImports: dupjson (== 1.0.0)\n")
        put(
            "renv.lock",
            """
            {
              "Packages": {
                "dupjson": { "Package": "dupjson", "Version": "1.0.0" },
                "dupjson": { "Package": "dupjson", "Version": "1.0.1" }
              }
            }
            """.trimIndent(),
        )
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("DESCRIPTION", "Package: demo\nImports: linked (== 1.0.0)\n")
        put("real.lock", lock(""""linked": { "Package": "linked", "Version": "1.0.0" }"""))
        Files.createSymbolicLink(File(temp.root, "renv.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
