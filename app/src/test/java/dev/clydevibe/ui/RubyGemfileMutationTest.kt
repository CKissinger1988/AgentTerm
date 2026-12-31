package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RubyGemfileMutationTest {
    @Test fun validatesGemNamesAndExactVersions() {
        val set = RubyGemfileMutation.Action.SET
        val remove = RubyGemfileMutation.Action.REMOVE
        assertNotNull(RubyGemfileMutation.validate("rake", set, "13.2.1"))
        assertNotNull(RubyGemfileMutation.validate("activerecord", set, "7.2.0.beta1"))
        assertNotNull(RubyGemfileMutation.validate("rake", set, "13.2"))
        assertNull(RubyGemfileMutation.validate("../rake", set, "13.2.1"))
        assertNull(RubyGemfileMutation.validate("rake]", set, "13.2.1"))
        assertNull(RubyGemfileMutation.validate("rake", set, "~> 13.0"))
        assertNull(RubyGemfileMutation.validate("rake", set, "13.2.1, < 14"))
        assertNull(RubyGemfileMutation.validate("rake", set, ">= 13.0"))
        assertNull(RubyGemfileMutation.validate("rake", remove, "13.2.1"))
    }

    @Test fun commandIsPrivateOfflineAndNeverAppliesDiff() {
        val request = RubyGemfileMutation.validate("rake", RubyGemfileMutation.Action.SET, "13.2.1")!!
        val command = RubyGemfileMutation.previewCommand(request)
        assertTrue(command.contains("python3 -I"))
        assertTrue(command.contains("O_NOFOLLOW"))
        assertTrue(command.contains("'rake' 'SET' '13.2.1'"))
        assertTrue(command.contains("git --no-pager diff --no-index"))
        assertFalse(command.contains("git apply"))
        assertFalse(command.contains("bundle install"))
        assertFalse(command.contains("bundle update"))
    }

    @Test fun realPreviewAppliesOnlyReviewedGemfileChangeAndRejectsUnsupportedInput() {
        assumeTrue(runCatching {
            ProcessBuilder("bash", "-c", "command -v python3 && command -v git").start().waitFor() == 0
        }.getOrDefault(false))
        val root = Files.createTempDirectory("gemfile-mutation").toFile()
        try {
            val gemfile = File(root, "Gemfile")
            val lock = File(root, "Gemfile.lock").apply { writeText("unchanged lock") }
            val original = """
                source "https://rubygems.org"

                # keep comment
                gem "rake", "13.0.0"  # keep annotation
                gem 'json'
                gem 'rspec', '~> 3.13'

                group :test do
                  gem "minitest", "5.20.0"
                end
            """.trimIndent() + "\n"
            gemfile.writeText(original)
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun set(name: String = "rake", version: String = "13.2.1") =
                RubyGemfileMutation.validate(name, RubyGemfileMutation.Action.SET, version)!!

            val (code, output) = run(RubyGemfileMutation.previewCommand(set()))
            assertEquals(output, 0, code)
            assertEquals(original, gemfile.readText())
            assertEquals("unchanged lock", lock.readText())
            val patch = ReviewedRepairPatch.parse(output).getOrThrow()
            assertEquals(listOf("Gemfile"), patch.paths)
            assertEquals(ReviewedRepairPatch.Operation.MODIFY, patch.changes.single().operation)
            File(root, "review.patch").writeText(patch.text)
            assertEquals(0, run("git apply --check review.patch").first)
            assertEquals(0, run("git apply review.patch").first)
            assertTrue(gemfile.readText().contains("gem \"rake\", \"13.2.1\"  # keep annotation"))
            assertTrue(gemfile.readText().contains("gem 'rspec', '~> 3.13'"))
            assertNotEquals(0, run(RubyGemfileMutation.previewCommand(set())).first)

            gemfile.writeText(original)
            val pinJson = set("json", "2.7.2")
            val (jsonCode, jsonOutput) = run(RubyGemfileMutation.previewCommand(pinJson))
            assertEquals(jsonOutput, 0, jsonCode)
            assertTrue(jsonOutput.contains("+gem 'json', '2.7.2'"))

            gemfile.writeText(original)
            val add = set("nokogiri", "1.16.7")
            val (addCode, addOutput) = run(RubyGemfileMutation.previewCommand(add))
            assertEquals(addOutput, 0, addCode)
            assertTrue(addOutput.contains("+gem 'nokogiri', '1.16.7'"))
            val addPatch = ReviewedRepairPatch.parse(addOutput).getOrThrow()
            File(root, "add.patch").writeText(addPatch.text)
            assertEquals(0, run("git apply add.patch").first)
            assertTrue(gemfile.readText().endsWith("gem 'nokogiri', '1.16.7'\n"))

            gemfile.writeText(original)
            val remove = RubyGemfileMutation.validate("minitest", RubyGemfileMutation.Action.REMOVE, null)!!
            val (removeCode, removeOutput) = run(RubyGemfileMutation.previewCommand(remove))
            assertEquals(removeOutput, 0, removeCode)
            val removePatch = ReviewedRepairPatch.parse(removeOutput).getOrThrow()
            File(root, "remove.patch").writeText(removePatch.text)
            assertEquals(0, run("git apply remove.patch").first)
            assertFalse(gemfile.readText().contains("minitest"))
            assertNotEquals(0, run(RubyGemfileMutation.previewCommand(remove)).first)

            gemfile.writeText("=begin\ngem \"rake\", \"10.0\"\n=end\ngem \"rake\", \"13.0\"\n")
            val (commentCode, commentOutput) = run(RubyGemfileMutation.previewCommand(set()))
            assertEquals(commentOutput, 0, commentCode)
            assertTrue(commentOutput.contains("+gem \"rake\", \"13.2.1\""))
            assertFalse(commentOutput.contains("-gem \"rake\", \"10.0\""))
            gemfile.writeText("gem(\"rake\", \"13.0\")\n")
            assertNotEquals(0, run(RubyGemfileMutation.previewCommand(set())).first)
            gemfile.writeText("data = <<~TEXT\ngem \"rake\", \"13.0\"\nTEXT\n")
            assertNotEquals(0, run(RubyGemfileMutation.previewCommand(set())).first)

            listOf(
                "gem 'rake', '~> 13.0'\n",
                "gem 'rake', '>= 13.0'\n",
                "gem 'rake', '13.0', '13.1'\n",
                "gem 'rake', group: :test\n",
                "gem 'rake', '13.0'\ngem \"rake\", '13.1'\n",
                "gem 'rake', :require => false\n"
            ).forEach { contents ->
                gemfile.writeText(contents)
                assertNotEquals("accepted: $contents", 0, run(RubyGemfileMutation.previewCommand(set())).first)
            }
            gemfile.writeText("gem 'rake', '13.0'\n")
            gemfile.delete()
            Files.createSymbolicLink(gemfile.toPath(), File(root, "review.patch").toPath())
            assertNotEquals(0, run(RubyGemfileMutation.previewCommand(set())).first)
            gemfile.delete()
            gemfile.writeBytes(byteArrayOf(0xff.toByte(), 0xfe.toByte()))
            assertNotEquals(0, run(RubyGemfileMutation.previewCommand(set())).first)
        } finally { root.deleteRecursively() }
    }
}
