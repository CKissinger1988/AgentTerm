package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ComposerDependencyMutationTest {
    @Test fun validatesNamesExactVersionsAndKnownSections() {
        val set = ComposerDependencyMutation.Action.SET
        val remove = ComposerDependencyMutation.Action.REMOVE
        listOf("3.7.0", "v11.2.0-RC1", "0.0.0", "1.0.0-alpha.1+build.5", "1.0.0-0A").forEach {
            assertTrue("valid: $it", ComposerDependencyMutation.validVersion(it))
        }
        listOf("", "3.7", "3.7.0.1", "^3.7.0", "~3.7.0", ">=3.7.0", "3.*", "*", "3.07.0", "v03.7.0", "3.7.0-01", "3.7.0-alpha.01", "3.7.0+bad tag", "3.7.0".repeat(20)).forEach {
            assertFalse("invalid: $it", ComposerDependencyMutation.validVersion(it))
        }
        assertNotNull(ComposerDependencyMutation.validate("require", "monolog/monolog", set, "3.7.0"))
        assertNotNull(ComposerDependencyMutation.validate("require-dev", "phpunit/phpunit", set, "v11.2.0-RC1"))
        assertNull(ComposerDependencyMutation.validate("scripts", "monolog/monolog", set, "3.7.0"))
        assertNull(ComposerDependencyMutation.validate("require", "Monolog/Monolog", set, "3.7.0"))
        assertNull(ComposerDependencyMutation.validate("require", "monolog", set, "3.7.0"))
        assertNull(ComposerDependencyMutation.validate("require", "monolog/monolog", set, "^3.7"))
        assertNull(ComposerDependencyMutation.validate("require", "monolog/monolog", set, "3.07.0"))
        assertNull(ComposerDependencyMutation.validate("require", "monolog/monolog", remove, "3.7.0"))
    }

    @Test fun preparationIsOfflinePrivateAndNeverAppliesDiff() {
        val request = ComposerDependencyMutation.validate("require", "monolog/monolog", ComposerDependencyMutation.Action.SET, "3.7.0")!!
        val command = ComposerDependencyMutation.previewCommand(request)
        assertTrue(command.contains("python3 -I"))
        assertTrue(command.contains("O_NOFOLLOW"))
        assertTrue(command.contains("'require' 'monolog/monolog' 'SET' '3.7.0'"))
        assertTrue(command.contains("git --no-pager diff --no-index"))
        assertFalse(command.contains("git apply"))
        assertFalse(command.contains("composer require"))
        assertFalse(command.contains("composer install"))
    }

    @Test fun realPreviewAppliesOnlyReviewedComposerChangeAndRejectsMalformedInput() {
        assumeTrue(runCatching {
            ProcessBuilder("bash", "-c", "command -v python3 && command -v git").start().waitFor() == 0
        }.getOrDefault(false))
        val root = Files.createTempDirectory("composer-mutation").toFile()
        try {
            val manifest = File(root, "composer.json")
            val original = """
                {
                    "name": "demo/app",
                    "require": {
                        "php": ">=8.2",
                        "monolog/monolog": "3.6.0"
                    },
                    "require-dev": {
                        "phpunit/phpunit": "^11.0"
                    },
                    "autoload": {
                        "psr-4": {
                            "Demo\\": "src/"
                        }
                    }
                }
            """.trimIndent() + "\n"
            manifest.writeText(original)
            val lock = File(root, "composer.lock").apply { writeText("unchanged lock") }
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun set(section: String = "require", name: String = "monolog/monolog", version: String = "3.7.0") =
                ComposerDependencyMutation.validate(section, name, ComposerDependencyMutation.Action.SET, version)!!

            val (code, output) = run(ComposerDependencyMutation.previewCommand(set()))
            assertEquals(output, 0, code)
            assertEquals(original, manifest.readText())
            assertEquals("unchanged lock", lock.readText())
            val patch = ReviewedRepairPatch.parse(output).getOrThrow()
            assertEquals(listOf("composer.json"), patch.paths)
            assertEquals(ReviewedRepairPatch.Operation.MODIFY, patch.changes.single().operation)
            File(root, "review.patch").writeText(patch.text)
            assertEquals(0, run("git apply --check review.patch").first)
            assertEquals(0, run("git apply review.patch").first)
            assertTrue(manifest.readText().contains("\"monolog/monolog\": \"3.7.0\""))
            assertTrue(manifest.readText().contains("\"phpunit/phpunit\": \"^11.0\""))
            assertTrue(manifest.readText().contains("\"Demo\\\\\": \"src/\""))
            assertNotEquals(0, run(ComposerDependencyMutation.previewCommand(set())).first)

            manifest.writeText(original)
            val add = set("require", "guzzlehttp/guzzle", "7.9.2")
            val (addCode, addOutput) = run(ComposerDependencyMutation.previewCommand(add))
            assertEquals(addOutput, 0, addCode)
            val addPatch = ReviewedRepairPatch.parse(addOutput).getOrThrow()
            File(root, "add.patch").writeText(addPatch.text)
            assertEquals(0, run("git apply add.patch").first)
            assertTrue(manifest.readText().contains("\"guzzlehttp/guzzle\": \"7.9.2\""))

            manifest.writeText(original)
            val remove = ComposerDependencyMutation.validate("require", "monolog/monolog", ComposerDependencyMutation.Action.REMOVE, null)!!
            val (removeCode, removeOutput) = run(ComposerDependencyMutation.previewCommand(remove))
            assertEquals(removeOutput, 0, removeCode)
            val removePatch = ReviewedRepairPatch.parse(removeOutput).getOrThrow()
            File(root, "remove.patch").writeText(removePatch.text)
            assertEquals(0, run("git apply remove.patch").first)
            assertFalse(manifest.readText().contains("monolog/monolog"))
            assertNotEquals(0, run(ComposerDependencyMutation.previewCommand(remove)).first)

            listOf(
                "{\"require\":{\"monolog/monolog\":\"^3.0\"}}",
                "{\"require\":{\"monolog/monolog\":\"3.6.0-01\"}}",
                "{\"require\":{\"monolog/monolog\":3}}",
                "{\"require\":{\"monolog/monolog\":\"3.6.0\",\"monolog/monolog\":\"3.7.0\"}}",
                "{\"require\":[]}",
                "[]",
                "{\"require\":{\"monolog/monolog\":\"3.6.0\"},}"
            ).forEach { contents ->
                manifest.writeText(contents)
                assertNotEquals("accepted: $contents", 0, run(ComposerDependencyMutation.previewCommand(set("require", "monolog/monolog", "3.7.0"))).first)
            }
            manifest.writeText("{\"require\":{\"monolog/monolog\":\"3.6.0\"}}")
            manifest.delete()
            Files.createSymbolicLink(manifest.toPath(), File(root, "review.patch").toPath())
            assertNotEquals(0, run(ComposerDependencyMutation.previewCommand(set())).first)
            manifest.delete()
            manifest.writeBytes(byteArrayOf(0xff.toByte(), 0xfe.toByte()))
            assertNotEquals(0, run(ComposerDependencyMutation.previewCommand(set())).first)
        } finally { root.deleteRecursively() }
    }
}
