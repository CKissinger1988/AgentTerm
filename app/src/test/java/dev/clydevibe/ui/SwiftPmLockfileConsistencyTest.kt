package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class SwiftPmLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "SwiftPM" }.associate { it.name to it.status }

    private fun manifest(vararg packages: String) = buildString {
        appendLine("// swift-tools-version:5.9")
        appendLine("import PackageDescription")
        appendLine("let package = Package(")
        appendLine("  name: \"Demo\",")
        appendLine("  dependencies: [")
        packages.forEach { appendLine("    $it,") }
        appendLine("  ]")
        appendLine(")")
    }.trimEnd()

    private fun resolvedV2(vararg pins: String) = """
        {
          "pins": [
            ${pins.joinToString(",\n")}
          ],
          "version": 2
        }
    """.trimIndent()

    private fun pin(identity: String, version: String?) = if (version == null) {
        """{"identity":"$identity","kind":"remoteSourceControl","location":"https://example.com/$identity.git","state":{"revision":"abc"}}"""
    } else {
        """{"identity":"$identity","kind":"remoteSourceControl","location":"https://example.com/$identity.git","state":{"revision":"abc","version":"$version"}}"""
    }

    @Test fun comparesExactUrlPins() {
        put(
            "Package.swift",
            manifest(
                """.package(url: "https://example.com/match-pkg.git", exact: "1.0.0")""",
                """.package(url: "https://example.com/different-pkg.git", .exact("2.0.0"))""",
                """.package(url: "https://example.com/missing-pkg.git", exact: "3.0.0")""",
                """.package(url: "https://example.com/range-pkg.git", from: "4.0.0")""",
            ),
        )
        put(
            "Package.resolved",
            resolvedV2(
                pin("match-pkg", "1.0.0"),
                pin("different-pkg", "2.1.0"),
                pin("range-pkg", "4.5.0"),
                pin("lock-only", "9.0.0"),
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["match-pkg"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, s["different-pkg"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, s["missing-pkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["range-pkg"])
        assertFalse(report.rows.any { it.name == "lock-only" })
        assertTrue(report.notes.any { it.contains("No swift or SwiftPM command was executed") })
        assertFalse(report.toString().contains("2.1.0"))
    }

    @Test fun revisionOnlyPinIsUnchecked() {
        put("Package.swift", manifest(""".package(url: "https://example.com/rev-pkg.git", exact: "1.0.0")"""))
        put("Package.resolved", resolvedV2(pin("rev-pkg", null)))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses(report)["rev-pkg"])
    }

    @Test fun versionOneLockMatchesRepositoryName() {
        put("Package.swift", manifest(""".package(url: "https://example.com/swift-nio.git", exact: "2.0.0")"""))
        put(
            "Package.resolved",
            """
            {
              "object": {
                "pins": [
                  {
                    "package": "SwiftNIO",
                    "repositoryURL": "https://example.com/swift-nio.git",
                    "state": { "version": "2.0.0" }
                  }
                ]
              },
              "version": 1
            }
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)["swift-nio"])
    }

    @Test fun symlinkedLockFailsClosed() {
        put("Package.swift", manifest(""".package(url: "https://example.com/foo.git", exact: "1.0.0")"""))
        val target = File(temp.root, "Package.resolved.target")
        target.writeText(resolvedV2(pin("foo", "1.0.0")))
        Files.createSymbolicLink(File(temp.root, "Package.resolved").toPath(), target.toPath())
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("SwiftPM: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "SwiftPM" })
    }

    @Test fun absentResolvedDoesNotRunCheck() {
        put("Package.swift", manifest(""".package(url: "https://example.com/foo.git", exact: "1.0.0")"""))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.single().startsWith("No supported root manifest"))
        assertTrue(report.rows.none { it.ecosystem == "SwiftPM" })
    }

    @Test fun duplicatePackageIdentitiesFailClosed() {
        put(
            "Package.swift",
            manifest(
                """.package(url: "https://example.com/dup.git", exact: "1.0.0")""",
                """.package(url: "https://mirror.example/dup.git", exact: "1.0.0")""",
            ),
        )
        put("Package.resolved", resolvedV2(pin("dup", "1.0.0")))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("SwiftPM: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "SwiftPM" })
    }

    @Test fun resolvedOnlyProjectIsSupportedManifest() {
        put("Package.swift", manifest(""".package(url: "https://example.com/foo.git", exact: "1.0.0")"""))
        put("Package.resolved", resolvedV2(pin("foo", "1.0.0")))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)["foo"])
    }

    @Test fun optionalNameLabelStillComparesExactPin() {
        put("Package.swift", manifest(""".package(name: "Foo", url: "https://example.com/foo.git", exact: "1.0.0")"""))
        put("Package.resolved", resolvedV2(pin("foo", "1.0.0")))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)["foo"])
    }

    @Test fun unsupportedPackageSyntaxFailsClosed() {
        put("Package.swift", manifest(""".package(url: "https://example.com/foo.git", exact: "1.0.0", revision: "abc")"""))
        put("Package.resolved", resolvedV2(pin("foo", "1.0.0")))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("SwiftPM: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "SwiftPM" })
    }

    @Test fun multilineExactPinAndPathStayComparable() {
        put(
            "Package.swift",
            """
            // swift-tools-version:5.9
            import PackageDescription
            let package = Package(
              name: "Demo",
              dependencies: [
                .package(
                  url: "https://example.com/multi-pkg.git", // pinned
                  exact: "1.4.0"
                ),
                .package(path: "../LocalLib"),
                /* ignored
                .package(url: "https://example.com/commented.git", exact: "9.9.9")
                */
              ]
            )
            """.trimIndent(),
        )
        put(
            "Package.resolved",
            """
            {
              "originHash": "abc",
              "pins": [
                {
                  "identity": "multi-pkg",
                  "kind": "remoteSourceControl",
                  "location": "https://example.com/multi-pkg.git",
                  "state": { "revision": "abc", "version": "1.4.0" }
                }
              ],
              "version": 3
            }
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["multi-pkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["../LocalLib"])
        assertFalse(s.containsKey("commented"))
    }

    @Test fun reviewFindingsStayBounded() {
        put(
            "Package.swift",
            manifest(
                """.package (url: "https://example.com/spaced.git", exact: "1.0.0-beta.1+build.2")""",
                """.package(url: "https://example.com/branch.git", .branch("main"))""",
                """.package(path: "..")""",
            ),
        )
        put(
            "Package.resolved",
            resolvedV2(
                pin("spaced", "1.0.0-beta.1+build.2"),
                pin("branch", "1.0.0"),
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["spaced"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["branch"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s[".."])
    }

    @Test fun differentRepositoryLocationStaysUnchecked() {
        put("Package.swift", manifest(""".package(url: "https://example.com/fork/foo.git", exact: "1.0.0")"""))
        put(
            "Package.resolved",
            resolvedV2(
                """{"identity":"foo","kind":"remoteSourceControl","location":"https://example.com/upstream/foo.git","state":{"revision":"abc","version":"1.0.0"}}""",
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses(report)["foo"])
    }

    @Test fun nestedCommentAndConditionalFailClosedOrIgnore() {
        put(
            "Package.swift",
            """
            // swift-tools-version:5.9
            import PackageDescription
            let package = Package(
              name: "Demo",
              dependencies: [
                .package(url: "https://example.com/foo.git", exact: "1.0.0"),
                /* outer
                   /* inner */
                   .package(url: "https://example.com/ghost.git", exact: "9.9.9")
                */
              ]
            )
            """.trimIndent(),
        )
        put("Package.resolved", resolvedV2(pin("foo", "1.0.0")))
        val nested = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(nested)["foo"])
        assertFalse(statuses(nested).containsKey("ghost"))

        put(
            "Package.swift",
            """
            // swift-tools-version:5.9
            import PackageDescription
            #if false
            let hidden = Package(name: "Hidden", dependencies: [.package(url: "https://example.com/ghost.git", exact: "1.0.0")])
            #endif
            let package = Package(name: "Demo", dependencies: [.package(url: "https://example.com/foo.git", exact: "1.0.0")])
            """.trimIndent(),
        )
        val conditional = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(conditional.notes.any { it.startsWith("SwiftPM: comparison unavailable") })
        assertTrue(conditional.rows.none { it.ecosystem == "SwiftPM" })
    }

    @Test fun registryExactPinComparesIdentity() {
        put("Package.swift", manifest(""".package(id: "mona.LinkedList", exact: "1.1.1")"""))
        put(
            "Package.resolved",
            resolvedV2(
                """{"identity":"mona.linkedlist","kind":"registry","location":"mona.LinkedList","state":{"revision":"abc","version":"1.1.1"}}""",
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)["mona.linkedlist"])
    }

    @Test fun locationIdentityMismatchFailsClosed() {
        put("Package.swift", manifest(""".package(url: "https://example.com/foo.git", exact: "1.0.0")"""))
        put(
            "Package.resolved",
            resolvedV2(
                """{"identity":"other","kind":"remoteSourceControl","location":"https://example.com/foo.git","state":{"revision":"abc","version":"1.0.0"}}""",
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("SwiftPM: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "SwiftPM" })
    }
}
