package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PythonRequirementMutationTest {
    @Test fun validatesNamesAndExactPep440Subset() {
        val set = PythonRequirementMutation.Action.SET
        val remove = PythonRequirementMutation.Action.REMOVE
        assertNotNull(PythonRequirementMutation.validate("Foo_bar", set, "2.1.0rc1"))
        assertEquals("foo-bar", PythonRequirementMutation.normalizeName("Foo_bar"))
        assertNotNull(PythonRequirementMutation.validate("pkg", set, "1!2.0.post1.dev2+local.1"))
        assertNull(PythonRequirementMutation.validate("../pkg", set, "1.0"))
        assertNull(PythonRequirementMutation.validate("pkg", set, "1.0; python_version>='3'"))
        assertNull(PythonRequirementMutation.validate("pkg", set, "~=1.0"))
        assertNull(PythonRequirementMutation.validate("pkg", remove, "1.0"))
    }

    @Test fun commandIsPrivateAndDoesNotInvokePip() {
        val request = PythonRequirementMutation.validate("Foo_bar", PythonRequirementMutation.Action.SET, "2.1.0")!!
        val command = PythonRequirementMutation.previewCommand(request)
        assertTrue(command.contains("O_NOFOLLOW"))
        assertTrue(command.contains("git --no-pager diff --no-index"))
        assertFalse(command.contains("pip install"))
        assertFalse(command.contains("git apply"))
    }

    @Test fun realPreviewPreservesUnrelatedLinesAndRejectsAmbiguousInputs() {
        assumeTrue(runCatching {
            ProcessBuilder("bash", "-c", "command -v python3 && command -v git").start().waitFor() == 0
        }.getOrDefault(false))
        val root = Files.createTempDirectory("requirements-mutation").toFile()
        try {
            val manifest = File(root, "requirements.txt")
            val original = "# keep header\nFoo_bar==1.0.0  # keep annotation\nrequests>=2.31\nuvicorn[standard]>=0.30 ; python_version >= '3.11'\ndirect-pkg @ https://example.test/direct.whl\n"
            manifest.writeText(original)
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun set(version: String = "2.0.0") = PythonRequirementMutation.validate("foo-bar", PythonRequirementMutation.Action.SET, version)!!
            val (code, output) = run(PythonRequirementMutation.previewCommand(set()))
            assertEquals(output, 0, code)
            assertEquals(original, manifest.readText())
            val patch = ReviewedRepairPatch.parse(output).getOrThrow()
            assertEquals(listOf("requirements.txt"), patch.paths)
            assertEquals(ReviewedRepairPatch.Operation.MODIFY, patch.changes.single().operation)
            File(root, "review.patch").writeText(patch.text)
            assertEquals(0, run("git apply --check review.patch").first)
            assertEquals(0, run("git apply review.patch").first)
            assertEquals("# keep header\nFoo_bar==2.0.0  # keep annotation\nrequests>=2.31\nuvicorn[standard]>=0.30 ; python_version >= '3.11'\ndirect-pkg @ https://example.test/direct.whl\n", manifest.readText())
            assertNotEquals(0, run(PythonRequirementMutation.previewCommand(set())).first)

            val remove = PythonRequirementMutation.validate("FOO.BAR", PythonRequirementMutation.Action.REMOVE, null)!!
            val (removeCode, removeOutput) = run(PythonRequirementMutation.previewCommand(remove))
            assertEquals(removeOutput, 0, removeCode)
            val removePatch = ReviewedRepairPatch.parse(removeOutput).getOrThrow()
            File(root, "remove.patch").writeText(removePatch.text)
            assertEquals(0, run("git apply remove.patch").first)
            assertEquals("# keep header\nrequests>=2.31\nuvicorn[standard]>=0.30 ; python_version >= '3.11'\ndirect-pkg @ https://example.test/direct.whl\n", manifest.readText())

            manifest.writeText("# retained\nrequests>=2.31")
            val add = PythonRequirementMutation.validate("My_Pkg", PythonRequirementMutation.Action.SET, "1.4.2")!!
            val (addCode, addOutput) = run(PythonRequirementMutation.previewCommand(add))
            assertEquals(addOutput, 0, addCode)
            assertTrue(addOutput.contains("+My_Pkg==1.4.2"))
            assertEquals("# retained\nrequests>=2.31", manifest.readText())

            listOf(
                "foo_bar==1.0\nfoo-bar==2.0\n", // normalized duplicate
                "foo-bar[extra]==1.0\n", "foo-bar>=1.0\n", "foo-bar @ https://example.test/pkg.whl\n",
                "foo-bar==1.0; python_version >= '3.11'\n", "foo-bar==1.0 --hash=sha256:abc\n",
                "foo-bar==1.0,>=2.0\n", "foo-bar==1.0===2.0\n",
                "foo-bar>=1.0 \\\n  extra-condition\n", "unrelated==1.0 \\",
                "https://example.test/pkg.whl#egg=foo-bar\n", "git+https://example.test/repo#egg=foo-bar\n",
                "file:///tmp/foo-bar.whl\n", "./foo-bar.whl\n", "foo-bar-1.0-py3-none-any.whl\n",
                "foo-bar-1.tar.gz\n", "local/path\n", "foo-bar-==1.0\n", "*\n", "-r other-requirements.txt\n"
            ).forEach { contents ->
                manifest.writeText(contents)
                assertNotEquals("accepted: $contents", 0, run(PythonRequirementMutation.previewCommand(set())).first)
            }
            manifest.writeText("foo==2.0\n")
            manifest.delete()
            Files.createSymbolicLink(manifest.toPath(), File(root, "remove.patch").toPath())
            assertNotEquals(0, run(PythonRequirementMutation.previewCommand(set())).first)
            manifest.delete()
            manifest.writeBytes(byteArrayOf(0xff.toByte(), 0xfe.toByte()))
            assertNotEquals(0, run(PythonRequirementMutation.previewCommand(set())).first)
        } finally { root.deleteRecursively() }
    }
}
