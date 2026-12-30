package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ProjectIntelligenceTest {
    @Test fun detectsCommonBuildSystemsLanguagesDependenciesAndEntryPoints() {
        val root = Files.createTempDirectory("clydevibe-project").toFile()
        try {
            root.resolve("package.json").writeText(
                """{"name":"demo","dependencies":{"react":"^19.0.0"},"devDependencies":{"vite":"^6.0.0"}}"""
            )
            root.resolve("pnpm-lock.yaml").writeText("lockfileVersion: '9.0'")
            root.resolve("src").mkdirs()
            root.resolve("src/App.tsx").writeText("export default function App() {}")
            root.resolve("src/main.kt").writeText("fun main() {}")
            root.resolve("src/index.tsx").writeText("createRoot()")
            root.resolve("node_modules").mkdirs()
            root.resolve("node_modules/ignored.js").writeText("ignored")
            val report = ProjectIntelligence.scan(root)
            assertTrue(report.stack.contains("Node.js"))
            assertTrue(report.stack.contains("pnpm"))
            assertTrue(report.languages.contains("Kotlin (1)"))
            assertTrue(report.languages.contains("TypeScript/React (2)"))
            assertTrue(report.manifests.contains("package.json"))
            assertTrue(report.dependencies.any { it.startsWith("react — npm") })
            assertTrue(report.dependencies.any { it.startsWith("vite — npm") })
            assertTrue(report.entryPoints.contains("src/main.kt"))
            assertTrue(report.entryPoints.contains("src/index.tsx"))
            assertEquals(5, report.filesInspected)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun parsesPythonAndRustManifestDependencies() {
        val root = Files.createTempDirectory("clydevibe-deps").toFile()
        try {
            root.resolve("requirements.txt").writeText("requests>=2.31\n# comment\nuvicorn[standard]>=0.30\n")
            root.resolve("Cargo.toml").writeText("[dependencies]\nserde = \"1\"\ntokio = { version = \"1\", features = [\"full\"] }\n")
            val report = ProjectIntelligence.scan(root)
            assertTrue(report.dependencies.any { it.startsWith("requests — Python") })
            assertTrue(report.dependencies.any { it.startsWith("uvicorn — Python") })
            assertTrue(report.dependencies.any { it.startsWith("serde — Cargo") })
            assertTrue(report.dependencies.any { it.startsWith("tokio — Cargo") })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun doesNotFollowSymlinksOutsideTheProjectOrLoopBackToRoot() {
        val root = Files.createTempDirectory("clydevibe-symlink-root").toFile()
        val outside = Files.createTempDirectory("clydevibe-symlink-outside").toFile()
        try {
            outside.resolve("private.py").writeText("print('outside')")
            root.resolve("inside.kt").writeText("fun main() {}")
            Files.createSymbolicLink(root.toPath().resolve("outside-link"), outside.toPath())
            Files.createSymbolicLink(root.toPath().resolve("loop-back"), root.toPath())

            val report = ProjectIntelligence.scan(root)

            assertEquals(1, report.filesInspected)
            assertEquals(listOf("Kotlin (1)"), report.languages)
            assertTrue(report.entryPoints.isEmpty())
        } finally {
            root.deleteRecursively()
            outside.deleteRecursively()
        }
    }

    @Test fun handlesUnknownAndEmptyProjects() {
        val root = Files.createTempDirectory("clydevibe-empty").toFile()
        try {
            val report = ProjectIntelligence.scan(root)
            assertTrue(report.stack.isEmpty())
            assertTrue(report.languages.isEmpty())
            assertTrue(report.manifests.isEmpty())
            assertTrue(report.dependencies.isEmpty())
            assertTrue(report.entryPoints.isEmpty())
            assertEquals(0, report.filesInspected)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun discoversDeclaredPackageMakeGradleAndPythonRunTargetsWithoutExecutingThem() {
        val root = Files.createTempDirectory("clydevibe-run-targets").toFile()
        try {
            root.resolve("package.json").writeText(
                """{"scripts":{"dev":"vite --host 0.0.0.0","test":"vitest run","build":"vite build","deploy":"curl -H 'Authorization: Bearer secret-token' https://example.invalid"}}"""
            )
            root.resolve("Makefile").writeText(".PHONY: test\ntest:\n\tpytest\nlint: ## lint\n\tflake8\n")
            root.resolve("build.gradle.kts").writeText(
                "tasks.register(\"verify\") { }\ntask bundleRelease { }"
            )
            root.resolve("pyproject.toml").writeText(
                "[project.scripts]\nserve = \"server.main:run\"\n"
            )
            root.resolve("Cargo.toml").writeText(
                "[alias]\nxt = \"test --all\"\n"
            )
            val report = ProjectIntelligence.scan(root)
            assertTrue(report.runTargets.any { it.startsWith("npm run dev") })
            assertTrue(report.runTargets.any { it.startsWith("npm run test") })
            assertTrue(report.runTargets.none { it.contains("secret-token") })
            assertTrue(report.runTargets.any { it.startsWith("make test") })
            assertTrue(report.runTargets.any { it.startsWith("./gradlew verify") })
            assertTrue(report.runTargets.any { it.startsWith("./gradlew bundleRelease") })
            assertTrue(report.runTargets.any { it.startsWith("serve") })
            assertTrue(report.runTargets.any { it.startsWith("cargo xt") })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun discoversTargetsWithoutExecutingTheirCommands() {
        val root = Files.createTempDirectory("clydevibe-run-target-no-exec").toFile()
        val sentinel = root.resolve("must-not-exist")
        try {
            root.resolve("package.json").writeText(
                """{"scripts":{"danger":"touch ${sentinel.absolutePath}"}}"""
            )
            val report = ProjectIntelligence.scan(root)
            assertTrue(report.runTargets.any { it.startsWith("npm run danger") })
            assertFalse("Project scanning must never execute declared commands", sentinel.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun ignoresOversizedRunManifestsAndCapsTargetCount() {
        val root = Files.createTempDirectory("clydevibe-run-target-limit").toFile()
        try {
            root.resolve("package.json").writeText(
                """{"scripts":{""" + (1..80).joinToString(",") { "\"task$it\":\"echo $it\"" } + "}}"
            )
            val report = ProjectIntelligence.scan(root)
            assertTrue(report.runTargets.size <= 30)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun searchesTheBoundedMapAndNeverResolvesDeclaredCommandsAsFiles() {
        val root = Files.createTempDirectory("clydevibe-map").toFile()
        try {
            root.resolve("main.py").writeText("print('test')")
            root.resolve("package.json").writeText("""{"scripts":{"test":"echo test"}}""")
            root.resolve(".env").writeText("PRIVATE=secret")
            val report = ProjectIntelligence.scan(root)
            val file = ProjectIntelligence.searchMap(report.projectMap, "entry main").single()
            assertEquals("main.py", file.path)
            assertEquals(root.resolve("main.py").canonicalFile, ProjectIntelligence.resolveMapFile(root, file))
            val target = ProjectIntelligence.searchMap(report.projectMap, "declared npm").single()
            assertEquals(null, ProjectIntelligence.resolveMapFile(root, target))
            assertTrue(ProjectIntelligence.searchMap(report.projectMap, ".env").isEmpty())
            assertTrue(ProjectIntelligence.scan(root, 1).scanLimited)
        } finally { root.deleteRecursively() }
    }

    @Test fun rejectsSymlinkedManifestAndMapPathChangedAfterScan() {
        val root = Files.createTempDirectory("clydevibe-map-root").toFile()
        val outside = Files.createTempDirectory("clydevibe-map-outside").toFile()
        try {
            outside.resolve("package.json").writeText("""{"dependencies":{"private-dependency":"1"}}""")
            Files.createSymbolicLink(root.resolve("package.json").toPath(), outside.resolve("package.json").toPath())
            val file = root.resolve("main.py").apply { writeText("print(1)") }
            val report = ProjectIntelligence.scan(root)
            assertTrue(report.dependencies.isEmpty())
            assertFalse(report.projectMap.any { it.path == "package.json" })
            val entry = report.projectMap.single()
            file.delete()
            Files.createSymbolicLink(file.toPath(), outside.resolve("package.json").toPath())
            assertEquals(null, ProjectIntelligence.resolveMapFile(root, entry))
        } finally { root.deleteRecursively(); outside.deleteRecursively() }
    }

    @Test fun ignoresOversizedManifest() {
        val root = Files.createTempDirectory("clydevibe-large").toFile()
        try {
            root.resolve("package.json").writeText(" ".repeat(300 * 1024))
            val report = ProjectIntelligence.scan(root)
            assertTrue(report.dependencies.isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }
}
