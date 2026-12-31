package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class UvLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.associate { Triple(it.ecosystem, it.section, it.name) to it.status }

    @Test fun comparesRootRequiresDistSpecifiers() {
        put(
            "pyproject.toml",
            """
            [project]
            dependencies = ["requests==2.31.0", "diff==2.0.0", "missing==3.0.0"]
            """.trimIndent(),
        )
        put(
            "uv.lock",
            """
            version = 1
            requires-python = ">=3.11"

            [[package]]
            name = "app"
            version = "0.1.0"
            source = { virtual = "." }
            dependencies = [
             { name = "requests" },
             { name = "diff" },
            ]

            [package.metadata]
            requires-dist = [
             { name = "requests", specifier = "==2.31.0" },
             { name = "diff", specifier = "==2.1.0" },
            ]

            [[package]]
            name = "requests"
            version = "2.31.0"
            source = { registry = "https://pypi.org/simple" }
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s[Triple("uv", "project.dependencies", "requests")])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, s[Triple("uv", "project.dependencies", "diff")])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, s[Triple("uv", "project.dependencies", "missing")])
        assertTrue(report.notes.any { it.contains("No uv, pip or resolver command was executed") })
        assertFalse(report.toString().contains("2.1.0"))
    }

    @Test fun pyprojectWithUvLockIsSupportedManifest() {
        put(
            "pyproject.toml",
            """
            [project]
            dependencies = ["requests==2.31.0"]
            """.trimIndent(),
        )
        put(
            "uv.lock",
            """
            version = 1

            [[package]]
            name = "app"
            version = "0.1.0"
            source = { editable = "." }

            [package.metadata]
            requires-dist = [{ name = "requests", specifier = "==2.31.0" }]
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
        assertEquals(1, report.rows.count { it.ecosystem == "uv" })
    }

    @Test fun pyprojectWithoutUvLockDoesNotInventUvRows() {
        put(
            "pyproject.toml",
            """
            [project]
            dependencies = ["requests==2.31.0"]
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it == "Poetry: no poetry.lock present." })
        assertTrue(report.rows.none { it.ecosystem == "uv" })
        assertFalse(report.notes.any { it.startsWith("uv:") })
    }

    @Test fun refusesSymlinkedUvLock() {
        put("pyproject.toml", "[project]\ndependencies = [\"requests==2.31.0\"]\n")
        val outside = put(
            "outside.lock",
            """
            version = 1
            [[package]]
            name = "app"
            source = { virtual = "." }
            [package.metadata]
            requires-dist = [{ name = "requests", specifier = "==2.31.0" }]
            """.trimIndent(),
        )
        Files.createSymbolicLink(File(temp.root, "uv.lock").toPath(), outside.toPath())
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("uv: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "uv" })
    }

    @Test fun unsupportedLockVersionFailsClosed() {
        put("pyproject.toml", "[project]\ndependencies = [\"requests==2.31.0\"]\n")
        put(
            "uv.lock",
            """
            version = 2
            [[package]]
            name = "app"
            source = { virtual = "." }
            [package.metadata]
            requires-dist = [{ name = "requests", specifier = "==2.31.0" }]
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("uv: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "uv" })
    }

    @Test fun markerDeclarationRemainsUnchecked() {
        put(
            "pyproject.toml",
            """
            [project]
            dependencies = ["requests==2.31.0", "conditional>=1.0; python_version < '3.12'"]
            """.trimIndent(),
        )
        put(
            "uv.lock",
            """
            version = 1
            [[package]]
            name = "app"
            source = { virtual = "." }
            [package.metadata]
            requires-dist = [
             { name = "requests", specifier = "==2.31.0" },
             { name = "conditional", specifier = ">=1.0", marker = "python_version < '3.12'" },
            ]
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s[Triple("uv", "project.dependencies", "requests")])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s[Triple("uv", "project.dependencies", "conditional")])
    }

    @Test fun readsRequiresDistAfterDevDependencyTables() {
        put(
            "pyproject.toml",
            """
            [project]
            dependencies = ["requests==2.31.0"]
            """.trimIndent(),
        )
        put(
            "uv.lock",
            """
            version = 1
            revision = 3

            [[package]]
            name = "app"
            version = "0.1.0"
            source = { editable = "." }

            [package.dev-dependencies]
            dev = [
             { name = "pytest", extra = ["cov"] },
            ]

            [package.metadata]
            requires-dist = [
             { name = "requests", specifier = "==2.31.0", extras = ["socks"] },
            ]

            [package.metadata.requires-dev]
            dev = [
             { name = "pytest", specifier = ">=8" },
            ]
            """.trimIndent(),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(
            LockfileConsistencyCheck.Status.MATCH,
            statuses(report)[Triple("uv", "project.dependencies", "requests")],
        )
    }
}