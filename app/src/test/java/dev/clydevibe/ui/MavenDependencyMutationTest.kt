package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class MavenDependencyMutationTest {
    @Test fun validatesCoordinatesAndExactVersions() {
        val set = MavenDependencyMutation.Action.SET
        val remove = MavenDependencyMutation.Action.REMOVE
        assertNotNull(MavenDependencyMutation.validate("com.example", "core-lib", set, "1.2.3"))
        assertNotNull(MavenDependencyMutation.validate("org.example", "lib_2", set, "1.0.0-RC1"))
        assertNull(MavenDependencyMutation.validate("com.example:lib", "core", set, "1.2.3"))
        assertNull(MavenDependencyMutation.validate("com.example", "../core", set, "1.2.3"))
        assertNull(MavenDependencyMutation.validate("com.example", "core", set, "\${project.version}"))
        assertNull(MavenDependencyMutation.validate("com.example", "core", set, "[1.0,2.0)"))
        assertNull(MavenDependencyMutation.validate("com.example", "core", set, ""))
        assertNull(MavenDependencyMutation.validate("com.example", "core", remove, "1.2.3"))
    }

    @Test fun commandIsPrivateOfflineAndNeverAppliesDiff() {
        val request = MavenDependencyMutation.validate("com.example", "core", MavenDependencyMutation.Action.SET, "1.2.3")!!
        val command = MavenDependencyMutation.previewCommand(request)
        assertTrue(command.contains("python3 -I"))
        assertTrue(command.contains("O_NOFOLLOW"))
        assertTrue(command.contains("'com.example' 'core' 'SET' '1.2.3'"))
        assertTrue(command.contains("git --no-pager diff --no-index"))
        assertFalse(command.contains("git apply"))
        assertFalse(command.contains("mvn "))
    }

    @Test fun realPreviewPreservesPomAndRejectsUnsupportedInput() {
        assumeTrue(runCatching {
            ProcessBuilder("bash", "-c", "command -v python3 && command -v git").start().waitFor() == 0
        }.getOrDefault(false))
        val root = Files.createTempDirectory("maven-mutation").toFile()
        try {
            val pom = File(root, "pom.xml")
            val original = """
                <project>
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>demo</groupId>
                  <artifactId>app</artifactId>
                  <version>1.0.0</version>
                  <dependencyManagement>
                    <dependencies>
                      <dependency>
                        <groupId>com.example</groupId>
                        <artifactId>core</artifactId>
                        <version>0.9.0</version>
                      </dependency>
                    </dependencies>
                  </dependencyManagement>
                  <dependencies>
                    <!-- keep comment -->
                    <dependency>
                      <groupId>com.example</groupId>
                      <artifactId>core</artifactId>
                      <version>1.0.0</version>
                      <scope>compile</scope>
                    </dependency>
                    <dependency>
                      <groupId>org.other</groupId>
                      <artifactId>util</artifactId>
                      <version>2.0.0</version>
                    </dependency>
                  </dependencies>
                </project>
            """.trimIndent() + "\n"
            pom.writeText(original)
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun set(group: String = "com.example", artifact: String = "core", version: String = "1.2.3") =
                MavenDependencyMutation.validate(group, artifact, MavenDependencyMutation.Action.SET, version)!!

            val (code, output) = run(MavenDependencyMutation.previewCommand(set()))
            assertEquals(output, 0, code)
            assertEquals(original, pom.readText())
            val patch = ReviewedRepairPatch.parse(output).getOrThrow()
            assertEquals(listOf("pom.xml"), patch.paths)
            assertEquals(ReviewedRepairPatch.Operation.MODIFY, patch.changes.single().operation)
            File(root, "review.patch").writeText(patch.text)
            assertEquals(0, run("git apply --check review.patch").first)
            assertEquals(0, run("git apply review.patch").first)
            assertEquals(1, Regex("<version>1.2.3</version>").findAll(pom.readText()).count())
            assertTrue(pom.readText().contains("<artifactId>core</artifactId>\n        <version>0.9.0</version>"))
            assertNotEquals(0, run(MavenDependencyMutation.previewCommand(set())).first)

            pom.writeText(original)
            val remove = MavenDependencyMutation.validate("org.other", "util", MavenDependencyMutation.Action.REMOVE, null)!!
            val (removeCode, removeOutput) = run(MavenDependencyMutation.previewCommand(remove))
            assertEquals(removeOutput, 0, removeCode)
            val removePatch = ReviewedRepairPatch.parse(removeOutput).getOrThrow()
            File(root, "remove.patch").writeText(removePatch.text)
            assertEquals(0, run("git apply remove.patch").first)
            assertFalse(pom.readText().contains("<artifactId>util</artifactId>"))
            assertTrue(pom.readText().contains("<artifactId>core</artifactId>"))
            assertNotEquals(0, run(MavenDependencyMutation.previewCommand(remove)).first)

            pom.writeText(original)
            val add = set("com.example", "extra", "3.1.4")
            val (addCode, addOutput) = run(MavenDependencyMutation.previewCommand(add))
            assertEquals(addOutput, 0, addCode)
            val renderedLines = addOutput.lineSequence().filter { it.startsWith("+") && !it.startsWith("+++") }.toList()
            assertTrue(renderedLines.any { it.contains("<groupId>com.example</groupId>") })
            assertTrue(renderedLines.any { it.contains("<artifactId>extra</artifactId>") })
            assertTrue(renderedLines.any { it.contains("<version>3.1.4</version>") })
            assertEquals(original, pom.readText())

            pom.writeText("<project><dependencies><dependency><groupId>com.example</groupId><artifactId>core</artifactId><!-- <version>9.9.9</version> --><version>1.0.0</version></dependency></dependencies></project>")
            val (commentCode, commentOutput) = run(MavenDependencyMutation.previewCommand(set()))
            assertEquals(commentOutput, 0, commentCode)
            assertTrue(commentOutput.contains("<!-- <version>9.9.9</version> --><version>"))
            pom.writeText("<project><dependencies><dependency xmlns=\"urn:other\"><groupId>com.example</groupId><artifactId>core</artifactId><version>1.0.0</version></dependency></dependencies></project>")
            assertNotEquals(0, run(MavenDependencyMutation.previewCommand(set())).first)

            val invalid = listOf(
                "<!DOCTYPE project [<!ENTITY x \"y\">]><project><dependencies><dependency><groupId>com.example</groupId><artifactId>core</artifactId><version>1.0</version></dependency></dependencies></project>",
                "<project><dependencies><dependency><groupId>com.example</groupId><artifactId>core</artifactId><version>\${project.version}</version></dependency></dependencies></project>",
                "<project><dependencies><dependency><groupId>com.example</groupId><artifactId>core</artifactId><version>[1.0,2.0)</version></dependency></dependencies></project>",
                "<project><dependencies><dependency><groupId>com.example</groupId><artifactId>core</artifactId></dependency></dependencies></project>",
                "<project><dependencies><dependency><groupId>com.example</groupId><artifactId>core</artifactId><version>1.0</version></dependency><dependency><groupId>com.example</groupId><artifactId>core</artifactId><version>2.0</version></dependency></dependencies></project>",
                "<project><dependencies><dependency><groupId>com.example</groupId></dependency></dependencies></project>",
                "<project><dependencies><dependency><groupId>com.example</groupId><artifactId>core</artifactId><version>1.0</version></dependency></dependencies>",
                "<project><dependencies><dependency><groupId>com.example</groupId><artifactId>core</artifactId><version>1.<x>0</x></version></dependency></dependencies></project>",
                "<project><dependencyManagement><dependencies><dependency><groupId>com.example</groupId><artifactId>core</artifactId><version>1.0</version></dependency></dependencies></dependencyManagement></project>",
                "<project><dependencies/></project>",
                "<project></project>"
            )
            invalid.forEach { contents ->
                pom.writeText(contents)
                assertNotEquals("accepted:\n$contents", 0, run(MavenDependencyMutation.previewCommand(set())).first)
            }
            pom.writeText("<project><dependencies><dependency><groupId>com.example</groupId><artifactId>core</artifactId><version>1.0</version></dependency> <dependency><groupId>org.other</groupId><artifactId>util</artifactId><version>2.0</version></dependency></dependencies></project>")
            val compactRemove = MavenDependencyMutation.validate("org.other", "util", MavenDependencyMutation.Action.REMOVE, null)!!
            assertNotEquals(0, run(MavenDependencyMutation.previewCommand(compactRemove)).first)

            pom.writeText("<project><dependencies><dependency><groupId>com.example</groupId><artifactId>core</artifactId><version>1.0</version></dependency></dependencies></project>")
            pom.delete()
            Files.createSymbolicLink(pom.toPath(), File(root, "review.patch").toPath())
            assertNotEquals(0, run(MavenDependencyMutation.previewCommand(set())).first)
            pom.delete()
            pom.writeBytes(byteArrayOf(0xff.toByte(), 0xfe.toByte()))
            assertNotEquals(0, run(MavenDependencyMutation.previewCommand(set())).first)
        } finally { root.deleteRecursively() }
    }
}
