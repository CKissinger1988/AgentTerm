package dev.clydevibe.ui

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RemoteTextEditTest {
    private val profile = RemoteSshProfile("example.com", "user", remotePath = "/project")
    private val preview = RemoteReadBrowser.Preview("first\n", false)

    @Test fun validatesBoundedEditsAndTrustedTransport() {
        val path = listOf("folder ' space", "file.kt")
        val command = RemoteTextEdit.command(profile, path, preview, "second\n")
        assertTrue(command.contains("BatchMode=yes"))
        assertTrue(command.contains("StrictHostKeyChecking=yes"))
        assertTrue(command.contains("base64 -d"))
        assertFalse(command.contains("second\n"))
        assertFalse(RemoteTextEdit.editable(listOf(".env"), preview))
        assertFalse(RemoteTextEdit.editable(listOf("..", "file"), preview))
        assertFalse(RemoteTextEdit.editable(path, preview.copy(truncated = true)))
        assertTrue(runCatching { RemoteTextEdit.command(profile, path, preview, "é".repeat(9000)) }.isFailure)
        assertTrue(runCatching { RemoteTextEdit.command(profile, path, preview, preview.text) }.isFailure)
        val hash = RemoteTextEdit.digest("second\n")
        assertTrue(RemoteTextEdit.confirmed("CV_REMOTE_EDIT_SAVED $hash\n", hash))
        assertFalse(RemoteTextEdit.confirmed("CV_REMOTE_EDIT_SAVED $hash\nCV_REMOTE_EDIT_SAVED $hash", hash))
    }

    @Test fun realWriterRejectsStaleAndAliasedFiles() {
        assumeTrue(runCatching {
            ProcessBuilder("python3", "-c", "import fcntl, os; assert hasattr(os, 'O_NOFOLLOW') and hasattr(os, 'listxattr')").start().waitFor() == 0
        }.getOrDefault(false))
        val root = Files.createTempDirectory("remote-edit").toFile()
        try {
            val file = File(root, "source file.kt").apply { writeText("first\n") }
            fun run(path: List<String>, old: String, new: String, input: String = new): Pair<Int, String> {
                val args = listOf("python3", "-I", "-c", RemoteTextEdit.writer, root.path,
                    RemoteTextEdit.digest(old), RemoteTextEdit.digest(new)) + path
                val process = ProcessBuilder(args).redirectErrorStream(true).start()
                process.outputStream.use { it.write(input.toByteArray()) }
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            val success = run(listOf(file.name), "first\n", "second\n")
            assertEquals(success.second, 0, success.first)
            assertTrue(RemoteTextEdit.confirmed(success.second, RemoteTextEdit.digest("second\n")))
            assertEquals("second\n", file.readText())
            assertNotEquals(0, run(listOf(file.name), "first\n", "stale").first)
            assertNotEquals(0, run(listOf(file.name), "second\n", "third", "truncated").first)
            assertEquals("second\n", file.readText())
            val xattr = ProcessBuilder("python3", "-c",
                "import os,sys; os.setxattr(sys.argv[1], 'user.clydevibe_test', b'preserve')", file.path)
                .redirectErrorStream(true).start()
            xattr.inputStream.use { it.readBytes() }
            if (xattr.waitFor() == 0) {
                assertNotEquals(0, run(listOf(file.name), "second\n", "unsafe").first)
                assertEquals("second\n", file.readText())
                assertEquals(0, ProcessBuilder("python3", "-c",
                    "import os,sys; assert os.getxattr(sys.argv[1], 'user.clydevibe_test') == b'preserve'; os.removexattr(sys.argv[1], 'user.clydevibe_test')",
                    file.path).start().waitFor())
            }
            Files.createSymbolicLink(File(root, "alias").toPath(), file.toPath())
            assertNotEquals(0, run(listOf("alias"), "second\n", "unsafe").first)
            val hardLinksSupported = runCatching { Files.createLink(File(root, "hard").toPath(), file.toPath()) }.isSuccess
            assumeTrue("Host filesystem does not permit hard links", hardLinksSupported)
            assertNotEquals(0, run(listOf(file.name), "second\n", "unsafe").first)
            assertEquals("second\n", file.readText())
            assertFalse(root.listFiles().orEmpty().any { it.name.startsWith(".clydevibe-edit-") })
        } finally {
            root.deleteRecursively()
        }
    }
}
