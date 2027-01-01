package dev.clydevibe.ui

import java.nio.file.Files
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class WorkflowRecipePreviewTest {
    @Test fun pythonTestFallbackUsesPython3() {
        assertTrue(WorkflowRecipePreview.command("test").contains("python3 -m pytest"))
    }
    @Test fun exactStepsAndCandidatePresenceWithoutReadingScriptsOrRunningThem() {
        val root = Files.createTempDirectory("recipe-dry-run").toFile().canonicalFile
        val external = Files.createTempDirectory("recipe-dry-run-outside").toFile().canonicalFile
        try {
            val sentinel = root.resolve("must-not-exist")
            val manifest = root.resolve("package.json").apply {
                writeText("""{"scripts":{"build":"touch ${sentinel.path}"}}""")
            }
            external.resolve("build.gradle").writeText("untrusted")
            Files.createSymbolicLink(root.resolve("build.gradle").toPath(), external.resolve("build.gradle").toPath())
            val recipe = WorkflowRecipe.validate(UUID.randomUUID().toString(), "Focused", listOf("build", "test"), true)!!
            val contents = manifest.readText()
            val plan = WorkflowRecipePreview.inspect(root, recipe, false, false)!!
            assertEquals(listOf("build", "test"), plan.steps.map { it.task })
            assertTrue(plan.steps.all { it.requiresApproval })
            assertEquals(WorkflowRecipePreview.command("build"), plan.steps.first().command)
            assertEquals(WorkflowRecipePreview.Presence.REGULAR, plan.candidates.single { it.path == "package.json" }.presence)
            assertEquals(WorkflowRecipePreview.Presence.LINKED_OR_UNAVAILABLE, plan.candidates.single { it.path == "build.gradle" }.presence)
            assertTrue(WorkflowRecipePreview.render(plan).contains("Provider: none"))
            assertEquals(contents, manifest.readText())
            assertFalse(sentinel.exists())
            assertFalse(WorkflowRecipePreview.render(plan).contains("touch"))
            root.resolve("go.mod").writeText("module demo")
            assertNotEquals(plan, WorkflowRecipePreview.inspect(root, recipe, false, false))
            assertNotEquals(plan, WorkflowRecipePreview.inspect(root, recipe, true, false))
            val ungated = WorkflowRecipePreview.inspect(root, recipe.copy(reviewBetweenSteps = false), false, false)!!
            assertTrue(ungated.steps.first().requiresApproval)
            assertFalse(ungated.steps[1].requiresApproval)
            assertNull(WorkflowRecipePreview.inspect(root, recipe.copy(steps = listOf("unknown")), false, false))
        } finally {
            root.deleteRecursively()
            external.deleteRecursively()
        }
    }
}
