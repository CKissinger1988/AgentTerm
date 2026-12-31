package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class PnpmLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.associate { Triple(it.ecosystem, it.section, it.name) to it.status }

    @Test fun comparesRootImporterSpecifiersForLockfileSix() {
        put(
            "package.json",
            """
            {
              "dependencies": { "foo": "1.2.3", "diff": "2.0.0", "missing": "3.0.0", "range": "^1.0.0", "@scope/pkg": "^2.0.0" },
              "devDependencies": { "dev": "4.5.6" }
            }
            """.trimIndent(),
        )
        put(
            "pnpm-lock.yaml",
            """
            lockfileVersion: '6.0'

            dependencies:
              foo:
                specifier: 1.2.3
                version: 1.2.3
              diff:
                specifier: 2.1.0
                version: 2.1.0
              range:
                specifier: ^1.0.0
                version: 1.5.0
              "@scope/pkg":
                specifier: ^2.0.0
                version: 2.0.0
              lock-only:
                specifier: 9.9.9
                version: 9.9.9

            devDependencies:
              dev:
                specifier: 4.5.6
                version: 4.5.6
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        val match = LockfileConsistencyCheck.Status.MATCH
        val different = LockfileConsistencyCheck.Status.DIFFERENT
        val missing = LockfileConsistencyCheck.Status.MISSING_FROM_LOCK
        val unchecked = LockfileConsistencyCheck.Status.UNCHECKED
        assertEquals(match, s[Triple("pnpm", "dependencies", "foo")])
        assertEquals(match, s[Triple("pnpm", "dependencies", "@scope/pkg")])
        assertEquals(match, s[Triple("pnpm", "dependencies", "range")])
        assertEquals(match, s[Triple("pnpm", "devDependencies", "dev")])
        assertEquals(different, s[Triple("pnpm", "dependencies", "diff")])
        assertEquals(missing, s[Triple("pnpm", "dependencies", "missing")])
        assertFalse(report.rows.any { it.name == "lock-only" })
        assertTrue(report.notes.any { it.contains("No pnpm command was executed") })
        assertFalse(report.toString().contains("2.1.0"))
    }

    @Test fun lockfileSixUsesRootImporterAndIgnoresPackages() {
        put("package.json", """{"dependencies":{"react":"^18.2.0"},"devDependencies":{"typescript":"5.4.5"}}""")
        put(
            "pnpm-lock.yaml",
            """
            lockfileVersion: '6.0'

            settings:
              autoInstallPeers: true
              excludeLinksFromLockfile: false

            importers:
              .:
                dependencies:
                  react:
                    specifier: ^18.2.0
                    version: 18.2.0
                devDependencies:
                  typescript:
                    specifier: 5.4.5
                    version: 5.4.5

            packages:
              /react@18.2.0:
                resolution: {integrity: sha512-abc}
                engines: {node: '>=0.10.0'}
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s[Triple("pnpm", "dependencies", "react")])
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s[Triple("pnpm", "devDependencies", "typescript")])
    }

    @Test fun lockfileNineUsesRootImporterOnly() {
        put("package.json", """{"dependencies":{"react":"19.0.0"}}""")
        put(
            "pnpm-lock.yaml",
            """
            lockfileVersion: '9.0'

            importers:
              .:
                dependencies:
                  react:
                    specifier: 19.0.0
                    version: 19.0.0
              packages/app:
                dependencies:
                  other:
                    specifier: 1.0.0
                    version: 1.0.0

            packages:
              react@19.0.0:
                resolution: {integrity: sha512-abc}
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)[Triple("pnpm", "dependencies", "react")])
        assertTrue(report.notes.any { it.contains("Other workspace importers (1) are not compared") })
    }

    @Test fun lockfileFiveComparesExactVersionsOnly() {
        put("package.json", """{"dependencies":{"caret":"^1.2.3","exact":"1.2.3"}}""")
        put(
            "pnpm-lock.yaml",
            """
            lockfileVersion: 5.4

            dependencies:
              caret: 1.3.0
              exact: 1.2.3
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s[Triple("pnpm", "dependencies", "exact")])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s[Triple("pnpm", "dependencies", "caret")])
        assertTrue(report.notes.any { it.contains("caret specifiers are not compared") })
    }

    @Test fun missingPnpmLockDoesNotInventPnpmRows() {
        put("package.json", """{"dependencies":{"foo":"1.0.0"}}""")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.single().startsWith("No supported root manifest"))
        assertTrue(report.rows.isEmpty())
    }

    @Test fun packageJsonWithPnpmLockCountsAsSupportedManifest() {
        put("package.json", """{"dependencies":{"foo":"1.0.0"}}""")
        put(
            "pnpm-lock.yaml",
            """
            lockfileVersion: '6.0'
            dependencies:
              foo:
                specifier: 1.0.0
                version: 1.0.0
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
        assertEquals(1, report.rows.size)
    }

    @Test fun unsupportedVersionReturnsHonestNoteWithoutRows() {
        put("package.json", """{"dependencies":{"foo":"1"}}""")
        put("pnpm-lock.yaml", "lockfileVersion: '7.0'\ndependencies:\n  foo:\n    specifier: '1'\n    version: '1'\n")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.contains("lockfileVersion is missing, duplicated, or unsupported") })
        assertTrue(report.rows.isEmpty())
    }

    @Test fun refusesSymlinksOversizedFilesAndMalformedLocks() {
        put("package.json", """{"dependencies":{"foo":"1.0.0"}}""")
        val outside = put("outside.yaml", "lockfileVersion: '6.0'\ndependencies:\n  foo:\n    specifier: '1'\n    version: '1'\n")
        Files.createSymbolicLink(File(temp.root, "pnpm-lock.yaml").toPath(), outside.toPath())
        var report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("pnpm: comparison unavailable") })

        val manifestOutside = put("pkg-outside.json", """{"dependencies":{"foo":"1.0.0"}}""")
        put("pnpm-lock.yaml", """
            lockfileVersion: '6.0'
            dependencies:
              foo:
                specifier: 1.0.0
                version: 1.0.0
        """.trimIndent())
        File(temp.root, "package.json").delete()
        Files.createSymbolicLink(File(temp.root, "package.json").toPath(), manifestOutside.toPath())
        report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("pnpm: comparison unavailable") })

        File(temp.root, "package.json").delete()
        Files.deleteIfExists(File(temp.root, "pnpm-lock.yaml").toPath())
        put("package.json", """{"dependencies":{"foo":"1.0.0"}}""")
        File(temp.root, "pnpm-lock.yaml").writeText(" ".repeat(LockfileConsistencyCheck.LOCK_BYTES + 1))
        report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("pnpm: comparison unavailable") })

        put(
            "pnpm-lock.yaml",
            """
            lockfileVersion: '6.0'
            dependencies:
              foo:
                specifier: 1.0.0
                version: 1.0.0
              foo:
                specifier: 2.0.0
                version: 2.0.0
            """.trimIndent(),
        )
        report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("pnpm: comparison unavailable") })
        assertTrue(report.rows.isEmpty())
    }

    @Test fun failsClosedOnDuplicateSectionsVersionAndMultiDocument() {
        put("package.json", """{"dependencies":{"foo":"1.0.0"}}""")
        put(
            "pnpm-lock.yaml",
            """
            lockfileVersion: '6.0'
            lockfileVersion: '6.0'
            dependencies:
              foo:
                specifier: 1.0.0
                version: 1.0.0
            """.trimIndent(),
        )
        var report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("pnpm: comparison unavailable") })
        assertTrue(report.rows.isEmpty())

        put(
            "pnpm-lock.yaml",
            """
            lockfileVersion: '6.0'
            dependencies:
              foo:
                specifier: 1.0.0
                version: 1.0.0
            dependencies:
              bar:
                specifier: 2.0.0
                version: 2.0.0
            """.trimIndent(),
        )
        report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("pnpm: comparison unavailable") })

        put(
            "pnpm-lock.yaml",
            """
            ---
            lockfileVersion: '9.0'
            importers:
              .:
                dependencies:
                  foo:
                    specifier: 1.0.0
                    version: 1.0.0
            ---
            lockfileVersion: '9.0'
            importers:
              .:
                dependencies:
                  foo:
                    specifier: 1.0.0
                    version: 1.0.0
            """.trimIndent(),
        )
        report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("pnpm: comparison unavailable") })

        put(
            "pnpm-lock.yaml",
            """
            lockfileVersion: '9.0'
            importers:
              packages/app:
                dependencies:
                  foo:
                    specifier: 1.0.0
                    version: 1.0.0
            """.trimIndent(),
        )
        report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("pnpm: comparison unavailable") })
        assertTrue(report.rows.isEmpty())
    }
}