package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CrystalDependencyMutationTest {
    @Test fun validatesShardNamesAndExactVersions() {
        assertNotNull(CrystalDependencyMutation.validate("dependencies", "radix", CrystalDependencyMutation.Action.SET, "0.4.1"))
        assertNull(CrystalDependencyMutation.validate("dependencies", "radix", CrystalDependencyMutation.Action.SET, "~> 0.4.1"))
        assertNull(CrystalDependencyMutation.validate("shards", "radix", CrystalDependencyMutation.Action.SET, "0.4.1"))
        assertNull(CrystalDependencyMutation.validate("dependencies", "radix", CrystalDependencyMutation.Action.REMOVE, "0.4.1"))
    }

    @Test fun realPreviewAppliesOnlyReviewedShardChangeAndRejectsRanges() {
        assumeTrue(runCatching {
            ProcessBuilder("bash", "-c", "command -v python3 && command -v git").start().waitFor() == 0
        }.getOrDefault(false))
        val root = Files.createTempDirectory("crystal-mutation").toFile()
        try {
            val manifest = File(root, "shard.yml")
            val original = """
                name: demo
                dependencies:
                  radix:
                    github: luislavena/radix
                    version: 0.4.0
                  kemal:
                    github: kemalcr/kemal
                    version: ~> 1.0.0
            """.trimIndent() + "\n"
            manifest.writeText(original)
            val lock = File(root, "shard.lock").apply { writeText("unchanged lock") }
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            val set = CrystalDependencyMutation.validate("dependencies", "radix", CrystalDependencyMutation.Action.SET, "0.4.1")!!
            val (code, output) = run(CrystalDependencyMutation.previewCommand(set))
            assertEquals(output, 0, code)
            assertEquals(original, manifest.readText())
            assertEquals("unchanged lock", lock.readText())
            File(root, "review.patch").writeText(ReviewedRepairPatch.parse(output).getOrThrow().text)
            assertEquals(0, run("git apply review.patch").first)
            assertTrue(manifest.readText().contains("version: 0.4.1"))
            assertTrue(manifest.readText().contains("version: ~> 1.0.0"))

            manifest.writeText(original)
            val remove = CrystalDependencyMutation.validate("dependencies", "radix", CrystalDependencyMutation.Action.REMOVE, null)!!
            val (removeCode, removeOutput) = run(CrystalDependencyMutation.previewCommand(remove))
            assertEquals(removeOutput, 0, removeCode)
            File(root, "remove.patch").writeText(ReviewedRepairPatch.parse(removeOutput).getOrThrow().text)
            assertEquals(0, run("git apply remove.patch").first)
            assertFalse(manifest.readText().contains("radix"))
            assertTrue(manifest.readText().contains("kemal"))

            manifest.writeText(original)
            val range = CrystalDependencyMutation.validate("dependencies", "kemal", CrystalDependencyMutation.Action.SET, "1.1.0")!!
            assertNotEquals(0, run(CrystalDependencyMutation.previewCommand(range)).first)
        } finally {
            root.deleteRecursively()
        }
    }
}
