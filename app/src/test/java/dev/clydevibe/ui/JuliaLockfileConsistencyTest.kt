package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class JuliaLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "Julia" }.associate { it.name to it.status }

    @Test fun comparesExactCompatPins() {
        put(
            "Project.toml",
            """
            name = "Demo"
            uuid = "11111111-1111-1111-1111-111111111111"
            version = "0.1.0"

            authors = [
              "Example Author",
            ]

            [deps]
            MatchPkg = "22222222-2222-2222-2222-222222222222"
            DifferentPkg = "33333333-3333-3333-3333-333333333333"
            MissingPkg = "44444444-4444-4444-4444-444444444444"
            RangePkg = "55555555-5555-5555-5555-555555555555"
            UuidPkg = "77777777-7777-7777-7777-777777777777"

            [compat]
            MatchPkg = "=1.2.3"
            DifferentPkg = "=2.0.0"
            MissingPkg = "=3.0.0"
            RangePkg = "1.0"
            UuidPkg = "=4.0.0"
            julia = "1.10"
            """.trimIndent(),
        )
        put(
            "Manifest.toml",
            """
            julia_version = "1.10.0"
            manifest_format = "2.1"
            project_hash = "abc"

            [registries.General]
            uuid = "23338594-aafe-5451-b93e-139f81909106"
            url = "https://github.com/JuliaRegistries/General.git"

            [[deps.MatchPkg]]
            deps = [
              "RangePkg",
            ]
            registries = "General"
            uuid = "22222222-2222-2222-2222-222222222222"
            version = "1.2.3"

            [[deps.DifferentPkg]]
            uuid = "33333333-3333-3333-3333-333333333333"
            version = "9.9.9"
            path = /tmp/DifferentPkg

            [[deps.RangePkg]]
            uuid = "55555555-5555-5555-5555-555555555555"
            version = "1.4.0"

            [[deps.UuidPkg]]
            uuid = "88888888-8888-8888-8888-888888888888"
            version = "4.0.0"

            [[deps.LockOnly]]
            uuid = "66666666-6666-6666-6666-666666666666"
            version = "1.0.0"
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["MatchPkg"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["DifferentPkg"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["MissingPkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["RangePkg"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["UuidPkg"])
        assertFalse(statuses.containsKey("LockOnly"))
        assertTrue(report.notes.any { it.contains("does not prove an instantiated environment") })
    }

    @Test fun duplicatesSymlinkVersionedManifestAndMalformedFailClosed() {
        put("Project.toml", "[deps]\nDup = \"11111111-1111-1111-1111-111111111111\"\nDup = \"22222222-2222-2222-2222-222222222222\"\n")
        put("Manifest.toml", "manifest_format = \"2.0\"\n[[deps.Dup]]\nuuid = \"11111111-1111-1111-1111-111111111111\"\nversion = \"1.0.0\"\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("Project.toml", "[deps]\nLinked = \"11111111-1111-1111-1111-111111111111\"\n[compat]\nLinked = \"=1.0.0\"\n")
        put("real.toml", "manifest_format = \"2.0\"\n[[deps.Linked]]\nuuid = \"11111111-1111-1111-1111-111111111111\"\nversion = \"1.0.0\"\n")
        Files.createSymbolicLink(File(temp.root, "Manifest.toml").toPath(), File(temp.root, "real.toml").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("Project.toml", "[deps]\nChild = \"11111111-1111-1111-1111-111111111111\"\n[compat]\nChild = \"=1.0.0\"\n")
        put("Manifest.toml", "manifest_format = \"2.0\"\n[[deps.Child]]\nuuid = \"11111111-1111-1111-1111-111111111111\"\nversion = \"1.0.0\"\n")
        put("Manifest-v1.10.toml", "manifest_format = \"2.0\"\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("Project.toml", "[deps]\nBroken = \"11111111-1111-1111-1111-111111111111\"\n")
        put("Manifest.toml", "manifest_format = \"2.0\"\n[[deps.Broken]]\nuuid = \"11111111-1111-1111-1111-111111111111\"\nmystery = \"yes\"\n")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }

    @Test fun missingProjectAndAbsentManifestStayQuiet() {
        put("Manifest.toml", "manifest_format = \"2.0\"\n[[deps.Child]]\nversion = \"1.0.0\"\n")
        val missing = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(missing.rows.none { it.ecosystem == "Julia" })
        assertTrue(missing.notes.any { it.contains("no Project.toml") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("Project.toml", "[deps]\nChild = \"1\"\n[compat]\nChild = \"=1.0.0\"\n")
        val absent = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(absent.rows.none { it.ecosystem == "Julia" })
    }
}
