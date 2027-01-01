package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DenoDependencyMutationTest {
    @Test fun validatesAliasesRegistriesAndExactVersions() {
        assertNotNull(DenoDependencyMutation.validate("fast-check", DenoDependencyMutation.Action.SET, null, null, "3.8.1"))
        assertNotNull(DenoDependencyMutation.validate("fresh", DenoDependencyMutation.Action.ADD, "jsr", "@std/cli", "1.0.19"))
        assertNotNull(DenoDependencyMutation.validate("fast-check", DenoDependencyMutation.Action.REMOVE, null, null, null))
        assertNull(DenoDependencyMutation.validate("fast-check", DenoDependencyMutation.Action.SET, null, null, "^3.8.1"))
        assertNull(DenoDependencyMutation.validate("fast-check", DenoDependencyMutation.Action.ADD, "https", "fast-check", "3.8.1"))
        assertNull(DenoDependencyMutation.validate("fast-check", DenoDependencyMutation.Action.REMOVE, null, null, "3.8.1"))
    }

    @Test fun preparationIsOfflinePrivateAndNeverAppliesDiff() {
        val request = DenoDependencyMutation.validate("fast-check", DenoDependencyMutation.Action.SET, null, null, "3.8.1")!!
        val command = DenoDependencyMutation.previewCommand(request)
        assertTrue(command.contains("python3 -I"))
        assertTrue(command.contains("O_NOFOLLOW"))
        assertTrue(command.contains("'fast-check' 'SET' '' '' '3.8.1'"))
        assertTrue(command.contains("git --no-pager diff --no-index"))
        assertFalse(command.contains("git apply"))
        assertFalse(command.contains("deno add"))
    }

    @Test fun realPreviewAppliesOnlyReviewedDenoImportChangeAndRejectsRanges() {
        assumeTrue(runCatching {
            ProcessBuilder("bash", "-c", "command -v python3 && command -v git").start().waitFor() == 0
        }.getOrDefault(false))
        val root = Files.createTempDirectory("deno-mutation").toFile()
        try {
            val manifest = File(root, "deno.json")
            val original = """
                {
                  "imports": {
                    "fast-check": "npm:fast-check@3.8.0",
                    "@std/cli": "jsr:@std/cli@^1.0.19",
                    "local/": "./local/"
                  }
                }
            """.trimIndent() + "\n"
            manifest.writeText(original)
            val lock = File(root, "deno.lock").apply { writeText("unchanged lock") }
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            val set = DenoDependencyMutation.validate("fast-check", DenoDependencyMutation.Action.SET, null, null, "3.8.1")!!
            val (code, output) = run(DenoDependencyMutation.previewCommand(set))
            assertEquals(output, 0, code)
            assertEquals(original, manifest.readText())
            assertEquals("unchanged lock", lock.readText())
            val patch = ReviewedRepairPatch.parse(output).getOrThrow()
            assertEquals(listOf("deno.json"), patch.paths)
            File(root, "review.patch").writeText(patch.text)
            assertEquals(0, run("git apply review.patch").first)
            assertTrue(manifest.readText().contains("npm:fast-check@3.8.1"))
            assertTrue(manifest.readText().contains("jsr:@std/cli@^1.0.19"))

            manifest.writeText(original)
            val add = DenoDependencyMutation.validate("typescript", DenoDependencyMutation.Action.ADD, "npm", "typescript", "5.8.3")!!
            val (addCode, addOutput) = run(DenoDependencyMutation.previewCommand(add))
            assertEquals(addOutput, 0, addCode)
            File(root, "add.patch").writeText(ReviewedRepairPatch.parse(addOutput).getOrThrow().text)
            assertEquals(0, run("git apply add.patch").first)
            assertTrue(manifest.readText().contains("\"typescript\": \"npm:typescript@5.8.3\""))

            manifest.writeText(original)
            val remove = DenoDependencyMutation.validate("fast-check", DenoDependencyMutation.Action.REMOVE, null, null, null)!!
            val (removeCode, removeOutput) = run(DenoDependencyMutation.previewCommand(remove))
            assertEquals(removeOutput, 0, removeCode)
            File(root, "remove.patch").writeText(ReviewedRepairPatch.parse(removeOutput).getOrThrow().text)
            assertEquals(0, run("git apply remove.patch").first)
            assertFalse(manifest.readText().contains("fast-check"))
            assertTrue(manifest.readText().contains("@std/cli"))

            manifest.writeText(original)
            val range = DenoDependencyMutation.validate("@std/cli", DenoDependencyMutation.Action.SET, null, null, "1.0.19")!!
            assertNotEquals(0, run(DenoDependencyMutation.previewCommand(range)).first)
            File(root, "deno.jsonc").writeText("{}\n")
            assertNotEquals(0, run(DenoDependencyMutation.previewCommand(set)).first)
        } finally {
            root.deleteRecursively()
        }
    }
}
