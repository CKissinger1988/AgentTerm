package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class NuGetDependencyMutationTest {
    @Test fun validatesPackageIdsAndExactVersions() {
        val set = NuGetDependencyMutation.Action.SET
        val remove = NuGetDependencyMutation.Action.REMOVE
        assertNotNull(NuGetDependencyMutation.validate("Newtonsoft.Json", set, "13.0.3"))
        assertNotNull(NuGetDependencyMutation.validate("PolySharp", set, "1.17.1"))
        assertNull(NuGetDependencyMutation.validate("Newtonsoft.Json", set, "[13.0.3]"))
        assertNull(NuGetDependencyMutation.validate("Newtonsoft.Json", set, "13.0.*"))
        assertNull(NuGetDependencyMutation.validate("bad id", set, "1.0.0"))
        assertNull(NuGetDependencyMutation.validate("Newtonsoft.Json", remove, "13.0.3"))
        assertTrue(NuGetDependencyMutation.acceptsPatchPath("App.csproj"))
        assertFalse(NuGetDependencyMutation.acceptsPatchPath("../App.csproj"))
    }

    @Test fun preparationIsOfflinePrivateAndNeverAppliesDiff() {
        val request = NuGetDependencyMutation.validate("PolySharp", NuGetDependencyMutation.Action.SET, "1.17.1")!!
        val command = NuGetDependencyMutation.previewCommand(request)
        assertTrue(command.contains("python3 -I"))
        assertTrue(command.contains("O_NOFOLLOW"))
        assertTrue(command.contains("'PolySharp' 'SET' '1.17.1'"))
        assertTrue(command.contains("git --no-pager diff --no-index"))
        assertFalse(command.contains("git apply"))
        assertFalse(command.contains("dotnet add"))
        assertFalse(command.contains("nuget "))
    }

    @Test fun realPreviewAppliesOnlyReviewedCsprojChangeAndRejectsUnsupportedForms() {
        assumeTrue(runCatching {
            ProcessBuilder("bash", "-c", "command -v python3 && command -v git").start().waitFor() == 0
        }.getOrDefault(false))
        val root = Files.createTempDirectory("nuget-mutation").toFile()
        try {
            val manifest = File(root, "App.csproj")
            val original = """
                <Project Sdk="Microsoft.NET.Sdk">
                  <ItemGroup>
                    <PackageReference Include="PolySharp" Version="1.16.0" PrivateAssets="All" />
                    <PackageReference Include="Child.Package">
                      <Version>2.0.0</Version>
                    </PackageReference>
                  </ItemGroup>
                  <ItemGroup Condition=" '$(TargetFramework)' == 'net8.0' ">
                    <PackageReference Include="System.ValueTuple" Version="4.5.0" />
                  </ItemGroup>
                </Project>
            """.trimIndent() + "\n"
            manifest.writeText(original)
            val lock = File(root, "packages.lock.json").apply { writeText("unchanged lock") }
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun set(name: String = "PolySharp", version: String = "1.17.1") =
                NuGetDependencyMutation.validate(name, NuGetDependencyMutation.Action.SET, version)!!

            val (code, output) = run(NuGetDependencyMutation.previewCommand(set()))
            assertEquals(output, 0, code)
            assertEquals(original, manifest.readText())
            assertEquals("unchanged lock", lock.readText())
            val patch = ReviewedRepairPatch.parse(output).getOrThrow()
            assertEquals(listOf("App.csproj"), patch.paths)
            File(root, "review.patch").writeText(patch.text)
            assertEquals(0, run("git apply review.patch").first)
            assertTrue(manifest.readText().contains("Version=\"1.17.1\""))
            assertTrue(manifest.readText().contains("PrivateAssets=\"All\""))
            assertTrue(manifest.readText().contains("System.ValueTuple"))

            manifest.writeText(original)
            val child = set("Child.Package", "2.0.1")
            val (childCode, childOutput) = run(NuGetDependencyMutation.previewCommand(child))
            assertEquals(childOutput, 0, childCode)
            File(root, "child.patch").writeText(ReviewedRepairPatch.parse(childOutput).getOrThrow().text)
            assertEquals(0, run("git apply child.patch").first)
            assertTrue(manifest.readText().contains("<Version>2.0.1</Version>"))

            manifest.writeText(original)
            val add = set("Newtonsoft.Json", "13.0.3")
            val (addCode, addOutput) = run(NuGetDependencyMutation.previewCommand(add))
            assertEquals(addOutput, 0, addCode)
            File(root, "add.patch").writeText(ReviewedRepairPatch.parse(addOutput).getOrThrow().text)
            assertEquals(0, run("git apply add.patch").first)
            assertTrue(manifest.readText().contains("Include=\"Newtonsoft.Json\" Version=\"13.0.3\""))

            manifest.writeText(original)
            val remove = NuGetDependencyMutation.validate("PolySharp", NuGetDependencyMutation.Action.REMOVE, null)!!
            val (removeCode, removeOutput) = run(NuGetDependencyMutation.previewCommand(remove))
            assertEquals(removeOutput, 0, removeCode)
            File(root, "remove.patch").writeText(ReviewedRepairPatch.parse(removeOutput).getOrThrow().text)
            assertEquals(0, run("git apply remove.patch").first)
            assertFalse(manifest.readText().contains("PolySharp"))
            assertTrue(manifest.readText().contains("Child.Package"))

            manifest.writeText(original)
            assertNotEquals(0, run(NuGetDependencyMutation.previewCommand(set("System.ValueTuple", "4.5.1"))).first)
            manifest.writeText(original.replace("Version=\"1.16.0\"", "Version=\"$(PolySharpVersion)\""))
            assertNotEquals(0, run(NuGetDependencyMutation.previewCommand(set())).first)
            manifest.writeText(original)
            File(root, "Other.csproj").writeText(original)
            assertNotEquals(0, run(NuGetDependencyMutation.previewCommand(set())).first)
            File(root, "Other.csproj").delete()
            File(root, "Directory.Packages.props").writeText("<Project />\n")
            assertNotEquals(0, run(NuGetDependencyMutation.previewCommand(set())).first)
        } finally {
            root.deleteRecursively()
        }
    }
}
