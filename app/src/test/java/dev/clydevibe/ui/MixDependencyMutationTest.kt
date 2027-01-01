package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class MixDependencyMutationTest {
    @Test fun validatesNamesAndExactVersions() {
        assertNotNull(MixDependencyMutation.validate("jason", MixDependencyMutation.Action.SET, "1.4.4"))
        assertNull(MixDependencyMutation.validate("Jason", MixDependencyMutation.Action.SET, "1.4.4"))
        assertNull(MixDependencyMutation.validate("jason", MixDependencyMutation.Action.SET, "~> 1.4"))
        assertNull(MixDependencyMutation.validate("jason", MixDependencyMutation.Action.REMOVE, "1.4.4"))
    }

    @Test fun preparationIsOfflinePrivateAndNeverAppliesDiff() {
        val request = MixDependencyMutation.validate("jason", MixDependencyMutation.Action.SET, "1.4.4")!!
        val command = MixDependencyMutation.previewCommand(request)
        assertTrue(command.contains("python3 -I"))
        assertTrue(command.contains("O_NOFOLLOW"))
        assertTrue(command.contains("'jason' 'SET' '1.4.4'"))
        assertFalse(command.contains("git apply"))
        assertFalse(command.contains("mix deps"))
    }

    @Test fun realPreviewAppliesOnlyReviewedMixChangeAndRejectsRanges() {
        assumeTrue(runCatching {
            ProcessBuilder("bash", "-c", "command -v python3 && command -v git").start().waitFor() == 0
        }.getOrDefault(false))
        val root = Files.createTempDirectory("mix-mutation").toFile()
        try {
            val manifest = File(root, "mix.exs")
            val original = """
                defmodule Demo.MixProject do
                  defp deps do
                    [
                      {:jason, "== 1.4.1"},
                      {:plug, "~> 1.14"}
                    ]
                  end
                end
            """.trimIndent() + "\n"
            manifest.writeText(original)
            val lock = File(root, "mix.lock").apply { writeText("unchanged lock") }
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            val set = MixDependencyMutation.validate("jason", MixDependencyMutation.Action.SET, "1.4.4")!!
            val (code, output) = run(MixDependencyMutation.previewCommand(set))
            assertEquals(output, 0, code)
            assertEquals(original, manifest.readText())
            assertEquals("unchanged lock", lock.readText())
            File(root, "review.patch").writeText(ReviewedRepairPatch.parse(output).getOrThrow().text)
            assertEquals(0, run("git apply review.patch").first)
            assertTrue(manifest.readText().contains("{:jason, \"== 1.4.4\"}"))
            assertTrue(manifest.readText().contains("{:plug, \"~> 1.14\"}"))

            manifest.writeText(original)
            val add = MixDependencyMutation.validate("decimal", MixDependencyMutation.Action.SET, "2.1.1")!!
            val (addCode, addOutput) = run(MixDependencyMutation.previewCommand(add))
            assertEquals(addOutput, 0, addCode)
            File(root, "add.patch").writeText(ReviewedRepairPatch.parse(addOutput).getOrThrow().text)
            assertEquals(0, run("git apply add.patch").first)
            assertTrue(manifest.readText().contains("{:decimal, \"== 2.1.1\"}"))

            manifest.writeText(original)
            val remove = MixDependencyMutation.validate("jason", MixDependencyMutation.Action.REMOVE, null)!!
            val (removeCode, removeOutput) = run(MixDependencyMutation.previewCommand(remove))
            assertEquals(removeOutput, 0, removeCode)
            File(root, "remove.patch").writeText(ReviewedRepairPatch.parse(removeOutput).getOrThrow().text)
            assertEquals(0, run("git apply remove.patch").first)
            assertFalse(manifest.readText().contains("jason"))

            manifest.writeText(original)
            val range = MixDependencyMutation.validate("plug", MixDependencyMutation.Action.SET, "1.15.0")!!
            assertNotEquals(0, run(MixDependencyMutation.previewCommand(range)).first)
        } finally {
            root.deleteRecursively()
        }
    }
}
