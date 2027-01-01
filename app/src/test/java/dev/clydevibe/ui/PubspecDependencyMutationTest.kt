package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PubspecDependencyMutationTest {
    @Test fun validatesNamesExactVersionsAndKnownSections() {
        val set = PubspecDependencyMutation.Action.SET
        val remove = PubspecDependencyMutation.Action.REMOVE
        assertNotNull(PubspecDependencyMutation.validate("dependencies", "http", set, "1.2.2"))
        assertNotNull(PubspecDependencyMutation.validate("dev_dependencies", "test", set, "1.25.8"))
        assertNull(PubspecDependencyMutation.validate("dependency_overrides", "http", set, "1.2.2"))
        assertNull(PubspecDependencyMutation.validate("dependencies", "Http", set, "1.2.2"))
        assertNull(PubspecDependencyMutation.validate("dependencies", "http", set, "^1.2.2"))
        assertNull(PubspecDependencyMutation.validate("dependencies", "http", set, "1.2"))
        assertNull(PubspecDependencyMutation.validate("dependencies", "http", remove, "1.2.2"))
    }

    @Test fun preparationIsOfflinePrivateAndNeverAppliesDiff() {
        val request = PubspecDependencyMutation.validate("dependencies", "http", PubspecDependencyMutation.Action.SET, "1.2.2")!!
        val command = PubspecDependencyMutation.previewCommand(request)
        assertTrue(command.contains("python3 -I"))
        assertTrue(command.contains("O_NOFOLLOW"))
        assertTrue(command.contains("'dependencies' 'http' 'SET' '1.2.2'"))
        assertTrue(command.contains("git --no-pager diff --no-index"))
        assertFalse(command.contains("git apply"))
        assertFalse(command.contains("dart pub"))
        assertFalse(command.contains("flutter pub"))
    }

    @Test fun realPreviewAppliesOnlyReviewedPubspecChangeAndRejectsUnsupportedForms() {
        assumeTrue(runCatching {
            ProcessBuilder("bash", "-c", "command -v python3 && command -v git").start().waitFor() == 0
        }.getOrDefault(false))
        val root = Files.createTempDirectory("pubspec-mutation").toFile()
        try {
            val manifest = File(root, "pubspec.yaml")
            val original = """
                name: demo
                dependencies:
                  http: 1.2.1
                  path:
                    version: 1.9.0
                  flutter:
                    sdk: flutter
                dev_dependencies:
                  test: ^1.25.0
            """.trimIndent() + "\n"
            manifest.writeText(original)
            val lock = File(root, "pubspec.lock").apply { writeText("unchanged lock") }
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun set(section: String = "dependencies", name: String = "http", version: String = "1.2.2") =
                PubspecDependencyMutation.validate(section, name, PubspecDependencyMutation.Action.SET, version)!!

            val (code, output) = run(PubspecDependencyMutation.previewCommand(set()))
            assertEquals(output, 0, code)
            assertEquals(original, manifest.readText())
            assertEquals("unchanged lock", lock.readText())
            val patch = ReviewedRepairPatch.parse(output).getOrThrow()
            assertEquals(listOf("pubspec.yaml"), patch.paths)
            File(root, "review.patch").writeText(patch.text)
            assertEquals(0, run("git apply review.patch").first)
            assertTrue(manifest.readText().contains("http: 1.2.2"))
            assertTrue(manifest.readText().contains("version: 1.9.0"))
            assertTrue(manifest.readText().contains("sdk: flutter"))

            manifest.writeText(original)
            val block = set("dependencies", "path", "1.9.1")
            val (blockCode, blockOutput) = run(PubspecDependencyMutation.previewCommand(block))
            assertEquals(blockOutput, 0, blockCode)
            File(root, "block.patch").writeText(ReviewedRepairPatch.parse(blockOutput).getOrThrow().text)
            assertEquals(0, run("git apply block.patch").first)
            assertTrue(manifest.readText().contains("version: 1.9.1"))

            manifest.writeText(original)
            val add = set("dependencies", "collection", "1.19.0")
            val (addCode, addOutput) = run(PubspecDependencyMutation.previewCommand(add))
            assertEquals(addOutput, 0, addCode)
            File(root, "add.patch").writeText(ReviewedRepairPatch.parse(addOutput).getOrThrow().text)
            assertEquals(0, run("git apply add.patch").first)
            assertTrue(manifest.readText().contains("collection: 1.19.0"))

            manifest.writeText(original)
            val remove = PubspecDependencyMutation.validate("dependencies", "path", PubspecDependencyMutation.Action.REMOVE, null)!!
            val (removeCode, removeOutput) = run(PubspecDependencyMutation.previewCommand(remove))
            assertEquals(removeOutput, 0, removeCode)
            File(root, "remove.patch").writeText(ReviewedRepairPatch.parse(removeOutput).getOrThrow().text)
            assertEquals(0, run("git apply remove.patch").first)
            assertFalse(manifest.readText().contains("path:"))
            assertTrue(manifest.readText().contains("http: 1.2.1"))

            manifest.writeText(original)
            assertNotEquals(0, run(PubspecDependencyMutation.previewCommand(set("dev_dependencies", "test", "1.25.8"))).first)
            assertNotEquals(0, run(PubspecDependencyMutation.previewCommand(set("dependencies", "flutter", "3.0.0"))).first)
            manifest.writeText("name: demo\ndependency_overrides:\n  http: 1.2.1\n")
            assertNotEquals(0, run(PubspecDependencyMutation.previewCommand(set())).first)
            manifest.delete()
            Files.createSymbolicLink(manifest.toPath(), File(root, "review.patch").toPath())
            assertNotEquals(0, run(PubspecDependencyMutation.previewCommand(set())).first)
        } finally {
            root.deleteRecursively()
        }
    }
}
