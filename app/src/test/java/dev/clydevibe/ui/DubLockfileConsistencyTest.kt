package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class DubLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "DUB" }.associate { it.name to it.status }

    @Test fun comparesExactAndBareDependencyPins() {
        put(
            "dub.json",
            """
            {
              "name": "demo",
              "dependencies": {
                "matchpkg": "1.2.3",
                "equalpkg": "==2.0.0",
                "objectpkg": { "version": "3.1.0", "optional": true },
                "diffpkg": "==4.0.0",
                "missingpkg": "5.0.0",
                "rangepkg": "~>1.0.0",
                "caretpkg": "^1.2.3",
                "branchpkg": "~master",
                "pathpkg": { "path": "../pathpkg" },
                "dcd:dsymbol": "0.16.2",
                "buildpkg": "1.0.5+3.0.8"
              }
            }
            """.trimIndent(),
        )
        put(
            "dub.selections.json",
            """
            {
              "fileVersion": 1,
              "versions": {
                "matchpkg": "1.2.3",
                "equalpkg": "2.0.0",
                "objectpkg": { "version": "3.1.0" },
                "diffpkg": "9.9.9",
                "rangepkg": "1.4.0",
                "caretpkg": "1.2.3",
                "branchpkg": "~master",
                "pathpkg": { "path": "../pathpkg" },
                "dcd": "0.16.2",
                "buildpkg": "1.0.5+3.0.8",
                "lockonly": "0.1.0"
              }
            }
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["matchpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["equalpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["objectpkg"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["diffpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missingpkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["rangepkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["caretpkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["branchpkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["pathpkg"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["dcd:dsymbol"])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["buildpkg"])
        assertFalse(statuses.containsKey("lockonly"))
        assertTrue(report.notes.any { it.contains("No dub command was executed") })
    }

    @Test fun dubJsonWithSelectionsIsSupportedManifest() {
        put("dub.json", """{ "dependencies": { "requests": "1.0.0" } }""")
        put("dub.selections.json", """{ "fileVersion": 1, "versions": { "requests": "1.0.0" } }""")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
        assertEquals(1, report.rows.count { it.ecosystem == "DUB" })
    }

    @Test fun missingManifestAndSdlProduceNotesOnly() {
        put("dub.selections.json", """{ "fileVersion": 1, "versions": { "requests": "1.0.0" } }""")
        val missing = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(missing.rows.none { it.ecosystem == "DUB" })
        assertTrue(missing.notes.any { it == "DUB: no dub.json present." })

        put("dub.sdl", "name \"demo\"\n")
        val sdl = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(sdl.rows.none { it.ecosystem == "DUB" })
        assertTrue(sdl.notes.any { it == "DUB: dub.sdl is not compared; no rows were produced." })
    }

    @Test fun repositorySelectionStaysUnchecked() {
        put("dub.json", """{ "dependencies": { "fromgit": "==1.0.0" } }""")
        put(
            "dub.selections.json",
            """{ "fileVersion": 1, "versions": { "fromgit": { "repository": "git+https://example.invalid/fromgit.git", "version": "abc123" } } }""",
        )
        assertEquals(
            LockfileConsistencyCheck.Status.UNCHECKED,
            statuses(LockfileConsistencyCheck.inspectAll(temp.root))["fromgit"],
        )
    }

    @Test fun duplicatesSymlinkAndUnsupportedVersionFailClosed() {
        put("dub.json", """{ "dependencies": { "dup": "1.0.0" } }""")
        put("dub.selections.json", """{ "fileVersion": 1, "versions": { "dup": "1.0.0", "dup": "1.0.1" } }""")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("DUB: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("dub.json", """{ "dependencies": { "linked": "1.0.0" } }""")
        put("real.json", """{ "fileVersion": 1, "versions": { "linked": "1.0.0" } }""")
        Files.createSymbolicLink(File(temp.root, "dub.selections.json").toPath(), File(temp.root, "real.json").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("dub.json", """{ "dependencies": { "broken": "1.0.0" } }""")
        put("dub.selections.json", """{ "fileVersion": 2, "versions": { "broken": "1.0.0" } }""")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("dub.json", """{ "dependencies": { "both": "1.0.0" } }""")
        put("dub.sdl", "name \"demo\"\n")
        put("dub.selections.json", """{ "fileVersion": 1, "versions": { "both": "1.0.0" } }""")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
