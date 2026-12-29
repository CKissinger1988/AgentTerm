package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ProjectIntelligenceTest {
    @Test fun detectsCommonBuildSystemsAndLanguages() {
        val root = Files.createTempDirectory("clydevibe-project").toFile()
        try {
            root.resolve("package.json").writeText("{\"name\":\"demo\"}")
            root.resolve("pnpm-lock.yaml").writeText("lockfileVersion: '9.0'")
            root.resolve("src").mkdirs()
            root.resolve("src/App.tsx").writeText("export default function App() {}")
            root.resolve("src/main.kt").writeText("fun main() {}")
            root.resolve("node_modules").mkdirs()
            root.resolve("node_modules/ignored.js").writeText("ignored")
            val report = ProjectIntelligence.scan(root)
            assertTrue(report.stack.contains("Node.js"))
            assertTrue(report.stack.contains("pnpm"))
            assertTrue(report.languages.contains("Kotlin (1)"))
            assertTrue(report.languages.contains("TypeScript/React (1)"))
            assertEquals(listOf("package.json", "pnpm-lock.yaml"), report.manifests)
            assertEquals(4, report.filesInspected)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun handlesUnknownAndEmptyProjects() {
        val root = Files.createTempDirectory("clydevibe-empty").toFile()
        try {
            val report = ProjectIntelligence.scan(root)
            assertTrue(report.stack.isEmpty())
            assertTrue(report.languages.isEmpty())
            assertTrue(report.manifests.isEmpty())
            assertEquals(0, report.filesInspected)
        } finally {
            root.deleteRecursively()
        }
    }
}
