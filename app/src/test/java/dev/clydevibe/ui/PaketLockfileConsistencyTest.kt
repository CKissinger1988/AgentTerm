package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class PaketLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "Paket" }.associate { it.name to it.status }

    @Test fun comparesExactNugetDeclarations() {
        put(
            "paket.dependencies",
            """
            source https://api.nuget.org/v3/index.json
            nuget Match.Package 1.2.3
            nuget Different.Package == 2.0.0
            nuget Missing.Package 3.0.0
            nuget Range.Package ~> 1.0
            github owner/repo
            """.trimIndent(),
        )
        put(
            "paket.lock",
            """
            NUGET
              remote: https://api.nuget.org/v3/index.json
                Match.Package (1.2.3)
                Different.Package (9.9.9)
                Range.Package (1.5.0)
                LockOnly.Package (1.0.0)
            GITHUB
                owner/repo defunct
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["Match.Package"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, s["Different.Package"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, s["Missing.Package"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["Range.Package"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["owner/repo"])
        assertFalse(report.rows.any { it.name == "LockOnly.Package" })
        assertTrue(report.notes.any { it.contains("No paket command was executed") })
        assertFalse(report.toString().contains("9.9.9"))
    }

    @Test fun prereleaseAndBuildMetadata() {
        put("paket.dependencies", """nuget Meta.Package 1.2.3-rc.1+build.5""")
        put("paket.lock", """
            NUGET
                Meta.Package (1.2.3-rc.1+build.5)
            """.trimIndent())
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)["Meta.Package"])
    }

    @Test fun commentsAndIgnoredDirectives() {
        put(
            "paket.dependencies",
            """
            // header
            framework: net6.0
            nuget Match.Package 1.0.0 // pinned
            """.trimIndent(),
        )
        put("paket.lock", """
            NUGET
                Match.Package (1.0.0)
            """.trimIndent())
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)["Match.Package"])
    }

    @Test fun duplicateDependencyIdentityFailsClosed() {
        put(
            "paket.dependencies",
            """
            nuget Dup.Package 1.0.0
            nuget dup.package 1.0.1
            """.trimIndent(),
        )
        put("paket.lock", """
            NUGET
                Dup.Package (1.0.0)
            """.trimIndent())
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Paket: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Paket" })
    }

    @Test fun duplicateLockIdentityFailsClosed() {
        put("paket.dependencies", "nuget Dup.Package 1.0.0")
        put(
            "paket.lock",
            """
            NUGET
                Dup.Package (1.0.0)
                dup.package (1.0.1)
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Paket: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Paket" })
    }

    @Test fun symlinkedLockFailsClosed() {
        put("paket.dependencies", "nuget Match.Package 1.2.3")
        val target = File(temp.root, "paket.lock.target")
        target.writeText("""
            NUGET
                Match.Package (1.2.3)
            """.trimIndent())
        Files.createSymbolicLink(File(temp.root, "paket.lock").toPath(), target.toPath())
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Paket: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Paket" })
    }

    @Test fun absentLockDoesNotRunCheck() {
        put("paket.dependencies", "nuget Match.Package 1.2.3")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.single().startsWith("No supported root manifest"))
        assertTrue(report.rows.none { it.ecosystem == "Paket" })
    }

    @Test fun missingDependenciesNotesWithoutRows() {
        put("paket.lock", """
            NUGET
                Match.Package (1.2.3)
            """.trimIndent())
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it == "Paket: no paket.dependencies present." })
        assertTrue(report.rows.none { it.ecosystem == "Paket" })
    }

    @Test fun lockRestrictionSuffixAndNonExactLockVersion() {
        put("paket.dependencies", """
            nuget Exact.Package 1.0.0
            nuget RangeLock.Package 2.0.0
            """.trimIndent())
        put(
            "paket.lock",
            """
            NUGET
                Exact.Package (1.0.0) - restriction: something
                RangeLock.Package (>= 2.0.0)
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["Exact.Package"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["RangeLock.Package"])
    }

    @Test fun nestedConstraintIsNotAPackageAndSingleComponentStaysUnchecked() {
        put("paket.dependencies", """
            nuget Parent.Package 1.0.0
            nuget Loose.Package 2
            """.trimIndent())
        put("paket.lock", """
            NUGET
              remote: https://api.nuget.org/v3/index.json
                Parent.Package (1.0.0)
                  Child.Package (>= 1.0.0)
            """.trimIndent())
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["Parent.Package"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["Loose.Package"])
        assertFalse(report.rows.any { it.name == "Child.Package" })
    }

    @Test fun groupSectionAndMalformedLockLineFailClosed() {
        put("paket.dependencies", "group Main\nnuget Match.Package 1.0.0")
        put("paket.lock", "NUGET\n    Match.Package (1.0.0)\n")
        val grouped = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(grouped.notes.any { it.startsWith("Paket: comparison unavailable") })
        temp.root.resolve("paket.dependencies").writeText("nuget Match.Package 1.0.0")
        temp.root.resolve("paket.lock").writeText("NUGET\n    not a package line\n")
        val malformed = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(malformed.notes.any { it.startsWith("Paket: comparison unavailable") })
        assertTrue(malformed.rows.none { it.ecosystem == "Paket" })
    }
}