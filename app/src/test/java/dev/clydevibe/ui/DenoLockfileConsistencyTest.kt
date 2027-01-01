package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class DenoLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "Deno" }.associate { it.name to it.status }

    @Test fun comparesExactImports() {
        put(
            "deno.json",
            """
            {
              "imports": {
                "match": "jsr:@std/path@1.0.8",
                "different": "npm:chalk@5.6.2",
                "missing": "npm:ms@2.1.3",
                "range": "jsr:@std/assert@^1.0.0",
                "local": "./local.ts"
              }
            }
            """.trimIndent(),
        )
        put(
            "deno.lock",
            """
            {
              "version": "5",
              "specifiers": {
                "jsr:@std/path@1.0.8": "1.0.8",
                "npm:chalk@5.6.2": "5.6.3",
                "jsr:@std/assert@^1.0.0": "1.0.4",
                "npm:lock-only@1.0.0": "1.0.0"
              }
            }
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["match"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, s["different"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, s["missing"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["range"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["local"])
        assertFalse(report.rows.any { it.name == "lock-only" })
        assertTrue(report.notes.any { it.contains("No deno command was executed") })
        assertFalse(report.toString().contains("5.6.3"))
    }

    @Test fun versionThreeLockUsesPackageSpecifiers() {
        put("deno.json", """{"imports":{"path":"jsr:@std/path@1.0.8"}}""")
        put(
            "deno.lock",
            """
            {
              "version": "3",
              "packages": {
                "specifiers": {
                  "jsr:@std/path@1.0.8": "jsr:@std/path@1.0.8"
                }
              }
            }
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)["path"])
    }

    @Test fun jsoncCommentsAndTrailingCommasCompare() {
        put(
            "deno.jsonc",
            """
            {
              // pinned
              "imports": {
                "path": "jsr:@std/path@1.0.8",
              },
            }
            """.trimIndent(),
        )
        put(
            "deno.lock",
            """{"version":"4","specifiers":{"jsr:@std/path@1.0.8":"1.0.8"}}""",
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)["path"])
    }

    @Test fun workspaceManifestFailsClosed() {
        put("deno.json", """{"workspace":["./pkg"],"imports":{"path":"jsr:@std/path@1.0.8"}}""")
        put("deno.lock", """{"version":"5","specifiers":{"jsr:@std/path@1.0.8":"1.0.8"}}""")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Deno: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Deno" })
    }

    @Test fun bothConfigFilesFailClosed() {
        put("deno.json", """{"imports":{"path":"jsr:@std/path@1.0.8"}}""")
        put("deno.jsonc", """{"imports":{"path":"jsr:@std/path@1.0.8"}}""")
        put("deno.lock", """{"version":"5","specifiers":{"jsr:@std/path@1.0.8":"1.0.8"}}""")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Deno: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Deno" })
    }

    @Test fun customLockPathFailsClosed() {
        put("deno.json", """{"lock":{"path":"deps.lock"},"imports":{"path":"jsr:@std/path@1.0.8"}}""")
        put("deno.lock", """{"version":"5","specifiers":{"jsr:@std/path@1.0.8":"1.0.8"}}""")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Deno: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Deno" })
    }

    @Test fun symlinkedLockFailsClosed() {
        put("deno.json", """{"imports":{"path":"jsr:@std/path@1.0.8"}}""")
        val target = File(temp.root, "deno.lock.target")
        target.writeText("""{"version":"5","specifiers":{"jsr:@std/path@1.0.8":"1.0.8"}}""")
        Files.createSymbolicLink(File(temp.root, "deno.lock").toPath(), target.toPath())
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Deno: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Deno" })
    }

    @Test fun absentLockDoesNotRunCheck() {
        put("deno.json", """{"imports":{"path":"jsr:@std/path@1.0.8"}}""")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.single().startsWith("No supported root manifest"))
        assertTrue(report.rows.none { it.ecosystem == "Deno" })
    }

    @Test fun booleanLockSettingAndBuildMetadataCompare() {
        put("deno.json", """{"lock":true,"imports":{"pkg":"npm:demo@1.2.3-beta.1+build.2"}}""")
        put("deno.lock", """{"version":"5","specifiers":{"npm:demo@1.2.3-beta.1+build.2":"1.2.3-beta.1+build.2"}}""")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)["pkg"])
    }

    @Test fun scopedNpmExactPinMatches() {
        put("deno.json", """{"imports":{"pkg":"npm:@scope/name@1.2.3"}}""")
        put("deno.lock", """{"version":"5","specifiers":{"npm:@scope/name@1.2.3":"1.2.3"}}""")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)["pkg"])
    }
}
