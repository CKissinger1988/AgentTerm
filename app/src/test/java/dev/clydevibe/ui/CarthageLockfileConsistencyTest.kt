package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class CarthageLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "Carthage" }.associate { it.name to it.status }

    @Test fun comparesExactCartfileDeclarations() {
        put(
            "Cartfile",
            """
            platform :ios, '15.0'
            github "match/repo" == 1.2.3
            github "different/repo" == 1.0.0
            github "missing/repo" == 2.0.0
            github "range/repo" ~> 1.0
            git "https://example.com/commit.git" "abc123"
            """.trimIndent(),
        )
        put(
            "Cartfile.resolved",
            """
            github "match/repo" "1.2.3"
            github "different/repo" "9.9.9"
            github "range/repo" "1.5.0"
            github "lock-only/repo" "1.0.0"
            git "https://example.com/commit.git" "deadbeef"
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["match/repo"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, s["different/repo"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, s["missing/repo"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["range/repo"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["https://example.com/commit"])
        assertFalse(report.rows.any { it.name == "lock-only/repo" })
        assertTrue(report.notes.any { it.contains("No carthage command was executed") })
        assertFalse(report.toString().contains("9.9.9"))
    }

    @Test fun commentsAndIgnoredPlatform() {
        put(
            "Cartfile",
            """
            # header
            github "match/repo" == 1.2.3 # pinned
            """.trimIndent(),
        )
        put(
            "Cartfile.resolved",
            """
            github "match/repo" "1.2.3"
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)["match/repo"])
    }

    @Test fun duplicateCartfileIdentityFailsClosed() {
        put(
            "Cartfile",
            """
            github "dup/repo" == 1.0.0
            github "dup/repo" == 1.0.1
            """.trimIndent(),
        )
        put("Cartfile.resolved", "github \"dup/repo\" \"1.0.0\"")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Carthage: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Carthage" })
    }

    @Test fun duplicateResolvedIdentityFailsClosed() {
        put("Cartfile", "github \"dup/repo\" == 1.0.0")
        put(
            "Cartfile.resolved",
            """
            github "dup/repo" "1.0.0"
            github "dup/repo" "1.0.1"
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Carthage: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Carthage" })
    }

    @Test fun symlinkedLockFailsClosed() {
        put("Cartfile", "github \"match/repo\" == 1.2.3")
        val target = File(temp.root, "Cartfile.resolved.target")
        target.writeText("github \"match/repo\" \"1.2.3\"")
        Files.createSymbolicLink(File(temp.root, "Cartfile.resolved").toPath(), target.toPath())
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Carthage: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Carthage" })
    }

    @Test fun absentResolvedDoesNotRunCheck() {
        put("Cartfile", """github "match/repo" == 1.2.3""")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.single().startsWith("No supported root manifest"))
        assertTrue(report.rows.none { it.ecosystem == "Carthage" })
    }

    @Test fun gitUrlNormalizationMatchesResolved() {
        put("Cartfile", """git "https://Example.com/Repo.git/" == 3.4.5""")
        put("Cartfile.resolved", "git \"https://example.com/repo\" \"3.4.5\"")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)["https://example.com/repo"])
    }

    @Test fun unquotedAndBuildMetadataStayBounded() {
        put(
            "Cartfile",
            """
            github unquoted/repo == 1.2.3
            github "meta/repo" == 1.2.3-rc.1+build.5
            binary "https://example.com/framework.json" == 2.0.0
            """.trimIndent(),
        )
        put(
            "Cartfile.resolved",
            """
            github "unquoted/repo" "1.2.3"
            github "meta/repo" "1.2.3-rc.1+build.5"
            binary "https://example.com/framework.json" "2.0.0"
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["unquoted/repo"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["meta/repo"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["https://example.com/framework.json"])
    }

    @Test fun missingCartfileNotesWithoutRows() {
        put("Cartfile.resolved", "github \"match/repo\" \"1.2.3\"")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it == "Carthage: no Cartfile present." })
        assertTrue(report.rows.none { it.ecosystem == "Carthage" })
    }
}
