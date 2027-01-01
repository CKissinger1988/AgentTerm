package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RemoteLocalTextComparisonTest {
    @Test fun comparesObservedBytesAndRejectsAliasesOrTruncatedPreviews() {
        val root = Files.createTempDirectory("remote-compare").toFile().canonicalFile
        try {
            val file = File(root, "source.txt").apply { writeText("one\n") }
            val remote = RemoteReadBrowser.Preview("two\n", false)
            val result = RemoteLocalTextComparison.compare(root, listOf(file.name), remote)
            assertEquals(RemoteTextEdit.digest("one\n"), result.localDigest)
            assertEquals(RemoteTextEdit.digest("two\n"), result.remoteDigest)
            assertEquals(1, result.lines.removed)
            assertEquals(1, result.lines.added)
            assertTrue(runCatching { RemoteLocalTextComparison.compare(root, listOf(file.name), remote.copy(truncated = true)) }.isFailure)
            Files.createSymbolicLink(File(root, "alias.txt").toPath(), file.toPath())
            assertTrue(runCatching { RemoteLocalTextComparison.compare(root, listOf("alias.txt"), remote) }.isFailure)
            file.writeBytes(byteArrayOf(0xc3.toByte()))
            assertTrue(runCatching { RemoteLocalTextComparison.compare(root, listOf(file.name), remote) }.isFailure)
        } finally { root.deleteRecursively() }
    }
}
