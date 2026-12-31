package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class PackratLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "Packrat" }.associate { it.name to it.status }

    private fun lock(packages: String) =
        "PackratFormat: 1.4\nPackratVersion: 0.4.8.1\nRVersion: 3.3.3\nRepos: CRAN=https://cloud.r-project.org/\n\n" +
            packages.trim() + "\n"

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
              hyphenpkg (== 1.2-3)
            Suggests: ignore.me
            LinkingTo: cpp11 (== 0.4.6)
            """.trimIndent(),
        )
        put(
            "packrat/packrat.lock",
            lock(
                """
                Package: matchpkg
                Source: CRAN
                Version: 1.2.3
                Hash: aaa

                Package: diffpkg
                Source: CRAN
                Version: 9.9.9
                Hash: bbb

                Package: rangepkg
                Source: CRAN
                Version: 1.4.0
                Hash: ccc

                Package: barepkg
                Source: CRAN
                Version: 1.0.0
                Hash: ddd

                Package: hyphenpkg
                Source: github
                Version: 1.2-3
                Hash: eee
                GithubRepo: hyphenpkg
                GithubUsername: example
                GithubRef: master
                GithubSha1: 0123456789abcdef0123456789abcdef01234567

                Package: cpp11
                Source: CRAN
                Version: 0.4.6
                Hash: fff
                Requires: digest,
                    rlang

                Package: lockonly
                Source: CRAN
                Version: 0.14.0-69
                Hash: ggg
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
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["hyphenpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["cpp11"])
        assertFalse(statuses.containsKey("lockonly"))
        assertFalse(statuses.containsKey("R"))
        assertTrue(report.notes.any { it.contains("No R, Packrat, or package manager command was executed") })
    }

    @Test fun descriptionWithPackratLockIsSupportedManifest() {
        put("DESCRIPTION", "Package: demo\nImports: digest (== 0.6.33)\n")
        put("packrat/packrat.lock", lock("Package: digest\nSource: CRAN\nVersion: 0.6.33\nHash: aaa\n"))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
        assertEquals(1, report.rows.count { it.ecosystem == "Packrat" })
    }

    @Test fun missingDescriptionProducesNoteOnly() {
        put("packrat/packrat.lock", lock("Package: digest\nSource: CRAN\nVersion: 0.6.33\nHash: aaa\n"))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.rows.none { it.ecosystem == "Packrat" })
        assertTrue(report.notes.any { it == "Packrat: no DESCRIPTION present." })
    }

    @Test fun duplicateRecordsSymlinkAndMalformedLockFailClosed() {
        put("DESCRIPTION", "Package: demo\nImports: dup (== 1.0.0)\n")
        put(
            "packrat/packrat.lock",
            lock(
                """
                Package: dup
                Version: 1.0.0

                Package: dup
                Version: 1.0.1
                """.trimIndent(),
            ),
        )
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("Packrat: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("DESCRIPTION", "Package: demo\nImports: keyed (== 1.0.0)\n")
        put("packrat/packrat.lock", lock("Package: keyed\nSource: CRAN\nHash: aaa\n"))
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("DESCRIPTION", "Package: demo\nImports: formatpkg (== 1.0.0)\n")
        put("packrat/packrat.lock", "PackratFormat: 2.0\n\nPackage: formatpkg\nVersion: 1.0.0\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("DESCRIPTION", "Package: demo\nImports: linked (== 1.0.0)\n")
        put("real.lock", lock("Package: linked\nSource: CRAN\nVersion: 1.0.0\nHash: aaa\n"))
        File(temp.root, "packrat").mkdirs()
        Files.createSymbolicLink(File(temp.root, "packrat/packrat.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("DESCRIPTION", "Package: demo\nImports: linkeddir (== 1.0.0)\n")
        val outside = File(temp.root, "outside").apply { mkdirs() }
        File(outside, "packrat.lock").writeText(lock("Package: linkeddir\nSource: CRAN\nVersion: 1.0.0\nHash: aaa\n"))
        Files.createSymbolicLink(File(temp.root, "packrat").toPath(), outside.toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
