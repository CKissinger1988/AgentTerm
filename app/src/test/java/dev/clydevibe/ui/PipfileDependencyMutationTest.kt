package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PipfileDependencyMutationTest {
    @Test fun validatesNamesVersionsAndSections() {
        val set = PipfileDependencyMutation.Action.SET
        val remove = PipfileDependencyMutation.Action.REMOVE
        assertEquals("foo-bar", PipfileDependencyMutation.normalizedName("Foo_bar"))
        assertNotNull(PipfileDependencyMutation.validate("packages", "requests", set, "2.32.3"))
        assertNotNull(PipfileDependencyMutation.validate("dev-packages", "pytest", set, "8.3.0rc1"))
        assertNotNull(PipfileDependencyMutation.validate("packages", "pkg", set, "1.0.post1.dev2"))
        assertNotNull(PipfileDependencyMutation.validate("packages", "requests", set, "2.32"))
        assertNull(PipfileDependencyMutation.validate("source", "requests", set, "2.32.3"))
        assertNull(PipfileDependencyMutation.validate("packages", "../requests", set, "2.32.3"))
        assertNull(PipfileDependencyMutation.validate("packages", "requests", set, "==2.32.3"))
        assertNull(PipfileDependencyMutation.validate("packages", "requests", set, ">=2.0"))
        assertNull(PipfileDependencyMutation.validate("packages", "requests", remove, "2.32.3"))
    }

    @Test fun commandIsPrivateOfflineAndNeverAppliesDiff() {
        val request = PipfileDependencyMutation.validate("packages", "requests", PipfileDependencyMutation.Action.SET, "2.32.3")!!
        val command = PipfileDependencyMutation.previewCommand(request)
        assertTrue(command.contains("python3 -I"))
        assertTrue(command.contains("O_NOFOLLOW"))
        assertTrue(command.contains("'packages' 'requests' 'SET' '2.32.3'"))
        assertTrue(command.contains("git --no-pager diff --no-index"))
        assertFalse(command.contains("git apply"))
        assertFalse(command.contains("pipenv install"))
        assertFalse(command.contains("pip install"))
    }

    @Test fun realPreviewAppliesOnlyReviewedPipfileChangeAndRejectsUnsupportedInput() {
        assumeTrue(runCatching {
            ProcessBuilder("bash", "-c", "python3 -c 'import tomllib' && command -v git").start().waitFor() == 0
        }.getOrDefault(false))
        val root = Files.createTempDirectory("pipfile-mutation").toFile()
        try {
            val file = File(root, "Pipfile")
            val lock = File(root, "Pipfile.lock").apply { writeText("unchanged lock") }
            val original = """
                [[source]]
                url = "https://pypi.org/simple"
                verify_ssl = true
                name = "pypi"

                [packages]
                # keep comment
                requests = "==2.31.0"  # keep annotation
                Flask = "*"

                [dev-packages]
                pytest = "==8.2.0"

                [requires]
                python_version = "3.11"
            """.trimIndent() + "\n"
            file.writeText(original)
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun set(section: String = "packages", name: String = "requests", version: String = "2.32.3") =
                PipfileDependencyMutation.validate(section, name, PipfileDependencyMutation.Action.SET, version)!!

            val (code, output) = run(PipfileDependencyMutation.previewCommand(set()))
            assertEquals(output, 0, code)
            assertEquals(original, file.readText())
            assertEquals("unchanged lock", lock.readText())
            val patch = ReviewedRepairPatch.parse(output).getOrThrow()
            assertEquals(listOf("Pipfile"), patch.paths)
            assertEquals(ReviewedRepairPatch.Operation.MODIFY, patch.changes.single().operation)
            File(root, "review.patch").writeText(patch.text)
            assertEquals(0, run("git apply --check review.patch").first)
            assertEquals(0, run("git apply review.patch").first)
            assertTrue(file.readText().contains("requests = \"==2.32.3\"  # keep annotation"))
            assertTrue(file.readText().contains("Flask = \"*\""))
            assertNotEquals(0, run(PipfileDependencyMutation.previewCommand(set())).first)

            file.writeText(original)
            val caseChange = set("packages", "flask", "3.0.3")
            assertNotEquals(0, run(PipfileDependencyMutation.previewCommand(caseChange)).first)
            val add = set("packages", "urllib3", "2.2.2")
            val (addCode, addOutput) = run(PipfileDependencyMutation.previewCommand(add))
            assertEquals(addOutput, 0, addCode)
            val addPatch = ReviewedRepairPatch.parse(addOutput).getOrThrow()
            File(root, "add.patch").writeText(addPatch.text)
            assertEquals(0, run("git apply add.patch").first)
            assertTrue(file.readText().contains("urllib3 = \"==2.2.2\""))

            file.writeText(original)
            val remove = PipfileDependencyMutation.validate("dev-packages", "pytest", PipfileDependencyMutation.Action.REMOVE, null)!!
            val (removeCode, removeOutput) = run(PipfileDependencyMutation.previewCommand(remove))
            assertEquals(removeOutput, 0, removeCode)
            val removePatch = ReviewedRepairPatch.parse(removeOutput).getOrThrow()
            File(root, "remove.patch").writeText(removePatch.text)
            assertEquals(0, run("git apply remove.patch").first)
            assertFalse(file.readText().contains("pytest"))
            assertTrue(file.readText().contains("requests = \"==2.31.0\""))
            assertNotEquals(0, run(PipfileDependencyMutation.previewCommand(remove)).first)

            file.writeText("[[source]]\nname = \"pypi\"\n")
            val newSection = set("packages", "requests", "2.32.3")
            val (newCode, newOutput) = run(PipfileDependencyMutation.previewCommand(newSection))
            assertEquals(newOutput, 0, newCode)
            assertTrue(newOutput.contains("+[packages]"))
            assertTrue(newOutput.contains("+requests = \"==2.32.3\""))

            file.writeText("[packages]\nrequests = \"==2.31.0\"\n")
            val (dotCode, dotOutput) = run(PipfileDependencyMutation.previewCommand(set("packages", "my.pkg", "1.2.3")))
            assertEquals(dotOutput, 0, dotCode)
            assertTrue(dotOutput.contains("+\"my.pkg\" = \"==1.2.3\""))
            file.writeText("[packages]\n\"my.pkg\" = \"==1.2.3\"\n")
            val (changeCode, changeOutput) = run(PipfileDependencyMutation.previewCommand(set("packages", "my-pkg", "1.2.4")))
            assertEquals(changeOutput, 0, changeCode)
            assertTrue(changeOutput.contains("+\"my.pkg\" = \"==1.2.4\""))

            listOf(
                "[packages]\nrequests = \">=2.0\"\n",
                "[packages]\nrequests = \"==02.31.0\"\n",
                "[packages]\nrequests = { version = \"==2.31.0\" }\n",
                "[packages]\nrequests = \"==2.31.0\"\nRequests = \"==2.32.0\"\n",
                "[packages]\nrequests = \"==2.31.0\"\n[packages]\nflask = \"==3.0.0\"\n",
                "[packages.requests]\nversion = \"1.0\"\n",
                "[[packages]]\nrequests = \"==2.31.0\"\n",
                "[requires]\npython_version = invalid\n[packages]\nrequests = \"==2.31.0\"\n",
                "[packages]\nnot an entry\n",
                "[packages]\nrequests = \"\"\"2.31.0\"\"\"\n"
            ).forEach { contents ->
                file.writeText(contents)
                assertNotEquals("accepted:\n$contents", 0, run(PipfileDependencyMutation.previewCommand(set())).first)
            }
            file.writeText("[packages]\nrequests = \"==2.31.0\"\n")
            file.delete()
            Files.createSymbolicLink(file.toPath(), File(root, "review.patch").toPath())
            assertNotEquals(0, run(PipfileDependencyMutation.previewCommand(set())).first)
            file.delete()
            file.writeBytes(byteArrayOf(0xff.toByte(), 0xfe.toByte()))
            assertNotEquals(0, run(PipfileDependencyMutation.previewCommand(set())).first)
        } finally { root.deleteRecursively() }
    }
}
