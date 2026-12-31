package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class BunLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun putBytes(name: String, bytes: ByteArray) =
        File(temp.root, name).apply { parentFile?.mkdirs(); writeBytes(bytes) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.associate { Triple(it.ecosystem, it.section, it.name) to it.status }

    @Test fun comparesRootWorkspaceSpecifiers() {
        put(
            "package.json",
            """
            {
              "dependencies": { "foo": "1.2.3", "diff": "2.0.0", "missing": "3.0.0" },
              "devDependencies": { "dev": "4.5.6" }
            }
            """.trimIndent(),
        )
        put(
            "bun.lock",
            """
            {
              "lockfileVersion": 1,
              "workspaces": {
                "": {
                  "dependencies": {
                    "foo": "1.2.3",
                    "diff": "2.1.0"
                  },
                  "devDependencies": {
                    "dev": "4.5.6"
                  }
                }
              },
              "packages": {
                "foo": ["foo@1.2.3", "", {}, "sha512-abc"]
              }
            }
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s[Triple("bun", "dependencies", "foo")])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, s[Triple("bun", "dependencies", "diff")])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, s[Triple("bun", "dependencies", "missing")])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s[Triple("bun", "devDependencies", "dev")])
        assertFalse(report.rows.any { it.name == "foo" && it.section == "packages" })
        assertTrue(report.notes.any { it.contains("No bun command was executed") })
        assertFalse(report.toString().contains("2.1.0"))
    }

    @Test fun packageJsonWithoutBunLockDoesNotInventBunRows() {
        put("package.json", """{"dependencies":{"foo":"1.0.0"}}""")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.single().startsWith("No supported root manifest"))
        assertFalse(report.rows.any { it.ecosystem == "bun" })
        assertFalse(report.notes.any { it.startsWith("bun:") })
    }

    @Test fun packageJsonWithBunLockIsSupportedManifest() {
        put("package.json", """{"dependencies":{"foo":"1.0.0"}}""")
        put(
            "bun.lock",
            """
            {
              "lockfileVersion": 1,
              "workspaces": {
                "": {
                  "dependencies": { "foo": "1.0.0" }
                }
              }
            }
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
        assertEquals(1, report.rows.count { it.ecosystem == "bun" })
    }

    @Test fun bunLockbOnlyReturnsNoteWithoutRows() {
        put("package.json", """{"dependencies":{"foo":"1.0.0"}}""")
        putBytes("bun.lockb", byteArrayOf(0x1, 0x2, 0x3))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.contains("binary bun.lockb") && it.contains("not compared") })
        assertTrue(report.rows.none { it.ecosystem == "bun" })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun bunLockbPresentWithTextLockIsNotCompared() {
        put("package.json", """{"dependencies":{"foo":"1.0.0"}}""")
        putBytes("bun.lockb", byteArrayOf(0x9))
        put(
            "bun.lock",
            """
            {
              "lockfileVersion": 1,
              "workspaces": { "": { "dependencies": { "foo": "1.0.0" } } }
            }
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)[Triple("bun", "dependencies", "foo")])
        assertTrue(report.notes.any { it.contains("Binary bun.lockb was not compared") })
    }

    @Test fun refusesSymlinkedBunLock() {
        put("package.json", """{"dependencies":{"foo":"1.0.0"}}""")
        val outside = put(
            "outside.lock",
            """
            {
              "lockfileVersion": 1,
              "workspaces": { "": { "dependencies": { "foo": "1.0.0" } } }
            }
            """.trimIndent(),
        )
        Files.createSymbolicLink(File(temp.root, "bun.lock").toPath(), outside.toPath())
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("bun: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "bun" })
    }

    @Test fun acceptsJsoncCommentsAndTrailingCommasInBunLock() {
        put("package.json", """{"dependencies":{"foo":"1.0.0"}}""")
        put(
            "bun.lock",
            """
            {
              // workspace root declarations
              "lockfileVersion": 2,
              "workspaces": {
                "": {
                  /* dependency section */
                  "dependencies": {
                    "foo": "1.0.0",
                  },
                },
              },
              "packages": {},
            }
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)[Triple("bun", "dependencies", "foo")])
    }

    @Test fun duplicateKeysFailClosed() {
        put("package.json", """{"dependencies":{"foo":"1.0.0"}}""")
        put(
            "bun.lock",
            """
            {
              "lockfileVersion": 1,
              "workspaces": {
                "": {
                  "dependencies": { "foo": "1.0.0", "foo": "2.0.0" }
                }
              }
            }
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("bun: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "bun" })
    }
}