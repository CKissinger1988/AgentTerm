package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PyprojectDependencyMutationTest {
    @Test fun validatesNamesVersionsAndActions() {
        val set = PyprojectDependencyMutation.Action.SET
        val remove = PyprojectDependencyMutation.Action.REMOVE
        assertEquals("requests", PyprojectDependencyMutation.normalizedName("Requests"))
        assertEquals("foo-bar-baz", PyprojectDependencyMutation.normalizedName("Foo_bar.baz"))
        assertNotNull(PyprojectDependencyMutation.validate("requests", set, "2.32.3"))
        assertNotNull(PyprojectDependencyMutation.validate("pytest", set, "8.3.0rc1"))
        assertNotNull(PyprojectDependencyMutation.validate("pkg", set, "1.0.post1.dev2"))
        assertNull(PyprojectDependencyMutation.validate("../requests", set, "2.32.3"))
        assertNull(PyprojectDependencyMutation.validate("requests[security]", set, "2.32.3"))
        assertNull(PyprojectDependencyMutation.validate("requests", set, "==2.32.3"))
        assertNull(PyprojectDependencyMutation.validate("requests", set, "2.32.*"))
        assertNull(PyprojectDependencyMutation.validate("requests", set, ">=2.0"))
        assertNull(PyprojectDependencyMutation.validate("requests", remove, "2.32.3"))
    }

    @Test fun commandIsPrivateOfflineAndNeverAppliesDiff() {
        val request = PyprojectDependencyMutation.validate("requests", PyprojectDependencyMutation.Action.SET, "2.32.3")!!
        val command = PyprojectDependencyMutation.previewCommand(request)
        assertTrue(command.contains("python3 -I"))
        assertTrue(command.contains("O_NOFOLLOW"))
        assertTrue(command.contains("'requests' 'SET' '2.32.3'"))
        assertTrue(command.contains("git --no-pager diff --no-index"))
        assertFalse(command.contains("git apply"))
        assertFalse(command.contains("pip install"))
        assertFalse(command.contains("uv sync"))
    }

    @Test fun realPreviewAppliesOnlyReviewedProjectDependenciesChangeAndRejectsUnsupportedInput() {
        assumeTrue(runCatching {
            ProcessBuilder("bash", "-c", "python3 -c 'import tomllib' && command -v git").start().waitFor() == 0
        }.getOrDefault(false))
        val root = Files.createTempDirectory("pyproject-mutation").toFile()
        try {
            val file = File(root, "pyproject.toml")
            val original = """
                [build-system]
                requires = ["setuptools"]

                [project]
                name = "demo"
                version = "1.0.0"
                dependencies = [
                    # keep comment
                    "requests==2.31.0",  # keep annotation
                    "Flask==3.0.0",
                ]

                [project.optional-dependencies]
                test = ["pytest==8.2.0"]
            """.trimIndent() + "\n"
            file.writeText(original)
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun set(name: String = "requests", version: String = "2.32.3") =
                PyprojectDependencyMutation.validate(name, PyprojectDependencyMutation.Action.SET, version)!!

            val (code, output) = run(PyprojectDependencyMutation.previewCommand(set()))
            assertEquals(output, 0, code)
            assertEquals(original, file.readText())
            val patch = ReviewedRepairPatch.parse(output).getOrThrow()
            assertEquals(listOf("pyproject.toml"), patch.paths)
            assertEquals(ReviewedRepairPatch.Operation.MODIFY, patch.changes.single().operation)
            File(root, "review.patch").writeText(patch.text)
            assertEquals(0, run("git apply --check review.patch").first)
            assertEquals(0, run("git apply review.patch").first)
            assertTrue(file.readText().contains("\"requests==2.32.3\",  # keep annotation"))
            assertTrue(file.readText().contains("\"Flask==3.0.0\""))
            assertNotEquals(0, run(PyprojectDependencyMutation.previewCommand(set())).first)

            file.writeText(original)
            val (addCode, addOutput) = run(PyprojectDependencyMutation.previewCommand(set("urllib3", "2.2.2")))
            assertEquals(addOutput, 0, addCode)
            File(root, "add.patch").writeText(ReviewedRepairPatch.parse(addOutput).getOrThrow().text)
            assertEquals(0, run("git apply add.patch").first)
            assertTrue(file.readText().contains("\"urllib3==2.2.2\","))
            assertTrue(file.readText().contains("[project.optional-dependencies]\ntest = [\"pytest==8.2.0\"]"))

            file.writeText(original)
            val remove = PyprojectDependencyMutation.validate("flask", PyprojectDependencyMutation.Action.REMOVE, null)!!
            val (removeCode, removeOutput) = run(PyprojectDependencyMutation.previewCommand(remove))
            assertEquals(removeOutput, 0, removeCode)
            File(root, "remove.patch").writeText(ReviewedRepairPatch.parse(removeOutput).getOrThrow().text)
            assertEquals(0, run("git apply remove.patch").first)
            assertFalse(file.readText().contains("Flask=="))
            assertNotEquals(0, run(PyprojectDependencyMutation.previewCommand(remove)).first)

            file.writeText("[project]\nname = \"demo\"\ndependencies = []\n")
            val emptyAdd = PyprojectDependencyMutation.validate("requests", PyprojectDependencyMutation.Action.SET, "2.32.3")!!
            val (emptyCode, emptyOutput) = run(PyprojectDependencyMutation.previewCommand(emptyAdd))
            assertEquals(emptyOutput, 0, emptyCode)
            File(root, "empty.patch").writeText(ReviewedRepairPatch.parse(emptyOutput).getOrThrow().text)
            assertEquals(0, run("git apply empty.patch").first)
            assertTrue(file.readText().contains("dependencies = [\n    \"requests==2.32.3\",\n]"))

            file.writeText("[project]\nname = \"demo\"\n")
            val missing = PyprojectDependencyMutation.validate("requests", PyprojectDependencyMutation.Action.SET, "2.32.3")!!
            val (missingCode, missingOutput) = run(PyprojectDependencyMutation.previewCommand(missing))
            assertEquals(missingOutput, 0, missingCode)
            File(root, "missing.patch").writeText(ReviewedRepairPatch.parse(missingOutput).getOrThrow().text)
            assertEquals(0, run("git apply missing.patch").first)
            assertTrue(file.readText().contains("dependencies = [\n    \"requests==2.32.3\",\n]"))

            file.writeText("[project]\nname = \"demo\"\ndependencies = [\n  \"requests==2.31.0\" # keep\n]\n")
            val (commentCode, commentOutput) = run(PyprojectDependencyMutation.previewCommand(set("urllib3", "2.2.2")))
            assertEquals(commentOutput, 0, commentCode)
            assertTrue(commentOutput.contains("+  \"requests==2.31.0\", # keep"))
            assertTrue(commentOutput.contains("+  \"urllib3==2.2.2\","))

            listOf(
                "[project]\ndependencies = [\"requests>=2.0\"]\n",
                "[project]\ndependencies = [\"requests==2.31.*\"]\n",
                "[project]\ndependencies = [\n  \"requests==2.31.0\",\n  \"Requests==2.32.0\",\n]\n",
                "[project]\ndependencies = [\n  \"requests[security]==2.31.0\",\n]\n",
                "[project]\ndependencies = [\n  \"requests==2.31.0; python_version < '3.12'\",\n]\n",
                "[project]\ndependencies = [\n  \"requests==2.31.0\" \"flask==3.0.0\",\n]\n",
                "[project]\ndependencies = [\n  \"requests==2.31.0\"\n",
                "[project]\nname = \"a\"\n[project]\nname = \"b\"\n",
                "[project]\ndependencies = \"2.0\"\n",
                "[project]\ndependencies = [\n  \"\"\"2.31.0\"\"\",\n]\n",
                "[tool.demo]\ndependencies = [\n  \"requests==2.31.0\",\n]\n"
            ).forEach { contents ->
                file.writeText(contents)
                assertNotEquals("accepted:\n$contents", 0, run(PyprojectDependencyMutation.previewCommand(set())).first)
            }
            file.writeText("[project]\ndependencies = [\n  \"requests==2.31.0\",\n]\n")
            file.delete()
            Files.createSymbolicLink(file.toPath(), File(root, "review.patch").toPath())
            assertNotEquals(0, run(PyprojectDependencyMutation.previewCommand(set())).first)
            file.delete()
            file.writeBytes(byteArrayOf(0xff.toByte(), 0xfe.toByte()))
            assertNotEquals(0, run(PyprojectDependencyMutation.previewCommand(set())).first)
        } finally { root.deleteRecursively() }
    }
}
