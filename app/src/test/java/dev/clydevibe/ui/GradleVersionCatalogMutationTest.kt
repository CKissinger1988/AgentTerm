package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class GradleVersionCatalogMutationTest {
    @Test fun validatesAliasesAndExactSemverVersions() {
        val set = GradleVersionCatalogMutation.Action.SET
        val remove = GradleVersionCatalogMutation.Action.REMOVE
        assertNotNull(GradleVersionCatalogMutation.validate("agp", set, "8.7.3"))
        assertNotNull(GradleVersionCatalogMutation.validate("composeBom", set, "2024.09.03"))
        assertNotNull(GradleVersionCatalogMutation.validate("kotlin", set, "2.0.21-RC1+build.2"))
        assertNull(GradleVersionCatalogMutation.validate("8agp", set, "8.7.3"))
        assertNull(GradleVersionCatalogMutation.validate("../agp", set, "8.7.3"))
        assertNull(GradleVersionCatalogMutation.validate("agp]", set, "8.7.3"))
        assertNull(GradleVersionCatalogMutation.validate("agp", set, "8.7"))
        assertNull(GradleVersionCatalogMutation.validate("agp", set, "8.+"))
        assertNull(GradleVersionCatalogMutation.validate("agp", set, "[8.0,9.0)"))
        assertNull(GradleVersionCatalogMutation.validate("agp", set, "8.7.3.1"))
        assertNull(GradleVersionCatalogMutation.validate("agp", remove, "8.7.3"))
    }

    @Test fun commandIsPrivateOfflineAndNeverAppliesDiff() {
        val request = GradleVersionCatalogMutation.validate("agp", GradleVersionCatalogMutation.Action.SET, "8.7.3")!!
        val command = GradleVersionCatalogMutation.previewCommand(request)
        assertTrue(command.contains("python3 -I"))
        assertTrue(command.contains("O_NOFOLLOW"))
        assertTrue(command.contains("'agp' 'SET' '8.7.3'"))
        assertTrue(command.contains("git --no-pager diff --no-index"))
        assertFalse(command.contains("git apply"))
        assertFalse(command.contains("./gradlew"))
    }

    @Test fun realPreviewPreservesCatalogAndRejectsUnsupportedInput() {
        assumeTrue(runCatching {
            ProcessBuilder("bash", "-c", "python3 -c 'import tomllib' && command -v git").start().waitFor() == 0
        }.getOrDefault(false))
        val root = Files.createTempDirectory("catalog-mutation").toFile()
        try {
            File(root, "gradle").mkdirs()
            val catalog = File(root, GradleVersionCatalogMutation.PATH)
            val original = """
                [versions]
                # keep comment
                agp = "8.7.0"  # keep annotation
                kotlin = "2.0.0"
                "quoted-alias" = "1.0.0"

                [libraries]
                android-gradle-plugin = { module = "com.android.tools.build:gradle", version.ref = "agp" }
                kotlin = { module = "org.jetbrains.kotlin:kotlin-stdlib", version.ref = "kotlin" }

                [bundles]
                empty = []
            """.trimIndent() + "\n"
            catalog.writeText(original)
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun set(alias: String = "agp", version: String = "8.7.3") =
                GradleVersionCatalogMutation.validate(alias, GradleVersionCatalogMutation.Action.SET, version)!!

            val (code, output) = run(GradleVersionCatalogMutation.previewCommand(set()))
            assertEquals(output, 0, code)
            assertEquals(original, catalog.readText())
            val patch = ReviewedRepairPatch.parse(output).getOrThrow()
            assertEquals(listOf("gradle/libs.versions.toml"), patch.paths)
            assertEquals(ReviewedRepairPatch.Operation.MODIFY, patch.changes.single().operation)
            File(root, "review.patch").writeText(patch.text)
            assertEquals(0, run("git apply --check review.patch").first)
            assertEquals(0, run("git apply review.patch").first)
            assertEquals(original.replace("agp = \"8.7.0\"  # keep annotation", "agp = \"8.7.3\"  # keep annotation"), catalog.readText())
            assertNotEquals(0, run(GradleVersionCatalogMutation.previewCommand(set())).first)
            val (quotedCode, quotedOutput) = run(GradleVersionCatalogMutation.previewCommand(set("quoted-alias", "1.0.1")))
            assertEquals(quotedOutput, 0, quotedCode)
            assertTrue(quotedOutput.contains("+\"quoted-alias\" = \"1.0.1\""))

            catalog.writeText(original)
            val remove = GradleVersionCatalogMutation.validate("kotlin", GradleVersionCatalogMutation.Action.REMOVE, null)!!
            assertNotEquals(0, run(GradleVersionCatalogMutation.previewCommand(remove)).first)
            val unused = GradleVersionCatalogMutation.validate("quoted-alias", GradleVersionCatalogMutation.Action.REMOVE, null)!!
            val (removeCode, removeOutput) = run(GradleVersionCatalogMutation.previewCommand(unused))
            assertEquals(removeOutput, 0, removeCode)
            val removePatch = ReviewedRepairPatch.parse(removeOutput).getOrThrow()
            File(root, "remove.patch").writeText(removePatch.text)
            assertEquals(0, run("git apply remove.patch").first)
            assertFalse(catalog.readText().contains("quoted-alias"))
            assertTrue(catalog.readText().contains("kotlin = \"2.0.0\""))

            catalog.writeText("[versions]\nagp = \"8.7.0\"\n\n[versions.x]\n")
            assertNotEquals(0, run(GradleVersionCatalogMutation.previewCommand(set())).first)
            catalog.writeText("[libraries]\nagp = { module = \"x:y\", version = \"1.0\" }\n")
            val (addCode, addOutput) = run(GradleVersionCatalogMutation.previewCommand(set("newAlias", "1.2.3")))
            assertEquals(addOutput, 0, addCode)
            assertTrue(addOutput.contains("+newAlias = \"1.2.3\""))
            assertTrue(addOutput.contains("+[versions]"))

            catalog.writeText("[versions]\nagp = \"8.7.0\"\n\n[libraries]\nagp = { module = \"x:y\", version.ref = \"agp\" }\n")
            val (insertCode, insertOutput) = run(GradleVersionCatalogMutation.previewCommand(set("newAlias", "1.2.3")))
            assertEquals(insertOutput, 0, insertCode)
            val addedLines = insertOutput.lineSequence().filter { it.startsWith("+") && !it.startsWith("+++") }.toList()
            assertEquals(listOf("+newAlias = \"1.2.3\""), addedLines)

            // Single-quoted references and expanded TOML tables must prevent removal as well.
            catalog.writeText("[versions]\nkotlin = \"2.0.0\"\n[libraries]\nfoo = { module = \"a:b\", version.ref = 'kotlin' }\n")
            assertNotEquals(0, run(GradleVersionCatalogMutation.previewCommand(remove)).first)
            catalog.writeText("[versions]\nkotlin = \"2.0.0\"\n[libraries.foo]\nmodule = \"a:b\"\n[libraries.foo.version]\nref = 'kotlin'\n")
            assertNotEquals(0, run(GradleVersionCatalogMutation.previewCommand(remove)).first)
            catalog.writeText("[versions]\nfoo-bar = \"1.0.0\"\n")
            assertNotEquals(0, run(GradleVersionCatalogMutation.previewCommand(set("foo_bar", "2.0.0"))).first)
            val (dotCode, dotOutput) = run(GradleVersionCatalogMutation.previewCommand(set("new.alias", "2.0.0")))
            assertEquals(dotOutput, 0, dotCode)
            assertTrue(dotOutput.contains("+\"new.alias\" = \"2.0.0\""))
            catalog.writeText("[versions]\nagp = \"8.7.0\"\n[libraries]\ninvalid = { x = invalid }\n")
            assertNotEquals(0, run(GradleVersionCatalogMutation.previewCommand(set())).first)

            listOf(
                "[versions]\nagp = \"8.7.0\"\nagp = \"8.7.1\"\n",
                "[versions]\nagp = \"8.7.0\"\nAGP = \"8.7.1\"\n",
                "[versions]\nagp = { any = \"x\" }\n",
                "[versions]\nagp = [\"1.0.0\"]\n",
                "[versions]\nagp = \"8.7.0\"\n[versions]\nkotlin = \"2.0.0\"\n",
                "[versions]\nnot an entry\n",
                "[versions]\ndescription = \"\"\"multi\nline\"\"\"\n"
            ).forEach { contents ->
                catalog.writeText(contents)
                assertNotEquals("accepted:\n$contents", 0, run(GradleVersionCatalogMutation.previewCommand(set())).first)
            }
            catalog.writeText("[versions]\nagp = \"8.7.0\"\n")
            catalog.delete()
            Files.createSymbolicLink(catalog.toPath(), File(root, "review.patch").toPath())
            assertNotEquals(0, run(GradleVersionCatalogMutation.previewCommand(set())).first)
            catalog.delete()
            catalog.writeBytes(byteArrayOf(0xff.toByte(), 0xfe.toByte()))
            assertNotEquals(0, run(GradleVersionCatalogMutation.previewCommand(set())).first)
            catalog.delete()
            catalog.writeText("[versions]\nagp = \"8.7.0\"\n")
            val gradle = File(root, "gradle")
            assertTrue(gradle.renameTo(File(root, "gradle-real")))
            Files.createSymbolicLink(gradle.toPath(), File(root, "gradle-real").toPath())
            assertNotEquals(0, run(GradleVersionCatalogMutation.previewCommand(set())).first)
        } finally { root.deleteRecursively() }
    }
}
