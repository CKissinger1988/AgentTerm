package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class GradleLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "Gradle" }.associate { it.name to it.status }

    private fun lockfile(vararg lines: String) = buildString {
        appendLine("# Gradle lock")
        lines.forEach { appendLine(it) }
        appendLine("empty=annotationProcessor")
    }

    @Test fun comparesExactRootDependencies() {
        put(
            "build.gradle",
            """
            dependencies {
                implementation 'com.example:match:1.0.0'
                implementation 'com.example:different:2.0.0'
                implementation 'com.example:missing:3.0.0'
            }
            """.trimIndent(),
        )
        put(
            "gradle.lockfile",
            lockfile(
                "com.example:match:1.0.0=compileClasspath",
                "com.example:different:2.1.0=compileClasspath",
                "com.example:lock-only:9.0.0=compileClasspath",
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["com.example:match"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, s["com.example:different"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, s["com.example:missing"])
        assertFalse(report.rows.any { it.name == "com.example:lock-only" })
        assertTrue(report.notes.any { it.contains("No Gradle command was executed") })
        assertFalse(report.toString().contains("2.1.0"))
    }

    @Test fun kotlinBuildFileAndUncheckedConstraints() {
        put(
            "build.gradle.kts",
            """
            dependencies {
                implementation("com.example:catalog:1.0.0")
                implementation("com.example:range:1.+")
                implementation(libs.gson)
            }
            """.trimIndent(),
        )
        put("gradle.lockfile", lockfile("com.example:catalog:1.0.0=compileClasspath"))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["com.example:catalog"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["com.example:range"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["libs.gson"])
        assertEquals(3, s.size)
    }

    @Test fun duplicateLockKeysFailClosed() {
        put(
            "build.gradle",
            """
            dependencies {
                implementation 'com.example:dup:1.0.0'
            }
            """.trimIndent(),
        )
        put(
            "gradle.lockfile",
            """
            com.example:dup:1.0.0=compileClasspath
            com.example:dup:1.1.0=compileClasspath
            empty=annotationProcessor
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Gradle: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Gradle" })
    }

    @Test fun symlinkedLockFailsClosed() {
        put(
            "build.gradle",
            """
            dependencies {
                implementation 'com.example:foo:1.0.0'
            }
            """.trimIndent(),
        )
        val target = File(temp.root, "gradle.lock.target")
        target.writeText(lockfile("com.example:foo:1.0.0=compileClasspath"))
        Files.createSymbolicLink(File(temp.root, "gradle.lockfile").toPath(), target.toPath())
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Gradle: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Gradle" })
    }

    @Test fun absentGradleLockDoesNotRunCheck() {
        put("build.gradle", "dependencies { implementation 'com.example:foo:1.0.0' }")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.single().startsWith("No supported root manifest"))
        assertTrue(report.rows.isEmpty())
    }

    @Test fun bothRootBuildFilesFailClosed() {
        put("build.gradle", "dependencies { implementation 'com.example:foo:1.0.0' }")
        put("build.gradle.kts", """dependencies { implementation("com.example:foo:1.0.0") }""")
        put("gradle.lockfile", lockfile("com.example:foo:1.0.0=compileClasspath"))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.contains("exactly one root build.gradle or build.gradle.kts") })
        assertTrue(report.rows.none { it.ecosystem == "Gradle" })
    }

    @Test fun gradleLockWithoutOtherManifestAvoidsUnsupportedFallback() {
        put(
            "build.gradle",
            """
            dependencies {
                implementation 'com.example:only:1.0.0'
            }
            """.trimIndent(),
        )
        put("gradle.lockfile", lockfile("com.example:only:1.0.0=compileClasspath"))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)["com.example:only"])
    }

    @Test fun commentedDeclarationIsIgnored() {
        put(
            "build.gradle",
            """
            dependencies {
                // implementation 'com.example:commented:1.0.0'
                /* implementation 'com.example:blocked:1.0.0' */
                implementation 'com.example:live:1.0.0'
            }
            """.trimIndent(),
        )
        put("gradle.lockfile", lockfile("com.example:live:1.0.0=compileClasspath"))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(mapOf("com.example:live" to LockfileConsistencyCheck.Status.MATCH), statuses(report))
    }

    @Test fun settingsSubprojectIncludeFailsClosed() {
        put(
            "build.gradle",
            """
            dependencies {
                implementation 'com.example:foo:1.0.0'
            }
            """.trimIndent(),
        )
        put("settings.gradle", "include ':app'\n")
        put("gradle.lockfile", lockfile("com.example:foo:1.0.0=compileClasspath"))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.contains("settings include subprojects") })
        assertTrue(report.rows.none { it.ecosystem == "Gradle" })
    }

    @Test fun malformedLockConfigurationsFailClosed() {
        put(
            "build.gradle",
            """
            dependencies {
                implementation 'com.example:foo:1.0.0'
            }
            """.trimIndent(),
        )
        put("gradle.lockfile", "com.example:foo:1.0.0=\n")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Gradle: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Gradle" })
    }

    @Test fun unsupportedDeclarationSyntaxFailsClosed() {
        put(
            "build.gradle",
            """
            dependencies {
                implementation group: 'com.example', name: 'foo', version: '1.0.0'
            }
            """.trimIndent(),
        )
        put("gradle.lockfile", lockfile("com.example:foo:1.0.0=compileClasspath"))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("Gradle: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "Gradle" })
    }

    @Test fun lockConfigurationsMayContainSpaces() {
        put(
            "build.gradle",
            """
            dependencies {
                implementation 'com.example:foo:1.0.0'
            }
            """.trimIndent(),
        )
        put("gradle.lockfile", "com.example:foo:1.0.0=compileClasspath, runtimeClasspath\n")
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)["com.example:foo"])
    }
}