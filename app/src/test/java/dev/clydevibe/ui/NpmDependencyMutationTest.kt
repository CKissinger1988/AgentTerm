package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.file.Files

class NpmDependencyMutationTest {
    @Test fun allowsOnlyExplicitRegistryNamesExactVersionsAndKnownSections() {
        val set = NpmDependencyMutation.Action.SET
        val remove = NpmDependencyMutation.Action.REMOVE
        assertNotNull(NpmDependencyMutation.validate("dependencies", "@scope/foo.bar", set, "1.2.3-beta.1"))
        assertNotNull(NpmDependencyMutation.validate("devDependencies", "foo", remove, null))
        assertNull(NpmDependencyMutation.validate("scripts", "foo", set, "1.2.3"))
        assertNull(NpmDependencyMutation.validate("dependencies", "foo]bar", set, "1.2.3"))
        assertNull(NpmDependencyMutation.validate("dependencies", "-foo", set, "1.2.3"))
        assertNull(NpmDependencyMutation.validate("dependencies", "foo", set, "^1.2.3"))
        assertNull(NpmDependencyMutation.validate("dependencies", "foo", set, "https://example.org/pkg"))
        assertNull(NpmDependencyMutation.validate("dependencies", "foo", remove, "1.2.3"))
    }

    @Test fun preparationIsOfflinePrivateAndNeverAppliesDiff() {
        val request = NpmDependencyMutation.validate("dependencies", "@scope/foo.bar", NpmDependencyMutation.Action.SET, "1.2.3")!!
        val command = NpmDependencyMutation.previewCommand(request)
        assertTrue(command.contains("python3 -I"))
        assertFalse(command.contains("npm pkg"))
        assertTrue(command.contains("O_NOFOLLOW"))
        assertTrue(command.contains("'dependencies' '@scope/foo.bar' 'SET' '1.2.3'"))
        assertTrue(command.contains("diff --no-index --no-prefix"))
        assertFalse(command.contains("git apply"))
        assertFalse(command.contains("npm install"))
    }
    @Test fun realPreviewAppliesOnlyReviewedManifestChangeAndRejectsMalformedInput() {
        assumeTrue(runCatching { ProcessBuilder("bash", "-c", "command -v python3 && command -v git").start().waitFor() == 0 }.getOrDefault(false))
        val root = Files.createTempDirectory("npm-mutation").toFile()
        try {
            val manifest = File(root, "package.json")
            val original = """{"name":"test","dependencies":{"@scope/foo.bar":"1.0.0","keep":"2.0.0"},"scripts":{"build":"echo unchanged"}}""" + "\n"
            val lock = File(root, "package-lock.json").apply { writeText("unchanged lock") }
            manifest.writeText(original)
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            val request = NpmDependencyMutation.validate("dependencies", "@scope/foo.bar", NpmDependencyMutation.Action.SET, "1.2.3")!!
            val (code, output) = run(NpmDependencyMutation.previewCommand(request))
            assertEquals(output, 0, code)
            assertEquals(original, manifest.readText())
            assertEquals("unchanged lock", lock.readText())
            val patch = ReviewedRepairPatch.parse(output).getOrThrow()
            assertEquals(listOf("package.json"), patch.paths)
            assertEquals(ReviewedRepairPatch.Operation.MODIFY, patch.changes.single().operation)
            val patchFile = File(root, "review.patch").apply { writeText(patch.text) }
            assertEquals(0, run("git apply --check review.patch").first)
            assertEquals(0, run("git apply review.patch").first)
            assertTrue(manifest.readText().contains("\"@scope/foo.bar\": \"1.2.3\""))
            assertTrue(manifest.readText().contains("\"keep\": \"2.0.0\""))
            assertTrue(manifest.readText().contains("echo unchanged"))
            assertEquals("unchanged lock", lock.readText())
            assertNotEquals(0, run(NpmDependencyMutation.previewCommand(request)).first)
            manifest.writeText("""{"dependencies":{},"dependencies":{}}""")
            assertNotEquals(0, run(NpmDependencyMutation.previewCommand(request)).first)
            patchFile.delete()
        } finally {
            root.deleteRecursively()
        }
    }
}
