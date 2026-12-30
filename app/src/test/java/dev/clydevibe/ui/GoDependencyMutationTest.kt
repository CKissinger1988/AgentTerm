package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class GoDependencyMutationTest {
    @Test fun validatesExplicitModuleAndVersion() {
        assertNotNull(GoDependencyMutation.validate("github.com/example/project/v2", GoDependencyMutation.Action.SET, "v2.1.0"))
        assertNotNull(GoDependencyMutation.validate("go.uber.org/zap", GoDependencyMutation.Action.SET, "v1.27.0-beta.1"))
        assertNull(GoDependencyMutation.validate("../local", GoDependencyMutation.Action.SET, "v1.0.0"))
        assertNull(GoDependencyMutation.validate("example.com/x", GoDependencyMutation.Action.SET, "1.0.0"))
        assertNull(GoDependencyMutation.validate("example.com/x", GoDependencyMutation.Action.SET, "v1.0"))
        assertNull(GoDependencyMutation.validate("example.com/x", GoDependencyMutation.Action.REMOVE, "v1.0.0"))
    }

    @Test fun commandIsOfflinePrivateAndOnlyPreviewsGoMod() {
        val request = GoDependencyMutation.validate("example.com/lib", GoDependencyMutation.Action.SET, "v1.2.3")!!
        val command = GoDependencyMutation.previewCommand(request)
        assertTrue(command.contains("GOTOOLCHAIN=local GOPROXY=off GOSUMDB=off GOWORK=off GOENV=off GOFLAGS="))
        assertTrue(command.contains("O_NOFOLLOW"))
        assertTrue(command.contains("go mod edit '-require=example.com/lib@v1.2.3'"))
        assertTrue(command.contains("diff --no-index --no-prefix"))
        assertFalse(command.contains("go mod tidy"))
        assertFalse(command.contains("git apply"))
    }

    @Test fun actualGoPreviewCreatesOnlyReviewableManifestPatch() {
        assumeTrue(runCatching {
            val p = ProcessBuilder("bash", "-c", "go version").redirectErrorStream(true).start()
            val text = p.inputStream.bufferedReader().readText()
            p.waitFor() == 0 && text.startsWith("go version go")
        }.getOrDefault(false))
        val root = Files.createTempDirectory("go-mutation").toFile()
        try {
            val original = "module example.com/app\n\ngo 1.23\n\nrequire example.com/old v1.0.0\n"
            val manifest = File(root, "go.mod").apply { writeText(original) }
            val sum = File(root, "go.sum").apply { writeText("keep this byte-for-byte\n") }
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            val request = GoDependencyMutation.validate("example.com/new", GoDependencyMutation.Action.SET, "v1.2.3")!!
            val (code, output) = run(GoDependencyMutation.previewCommand(request))
            assertEquals(output, 0, code)
            assertEquals(original, manifest.readText())
            assertEquals("keep this byte-for-byte\n", sum.readText())
            val patch = ReviewedRepairPatch.parse(output).getOrThrow()
            assertEquals(listOf("go.mod"), patch.paths)
            assertEquals(ReviewedRepairPatch.Operation.MODIFY, patch.changes.single().operation)
            File(root, "review.patch").writeText(patch.text)
            assertEquals(0, run("git apply --check review.patch").first)
            assertEquals(0, run("git apply review.patch").first)
            assertTrue(manifest.readText().contains("example.com/new v1.2.3"))
            assertEquals("keep this byte-for-byte\n", sum.readText())
            assertNotEquals(0, run(GoDependencyMutation.previewCommand(request)).first)

            manifest.writeText("module example.com/app\n\ngo 1.23\n")
            val emptyAdd = GoDependencyMutation.validate("example.com/fresh", GoDependencyMutation.Action.SET, "v1.0.0")!!
            val (emptyCode, emptyOutput) = run(GoDependencyMutation.previewCommand(emptyAdd))
            assertEquals(emptyOutput, 0, emptyCode)
            assertTrue(emptyOutput.contains("example.com/fresh v1.0.0"))
            assertEquals("module example.com/app\n\ngo 1.23\n", manifest.readText())

            manifest.writeText("module example.com/app\n\ngo 1.23\n\nrequire example.com/indirect v1.0.0 // indirect\n")
            val indirectChange = GoDependencyMutation.validate("example.com/indirect", GoDependencyMutation.Action.SET, "v1.1.0")!!
            val (indirectCode, indirectOutput) = run(GoDependencyMutation.previewCommand(indirectChange))
            assertEquals(indirectOutput, 0, indirectCode)
            assertTrue(indirectOutput.contains("example.com/indirect v1.1.0 // indirect"))

            manifest.writeText("module example.com/app\n\ngo 1.23\n\nrequire example.com/solo v1.0.0\n")
            val removeLast = GoDependencyMutation.validate("example.com/solo", GoDependencyMutation.Action.REMOVE, null)!!
            val (removeCode, removeOutput) = run(GoDependencyMutation.previewCommand(removeLast))
            assertEquals(removeOutput, 0, removeCode)
            assertTrue(removeOutput.contains("example.com/solo v1.0.0"))
            assertEquals("module example.com/app\n\ngo 1.23\n\nrequire example.com/solo v1.0.0\n", manifest.readText())

            manifest.writeText("module example.com/app\n\nrequire (\n example.com/old v1.0.0\n example.com/old v1.1.0\n)\n")
            assertNotEquals(0, run(GoDependencyMutation.previewCommand(request)).first)
            manifest.delete()
            Files.createSymbolicLink(manifest.toPath(), sum.toPath())
            assertNotEquals(0, run(GoDependencyMutation.previewCommand(request)).first)
        } finally { root.deleteRecursively() }
    }
}
