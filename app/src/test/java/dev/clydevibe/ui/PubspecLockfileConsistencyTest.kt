package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class PubspecLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "Pubspec" }.associate { it.name to it.status }

    private fun lockPackage(
        name: String,
        dependency: String,
        version: String,
        source: String = "hosted",
    ) = buildString {
        appendLine("  $name:")
        appendLine("    dependency: \"$dependency\"")
        appendLine("    description:")
        appendLine("      name: $name")
        appendLine("      url: \"https://pub.dev\"")
        appendLine("    source: $source")
        appendLine("    version: \"$version\"")
    }.trimEnd()

    private fun lockfile(vararg packages: String) = buildString {
        appendLine("packages:")
        packages.forEach { appendLine(it) }
        appendLine("sdks:")
        appendLine("  dart: \">=3.0.0\"")
    }.trimEnd()

    private fun pubspec(vararg deps: String, devDeps: List<String> = emptyList()) = buildString {
        appendLine("name: demo")
        appendLine("environment:")
        appendLine("  sdk: '>=3.0.0 <4.0.0'")
        appendLine("dependencies:")
        deps.forEach { appendLine("  $it") }
        if (devDeps.isNotEmpty()) {
            appendLine("dev_dependencies:")
            devDeps.forEach { appendLine("  $it") }
        }
    }.trimEnd()

    @Test fun comparesExactHostedDependencies() {
        put(
            "pubspec.yaml",
            pubspec(
                "match_pkg: 1.0.0",
                "different_pkg: 2.0.0",
                "missing_pkg: 3.0.0",
                "caret_pkg: ^4.0.0",
            ),
        )
        put(
            "pubspec.lock",
            lockfile(
                lockPackage("match_pkg", "direct main", "1.0.0"),
                lockPackage("different_pkg", "direct main", "2.1.0"),
                lockPackage("caret_pkg", "direct main", "4.5.0"),
                lockPackage("transitive_only", "transitive", "9.0.0"),
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["match_pkg"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, s["different_pkg"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, s["missing_pkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["caret_pkg"])
        assertFalse(report.rows.any { it.name == "transitive_only" })
        assertTrue(report.notes.any { it.contains("No pub, dart or flutter command was executed") })
        assertFalse(report.toString().contains("2.1.0"))
    }

    @Test fun pathDependencyIsUnchecked() {
        put(
            "pubspec.yaml",
            """
            name: demo
            dependencies:
              local_pkg:
                path: ../local_pkg
            """.trimIndent(),
        )
        put("pubspec.lock", lockfile(lockPackage("local_pkg", "direct main", "1.0.0")))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses(report)["local_pkg"])
    }

    @Test fun blockFormWithHostedMatches() {
        put(
            "pubspec.yaml",
            """
            name: demo
            dependencies:
              http:
                version: 1.2.0
                hosted:
                  name: http
                  url: https://pub.dev
            """.trimIndent(),
        )
        put("pubspec.lock", lockfile(lockPackage("http", "direct main", "1.2.0")))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)["http"])
    }

    @Test fun lockTransitiveOnlyIsMissingFromLock() {
        put("pubspec.yaml", pubspec("only_direct: 1.0.0"))
        put(
            "pubspec.lock",
            lockfile(
                lockPackage("only_direct", "transitive", "1.0.0"),
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses(report)["only_direct"])
    }

    @Test fun symlinkedLockFailsClosed() {
        put("pubspec.yaml", pubspec("foo_pkg: 1.0.0"))
        val target = File(temp.root, "pubspec.lock.target")
        target.writeText(lockfile(lockPackage("foo_pkg", "direct main", "1.0.0")))
        Files.createSymbolicLink(File(temp.root, "pubspec.lock").toPath(), target.toPath())
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Pubspec: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Pubspec" })
    }

    @Test fun absentPubspecLockDoesNotRunCheck() {
        put("pubspec.yaml", pubspec("foo_pkg: 1.0.0"))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.single().startsWith("No supported root manifest"))
        assertTrue(report.rows.none { it.ecosystem == "Pubspec" })
        assertFalse(report.notes.any { it.startsWith("Pubspec:") })
    }

    @Test fun duplicateManifestNamesFailClosed() {
        put(
            "pubspec.yaml",
            pubspec("dup_pkg: 1.0.0", "dup_pkg: 2.0.0"),
        )
        put("pubspec.lock", lockfile(lockPackage("dup_pkg", "direct main", "1.0.0")))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Pubspec: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Pubspec" })
    }

    @Test fun dependencyOverridesFailClosed() {
        put(
            "pubspec.yaml",
            """
            name: demo
            dependencies:
              foo_pkg: 1.0.0
            dependency_overrides:
              foo_pkg: 1.0.0
            """.trimIndent(),
        )
        put("pubspec.lock", lockfile(lockPackage("foo_pkg", "direct main", "1.0.0")))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Pubspec: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Pubspec" })
    }

    @Test fun pubspecWithLockIsSupportedManifest() {
        put("pubspec.yaml", pubspec("foo_pkg: 1.0.0"))
        put("pubspec.lock", lockfile(lockPackage("foo_pkg", "direct main", "1.0.0")))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
        assertEquals(1, report.rows.count { it.ecosystem == "Pubspec" })
    }

    @Test fun duplicateLockPackagesFailClosed() {
        put("pubspec.yaml", pubspec("foo_pkg: 1.0.0"))
        put(
            "pubspec.lock",
            """
packages:
  foo_pkg:
    dependency: "direct main"
    description:
      name: foo_pkg
      url: "https://pub.dev"
    source: hosted
    version: "1.0.0"
  foo_pkg:
    dependency: "direct main"
    description:
      name: foo_pkg
      url: "https://pub.dev"
    source: hosted
    version: "1.0.0"
sdks:
  dart: ">=3.0.0"
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Pubspec: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Pubspec" })
    }

    @Test fun devDependenciesSectionCompared() {
        put(
            "pubspec.yaml",
            pubspec(devDeps = listOf("test_pkg: 1.0.0")),
        )
        put("pubspec.lock", lockfile(lockPackage("test_pkg", "direct dev", "1.0.0")))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val row = report.rows.single { it.name == "test_pkg" }
        assertEquals("dev_dependencies", row.section)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, row.status)
    }

    @Test fun flutterSdkLockAndGitBlockStayComparable() {
        put(
            "pubspec.yaml",
            """
            name: demo
            dependencies:
              match_pkg: 1.0.0
              flutter:
                sdk: flutter
              git_pkg:
                git:
                  url: https://example.com/git_pkg.git
                  ref: main
            flutter:
              uses-material-design: true
            """.trimIndent(),
        )
        put(
            "pubspec.lock",
            """
            packages:
              match_pkg:
                dependency: "direct main"
                description:
                  name: match_pkg
                  url: "https://pub.dev"
                source: hosted
                version: "1.0.0"
              flutter:
                dependency: "direct main"
                description: flutter
                source: sdk
                version: "0.0.0"
              git_pkg:
                dependency: "direct main"
                description:
                  path: "."
                  ref: main
                  resolved-ref: abc
                  url: "https://example.com/git_pkg.git"
                source: git
                version: "0.0.1"
            sdks:
              dart: ">=3.0.0 <4.0.0"
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["match_pkg"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["flutter"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["git_pkg"])
    }
}