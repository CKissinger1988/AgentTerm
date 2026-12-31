package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class YarnLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.associate { Triple(it.ecosystem, it.section, it.name) to it.status }

    @Test fun comparesDeclaredPackagesByClassicLockKeys() {
        put(
            "package.json",
            """
            {
              "dependencies": {
                "foo": "1.2.3",
                "missing": "3.0.0",
                "range": "^1.0.0",
                "@scope/pkg": "^2.0.0"
              },
              "devDependencies": { "dev": "4.5.6" }
            }
            """.trimIndent(),
        )
        put(
            "yarn.lock",
            """
            # yarn lockfile v1

            foo@1.2.3:
              version "1.2.3"
              resolved "https://registry.yarnpkg.com/foo/-/foo-1.2.3.tgz"
              dependencies:
                bar "^1.0.0"

            range@^2.0.0:
              version "2.0.0"

            "@scope/pkg@^2.0.0":
              version "2.0.0"

            dev@4.5.6:
              version "4.5.6"

            lock-only@9.9.9:
              version "9.9.9"
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        val match = LockfileConsistencyCheck.Status.MATCH
        val missing = LockfileConsistencyCheck.Status.MISSING_FROM_LOCK
        assertEquals(match, s[Triple("yarn", "dependencies", "foo")])
        assertEquals(match, s[Triple("yarn", "dependencies", "@scope/pkg")])
        assertEquals(match, s[Triple("yarn", "devDependencies", "dev")])
        assertEquals(missing, s[Triple("yarn", "dependencies", "missing")])
        assertEquals(missing, s[Triple("yarn", "dependencies", "range")])
        assertFalse(report.rows.any { it.name == "lock-only" })
        assertTrue(report.notes.any { it.contains("No yarn command was executed") })
        assertFalse(report.toString().contains("9.9.9"))
    }

    @Test fun acceptsNestedDependencyBlocksInsideClassicEntries() {
        put("package.json", """{"dependencies":{"root":"1.0.0","@scope/pkg":"^2.0.0"}}""")
        put(
            "yarn.lock",
            """
            # yarn lockfile v1

            root@1.0.0:
              version "1.0.0"
              dependencies:
                nested "^3.0.0"

            nested@^3.0.0:
              version "3.1.0"

            "@scope/pkg@^2.0.0":
              version "2.0.0"
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s[Triple("yarn", "dependencies", "root")])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s[Triple("yarn", "dependencies", "@scope/pkg")])
        assertFalse(report.rows.any { it.name == "nested" })
        assertFalse(report.rows.any { it.name == "bar" })
    }

    @Test fun differentRangeDoesNotMatchDeclaredSpecifier() {
        put("package.json", """{"dependencies":{"foo":"^1.0.0"}}""")
        put(
            "yarn.lock",
            """
            # yarn lockfile v1

            foo@^2.0.0:
              version "2.0.0"
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(
            LockfileConsistencyCheck.Status.MISSING_FROM_LOCK,
            statuses(report)[Triple("yarn", "dependencies", "foo")],
        )
    }

    @Test fun packageJsonWithoutYarnLockDoesNotInventYarnRows() {
        put("package.json", """{"dependencies":{"foo":"1.0.0"}}""")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.single().startsWith("No supported root manifest"))
        assertFalse(report.rows.any { it.ecosystem == "yarn" })
        assertFalse(report.notes.any { it.startsWith("yarn:") })
    }

    @Test fun packageJsonWithYarnLockIsSupportedManifest() {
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
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
        assertEquals(1, report.rows.count { it.ecosystem == "yarn" })
    }

    @Test fun refusesSymlinkedYarnLock() {
        put("package.json", """{"dependencies":{"foo":"1.0.0"}}""")
        val outside = put("outside.lock", "# yarn lockfile v1\n\nfoo@1.0.0:\n  version \"1.0.0\"\n")
        Files.createSymbolicLink(File(temp.root, "yarn.lock").toPath(), outside.toPath())
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("yarn: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "yarn" })
    }

    @Test fun berryLockReturnsHonestNoteWithoutRows() {
        put("package.json", """{"dependencies":{"foo":"1.0.0"}}""")
        put(
            "yarn.lock",
            """
            __metadata:
              version: 6
              cacheKey: 8

            "foo@npm:1.0.0":
              version: 1.0.0
              resolution: "foo@npm:1.0.0"
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.contains("Yarn Berry") && it.contains("not compared") })
        assertTrue(report.rows.none { it.ecosystem == "yarn" })
    }

    @Test fun duplicateClassicKeysFailClosed() {
        put("package.json", """{"dependencies":{"foo":"1.0.0"}}""")
        put(
            "yarn.lock",
            """
            # yarn lockfile v1

            foo@1.0.0:
              version "1.0.0"

            foo@1.0.0:
              version "1.0.1"
            """.trimIndent(),
        )
        var report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("yarn: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "yarn" })

        put(
            "yarn.lock",
            """
            # yarn lockfile v1

              version "1.0.0"

            foo@1.0.0:
              version "1.0.0"
            """.trimIndent(),
        )
        report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("yarn: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "yarn" })
    }
}