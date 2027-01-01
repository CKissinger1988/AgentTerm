package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BoundedCaptureEvidenceTest {
    @Test fun readsAndHashesExactBytesWithinLimit() {
        val file = File.createTempFile("capture", ".txt")
        try {
            file.writeText("abc")
            assertEquals("abc", BoundedCaptureEvidence.read(file, 3))
            assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                BoundedCaptureEvidence.digest(file, 3))
            assertTrue(runCatching { BoundedCaptureEvidence.read(file, 2) }.isFailure)
            assertTrue(runCatching { BoundedCaptureEvidence.digest(file, 2) }.isFailure)
            file.writeText("")
            assertTrue(runCatching { BoundedCaptureEvidence.read(file, 3) }.isFailure)
        } finally {
            file.delete()
        }
    }

    @Test fun rejectsLinkedFilesAndLinkedParentDirectories() {
        val root = Files.createTempDirectory("capture-links").toFile()
        val folder = File(root, "folder").apply { mkdir() }
        val file = File(folder, "capture").apply { writeText("abc") }
        val link = File(root, "link")
        val linkedFolder = File(root, "linked-folder")
        try {
            Files.createSymbolicLink(link.toPath(), file.toPath())
            Files.createSymbolicLink(linkedFolder.toPath(), folder.toPath())
            assertTrue(runCatching { BoundedCaptureEvidence.digest(link, 3) }.isFailure)
            assertTrue(runCatching { BoundedCaptureEvidence.read(File(linkedFolder, "capture"), 3) }.isFailure)
        } finally {
            link.delete()
            linkedFolder.delete()
            file.delete()
            folder.delete()
            root.delete()
        }
    }
}
