package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CargoDependencyMutationTest {
    @Test fun validatesCrateNamesAndSemverSubset() {
        val set = CargoDependencyMutation.Action.SET
        val remove = CargoDependencyMutation.Action.REMOVE
        assertNotNull(CargoDependencyMutation.validate("serde", set, "1.0.219"))
        assertNotNull(CargoDependencyMutation.validate("tokio-util", set, "0.7.0-rc.1+build.2"))
        assertNull(CargoDependencyMutation.validate("_serde", set, "1.0.0"))
        assertNull(CargoDependencyMutation.validate("../serde", set, "1.0.0"))
        assertNull(CargoDependencyMutation.validate("serde]", set, "1.0.0"))
        assertNull(CargoDependencyMutation.validate("serde", set, "=1.0.219"))
        assertNull(CargoDependencyMutation.validate("serde", set, "^1.0.219"))
        assertNull(CargoDependencyMutation.validate("serde", set, "1.0"))
        assertNull(CargoDependencyMutation.validate("serde", set, "01.0.0"))
        assertNull(CargoDependencyMutation.validate("serde", set, "1.0.0-01"))
        assertNull(CargoDependencyMutation.validate("serde", remove, "1.0.0"))
        assertNull(CargoDependencyMutation.validate("serde", set, "1.0.0", "target.foo"))
    }

    @Test fun commandIsPrivateOfflineAndNeverAppliesDiff() {
        val request = CargoDependencyMutation.validate("serde", CargoDependencyMutation.Action.SET, "1.0.219")!!
        val command = CargoDependencyMutation.previewCommand(request)
        assertTrue(command.contains("python3 -I"))
        assertTrue(command.contains("O_NOFOLLOW"))
        assertTrue(command.contains("'serde' 'SET' '1.0.219'"))
        assertTrue(command.contains("git --no-pager diff --no-index"))
        assertFalse(command.contains("git apply"))
        assertFalse(command.contains("cargo add"))
        assertFalse(command.contains("cargo install"))
    }

    @Test fun realPreviewPreservesManifestAndRejectsUnsupportedInput() {
        assumeTrue(runCatching {
            ProcessBuilder("bash", "-c", "python3 -c 'import tomllib' && command -v git").start().waitFor() == 0
        }.getOrDefault(false))
        val root = Files.createTempDirectory("cargo-mutation").toFile()
        try {
            val manifest = File(root, "Cargo.toml")
            val lock = File(root, "Cargo.lock").apply { writeText("unchanged lock") }
            val original = """
                [package]
                name = "demo"
                version = "0.1.0"
                edition = "2021"

                [dependencies]
                # keep comment
                serde = "1.0"  # keep annotation
                anyhow = { version = "1.0.86", features = ["backtrace"] }

                [dev-dependencies]
                serde = "1.0"
            """.trimIndent() + "\n"
            manifest.writeText(original)
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun set(name: String = "serde", version: String = "1.0.219") =
                CargoDependencyMutation.validate(name, CargoDependencyMutation.Action.SET, version)!!

            val (code, output) = run(CargoDependencyMutation.previewCommand(set()))
            assertEquals(output, 0, code)
            assertEquals(original, manifest.readText())
            assertEquals("unchanged lock", lock.readText())
            val patch = ReviewedRepairPatch.parse(output).getOrThrow()
            assertEquals(listOf("Cargo.toml"), patch.paths)
            assertEquals(ReviewedRepairPatch.Operation.MODIFY, patch.changes.single().operation)
            File(root, "review.patch").writeText(patch.text)
            assertEquals(0, run("git apply --check review.patch").first)
            assertEquals(0, run("git apply review.patch").first)
            assertEquals(original.replace("serde = \"1.0\"  # keep annotation", "serde = \"=1.0.219\"  # keep annotation"), manifest.readText())
            assertNotEquals(0, run(CargoDependencyMutation.previewCommand(set())).first)
            val (changeCode, changeOutput) = run(CargoDependencyMutation.previewCommand(set(version = "1.0.220")))
            assertEquals(changeOutput, 0, changeCode)
            assertTrue(changeOutput.contains("+serde = \"=1.0.220\"  # keep annotation"))

            manifest.writeText(original)
            val dev = CargoDependencyMutation.validate("serde", CargoDependencyMutation.Action.SET, "1.0.220", "dev-dependencies")!!
            val (devCode, devOutput) = run(CargoDependencyMutation.previewCommand(dev))
            assertEquals(devOutput, 0, devCode)
            assertEquals(original, manifest.readText())
            File(root, "dev.patch").writeText(ReviewedRepairPatch.parse(devOutput).getOrThrow().text)
            assertEquals(0, run("git apply dev.patch").first)
            assertEquals(original.replace("[dev-dependencies]\nserde = \"1.0\"", "[dev-dependencies]\nserde = \"=1.0.220\""), manifest.readText())
            val build = CargoDependencyMutation.validate("cc", CargoDependencyMutation.Action.SET, "1.0.99", "build-dependencies")!!
            val (buildCode, buildOutput) = run(CargoDependencyMutation.previewCommand(build))
            assertEquals(buildOutput, 0, buildCode)
            File(root, "build.patch").writeText(ReviewedRepairPatch.parse(buildOutput).getOrThrow().text)
            assertEquals(0, run("git apply build.patch").first)
            assertTrue(manifest.readText().contains("[build-dependencies]\ncc = \"=1.0.99\""))
            val removeBuild = CargoDependencyMutation.validate("cc", CargoDependencyMutation.Action.REMOVE, null, "build-dependencies")!!
            val (removeBuildCode, removeBuildOutput) = run(CargoDependencyMutation.previewCommand(removeBuild))
            assertEquals(removeBuildOutput, 0, removeBuildCode)
            File(root, "remove-build.patch").writeText(ReviewedRepairPatch.parse(removeBuildOutput).getOrThrow().text)
            assertEquals(0, run("git apply remove-build.patch").first)
            assertFalse(manifest.readText().contains("cc = "))
            assertTrue(manifest.readText().contains("serde = \"1.0\"  # keep annotation"))

            manifest.writeText(original)
            val remove = CargoDependencyMutation.validate("serde", CargoDependencyMutation.Action.REMOVE, null)!!
            val (removeCode, removeOutput) = run(CargoDependencyMutation.previewCommand(remove))
            assertEquals(removeOutput, 0, removeCode)
            val removePatch = ReviewedRepairPatch.parse(removeOutput).getOrThrow()
            File(root, "remove.patch").writeText(removePatch.text)
            assertEquals(0, run("git apply remove.patch").first)
            assertFalse(manifest.readText().lineSequence().any { it == "serde = \"1.0\"  # keep annotation" })
            assertTrue(manifest.readText().contains("[dev-dependencies]\nserde = \"1.0\""))
            assertNotEquals(0, run(CargoDependencyMutation.previewCommand(remove)).first)

            manifest.writeText("[package]\nname = \"demo\"\nversion = \"0.1.0\"\n")
            val add = set("anyhow", "1.0.86")
            val (addCode, addOutput) = run(CargoDependencyMutation.previewCommand(add))
            assertEquals(addOutput, 0, addCode)
            assertTrue(addOutput.contains("+anyhow = \"=1.0.86\""))
            assertTrue(addOutput.contains("[dependencies]"))
            assertEquals("[package]\nname = \"demo\"\nversion = \"0.1.0\"\n", manifest.readText())

            manifest.writeText("[package]\nname = \"demo\"\nversion = \"0.1.0\"\n\n[dependencies]\nanyhow = \"1.0\"\n\n[features]\ndefault = []\n")
            val (insertCode, insertOutput) = run(CargoDependencyMutation.previewCommand(set("anyhow", "1.0.87")))
            assertEquals(insertOutput, 0, insertCode)
            assertTrue(insertOutput.contains("+anyhow = \"=1.0.87\""))
            assertEquals("[package]\nname = \"demo\"\nversion = \"0.1.0\"\n\n[dependencies]\nanyhow = \"1.0\"\n\n[features]\ndefault = []\n", manifest.readText())

            manifest.writeText("[package]\nname = \"demo\"\n\n[dependencies]\nfoo = \"1.0\"\nbar = \"2.0\"\n\n[features]\ndefault = []\n")
            val (newCode, newOutput) = run(CargoDependencyMutation.previewCommand(set("baz", "0.2.0")))
            assertEquals(newOutput, 0, newCode)
            val rendered = newOutput.lineSequence().filter { it.startsWith("+") && !it.startsWith("+++") }.map { it.drop(1) }.toList()
            assertTrue(rendered.contains("baz = \"=0.2.0\""))
            assertEquals(1, rendered.count { it == "baz = \"=0.2.0\"" })

            listOf(
                "[package]\nname = \"demo\"\n[dependencies]\nserde = { version = \"1.0\", features = [] }\n",
                "[package]\nname = \"demo\"\n[dependencies]\nserde = { workspace = true }\n",
                "[package]\nname = \"demo\"\n[dependencies]\nserde = { git = \"https://example.test/serde\" }\n",
                "[package]\nname = \"demo\"\n[dependencies]\nserde = \"git+https://example.test/serde\"\n",
                "[package]\nname = \"demo\"\n[dependencies]\nserde = \"^1.0\"\n",
                "[package]\nname = \"demo\"\n[dependencies]\nserde = \"1.0\"\nserde = \"1.0.1\"\n",
                "[package]\nname = \"demo\"\n[dependencies]\nserde = \"1.0\"\nSerde = \"1.0.1\"\n",
                "[package]\nname = \"demo\"\n[dependencies.serde]\nversion = \"1.0\"\n",
                "[workspace]\nmembers = []\n[package]\nname = \"demo\"\n[dependencies]\nserde = \"1.0\"\n",
                "[package]\nname = \"demo\"\ndescription = \"\"\"multi\nline\"\"\"\n[dependencies]\nserde = \"1.0\"\n",
                "[package]\nname = \"demo\"\n[dependencies]\nserde = {\n version = \"1.0\"\n}\n",
                "[package]\nname = \"demo\"\n[dependencies]\nnot a dependency line\n",
                "[package]\nname = \"demo\"\n[dependencies]\nserde = \"1.0\"\n[dependencies]\nanyhow = \"1.0\"\n",
                "[dependencies]\nserde = \"1.0\"\n",
                "[[dependencies]]\nserde = \"1.0\"\n",
                "[package]\nname = invalid\n[dependencies]\nserde = \"1.0\"\n"
            ).forEach { contents ->
                manifest.writeText(contents)
                assertNotEquals("accepted:\n$contents", 0, run(CargoDependencyMutation.previewCommand(set())).first)
            }
            manifest.writeText("[package]\nname = \"demo\"\n[dependencies]\nserde = \"1.0\"\n")
            manifest.delete()
            Files.createSymbolicLink(manifest.toPath(), File(root, "remove.patch").toPath())
            assertNotEquals(0, run(CargoDependencyMutation.previewCommand(set())).first)
            manifest.delete()
            manifest.writeBytes(byteArrayOf(0xff.toByte(), 0xfe.toByte()))
            assertNotEquals(0, run(CargoDependencyMutation.previewCommand(set())).first)
            assertNull(CargoDependencyMutation.validate("serde", CargoDependencyMutation.Action.SET, "bad"))
            assertTrue(runCatching { CargoDependencyMutation.previewCommand(CargoDependencyMutation.Request("serde", CargoDependencyMutation.Action.SET, "bad")) }.isFailure)
        } finally { root.deleteRecursively() }
    }
}
