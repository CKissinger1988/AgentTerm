package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class YarnBerryLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.associate { Triple(it.ecosystem, it.section, it.name) to it.status }

    private fun berryLock(entries: String) = buildString {
        appendLine("__metadata:")
        appendLine("  version: 6")
        appendLine("  cacheKey: 8")
        appendLine()
        appendLine(entries.trim())
    }

    @Test fun matchesNpmDescriptorSpecifier() {
        put("package.json", """{"dependencies":{"foo":"1.0.0","@scope/pkg":"^2.0.0"}}""")
        put(
            "yarn.lock",
            berryLock(
                """
                "foo@npm:1.0.0":
                  version: 1.0.0

                "@scope/pkg@npm:^2.0.0":
                  version: 2.0.0
                """.trimIndent(),
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s[Triple("yarn", "dependencies", "foo")])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s[Triple("yarn", "dependencies", "@scope/pkg")])
        assertTrue(report.notes.any { it.contains("No yarn command was executed") })
    }

    @Test fun differentSpecifierWhenNameExists() {
        put("package.json", """{"dependencies":{"foo":"1.0.0"}}""")
        put(
            "yarn.lock",
            berryLock(
                """
                "foo@npm:2.0.0":
                  version: 2.0.0
                """.trimIndent(),
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(
            LockfileConsistencyCheck.Status.DIFFERENT,
            statuses(report)[Triple("yarn", "dependencies", "foo")],
        )
    }

    @Test fun missingPackageWhenDescriptorAbsent() {
        put("package.json", """{"dependencies":{"missing":"3.0.0"}}""")
        put(
            "yarn.lock",
            berryLock(
                """
                "other@npm:1.0.0":
                  version: 1.0.0
                """.trimIndent(),
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(
            LockfileConsistencyCheck.Status.MISSING_FROM_LOCK,
            statuses(report)[Triple("yarn", "dependencies", "missing")],
        )
    }

    @Test fun workspaceAndFileSpecifiersRemainUnchecked() {
        put(
            "package.json",
            """
            {
              "dependencies": {
                "linked": "workspace:*",
                "local": "file:./pkg"
              }
            }
            """.trimIndent(),
        )
        put(
            "yarn.lock",
            berryLock(
                """
                "linked@workspace:.":
                  version: 0.0.0-use.workspace-0

                "local@file:./pkg":
                  version: 0.0.0
                """.trimIndent(),
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s[Triple("yarn", "dependencies", "linked")])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s[Triple("yarn", "dependencies", "local")])
    }

    @Test fun classicLockStillUsesClassicPath() {
        put("package.json", """{"dependencies":{"foo":"1.0.0"}}""")
        put(
            "yarn.lock",
            """
            # yarn lockfile v1

            foo@1.0.0:
              version "1.0.0"
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)[Triple("yarn", "dependencies", "foo")])
        assertTrue(report.notes.any { it.contains("Yarn Classic lock keys") })
    }

    @Test fun refusesSymlinkedBerryLock() {
        put("package.json", """{"dependencies":{"foo":"1.0.0"}}""")
        val outside = put(
            "outside.lock",
            berryLock(
                """
                "foo@npm:1.0.0":
                  version: 1.0.0
                """.trimIndent(),
            ),
        )
        Files.createSymbolicLink(File(temp.root, "yarn.lock").toPath(), outside.toPath())
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("yarn: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "yarn" })
    }

    @Test fun indentedContentBeforeFirstEntryFailsClosed() {
        put("package.json", """{"dependencies":{"foo":"1.0.0"}}""")
        put(
            "yarn.lock",
            """
              version: 1.0.0

            __metadata:
              version: 6
              cacheKey: 8

            "foo@npm:1.0.0":
              version: 1.0.0
            """.trimIndent(),
        )
        var report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("yarn: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "yarn" })

        put(
            "yarn.lock",
            berryLock(
                """
                  version: 1.0.0

                "foo@npm:1.0.0":
                  version: 1.0.0
                """.trimIndent(),
            ),
        )
        report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("yarn: comparison unavailable") })
    }
}