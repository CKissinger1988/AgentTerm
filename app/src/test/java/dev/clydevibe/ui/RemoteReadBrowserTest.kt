package dev.clydevibe.ui

import java.io.File
import java.nio.file.Files
import java.util.Base64
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RemoteReadBrowserTest {
    private val profile = RemoteSshProfile("example.com", "user", remotePath = "/project")

    private fun frame(bytes: ByteArray): String =
        "CV_REMOTE_READ_BEGIN\n" + Base64.getEncoder().encodeToString(bytes) + "\nCV_REMOTE_READ_END\n"

    @Test fun commandRequiresTrustedNoninteractiveConnectionAndBounds() {
        val command = RemoteReadBrowser.command(profile, listOf("folder ' name"), false)
        assertTrue(command.contains("BatchMode=yes"))
        assertTrue(command.contains("StrictHostKeyChecking=yes"))
        assertTrue(command.contains("timeout --kill-after=2s 25s"))
        assertTrue(runCatching { RemoteReadBrowser.command(profile, listOf(".."), false) }.isFailure)
        assertTrue(runCatching { RemoteReadBrowser.command(profile, listOf("a/b"), false) }.isFailure)
        assertTrue(runCatching { RemoteReadBrowser.command(profile, listOf("bad\nname"), true) }.isFailure)
    }

    @Test fun parsesBoundedRecordsAndManifestHintsWithoutRunningCommands() {
        val raw = "f\tpackage.json\u0000d\tsrc\u0000f\tbad\nname\u0000"
        val listing = RemoteReadBrowser.listing(frame(raw.toByteArray())).getOrThrow()
        assertEquals(listOf("src", "package.json"), listing.entries.map { it.name })
        assertEquals(1, listing.skipped)
        assertEquals(listOf("npm run build", "npm test"), RemoteReadBrowser.suggestedTasks(listing.entries))
        assertTrue(RemoteReadBrowser.listing("unframed response").isFailure)
        assertTrue(RemoteReadBrowser.preview(frame(byteArrayOf(0, 1, 2))).isFailure)
        val longText = "a".repeat(RemoteReadBrowser.MAX_PREVIEW_BYTES + 1)
        val preview = RemoteReadBrowser.preview(frame(longText.toByteArray())).getOrThrow()
        assertTrue(preview.truncated)
        assertEquals(RemoteReadBrowser.MAX_PREVIEW_BYTES, preview.text.length)
    }

    @Test fun actualReadOnlyScriptListsPreviewsAndRefusesSymlinkEscape() {
        assumeTrue(runCatching {
            ProcessBuilder("bash", "-c", "find --version && head --version && base64 --version")
                .redirectErrorStream(true).start().let { process ->
                    process.inputStream.bufferedReader().readText()
                    process.waitFor() == 0
                }
        }.getOrDefault(false))
        val root = Files.createTempDirectory("remote-browse").toFile()
        val outside = Files.createTempDirectory("remote-outside").toFile()
        try {
            val remote = profile.copy(remotePath = root.absolutePath)
            File(root, "folder ' name").mkdir()
            File(root, "README.txt").writeText("hello\n")
            File(outside, "private.txt").writeText("outside")
            Files.createSymbolicLink(File(root, "escape").toPath(), outside.toPath())
            Files.createSymbolicLink(File(root, "link.txt").toPath(), File(outside, "private.txt").toPath())
            fun run(segments: List<String>, file: Boolean): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", RemoteReadBrowser.script(remote, segments, file))
                    .redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            val (listCode, listing) = run(emptyList(), false)
            assertEquals(listing, 0, listCode)
            assertEquals(setOf("folder ' name", "README.txt"), RemoteReadBrowser.listing(listing).getOrThrow().entries.map { it.name }.toSet())
            val (fileCode, content) = run(listOf("README.txt"), true)
            assertEquals(content, 0, fileCode)
            assertEquals("hello\n", RemoteReadBrowser.preview(content).getOrThrow().text)
            assertNotEquals(0, run(listOf("escape"), false).first)
            assertNotEquals(0, run(listOf("link.txt"), true).first)
        } finally {
            root.deleteRecursively()
            outside.deleteRecursively()
        }
    }
}
