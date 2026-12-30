package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class ProjectAgentContextTest {
    private val report = ProjectIntelligence.Report(
        name = "project", root = "/private/root/project", stack = listOf("Node.js"),
        languages = listOf("TypeScript (3)"), manifests = listOf("package.json"),
        dependencies = listOf("lodash — npm https://private-credential@example.invalid", "bad\nname — npm 1"),
        entryPoints = listOf("src/index.ts"), runTargets = listOf("npm run build — SECRET=very_private"),
        filesInspected = 17, projectMap = emptyList(), scanLimited = true,
    )

    @Test fun compactContextOmitsRawManifestValuesAndAbsoluteRoot() {
        val context = ProjectAgentContext.create(report, 1_000)
        assertTrue(context.contains("1970-01-01T00:00:01Z"))
        assertTrue(context.contains("bounded partial scan"))
        assertTrue(context.contains("src/index.ts"))
        assertTrue(context.contains("npm run build"))
        assertTrue(context.contains("lodash"))
        assertFalse(context.contains("private-credential"))
        assertFalse(context.contains("very_private"))
        assertFalse(context.contains("/private/root"))
        assertFalse(context.contains("bad\nname"))
    }

    @Test fun contextLengthIsBoundedAndRetainsCaution() {
        val big = List(100) { "entry-${it}-" + "x".repeat(125) }
        val context = ProjectAgentContext.create(report.copy(manifests = big, entryPoints = big,
            dependencies = big, runTargets = big), 1_000)
        assertTrue(context.length <= ProjectAgentContext.MAX_CHARS)
        assertTrue(context.contains("Do not execute targets"))
        assertTrue(context.contains("Additional entries omitted"))
    }
}
