package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DeviceTestHistoryTest {
    @Test fun loadsValidCapturesInHistoryOrder() {
        val root = Files.createTempDirectory("clyde-history").toFile()
        try {
            val project = File(root, "root/projects/demo").apply { mkdirs() }
            val dir = File(project, ".clydevibe/device-tests").apply { mkdirs() }
            val log = File(dir, "run.log").apply { writeText("I Test: ok") }
            val shot = File(dir, "run.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            File(dir, "history.tsv").writeText(
                "20261229-120000-1\tDEVICE1\t/${log.relativeTo(root).path}\t/${shot.relativeTo(root).path}\n"
            )
            val result = DeviceTestHistory.load(root, project)
            assertEquals(1, result.captures.size)
            assertEquals("DEVICE1", result.captures.single().serial)
            assertEquals(log.canonicalFile, result.captures.single().logFile)
            assertEquals(shot.canonicalFile, result.captures.single().screenshotFile)
            assertTrue(result.warning.isNullOrEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun skipsCapturePathsOutsideTheProjectHistoryDirectory() {
        val root = Files.createTempDirectory("clyde-history").toFile()
        try {
            val project = File(root, "root/projects/demo").apply { mkdirs() }
            val dir = File(project, ".clydevibe/device-tests").apply { mkdirs() }
            val secret = File(project, "private.log").apply { writeText("not a capture") }
            val shot = File(dir, "run.png").apply { writeBytes(byteArrayOf(1)) }
            File(dir, "history.tsv").writeText(
                "20261229-120000-1\tDEVICE1\t/${secret.relativeTo(root).path}\t/${shot.relativeTo(root).path}\n"
            )
            val result = DeviceTestHistory.load(root, project)
            assertTrue(result.captures.isEmpty())
            assertNotNull(result.warning)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun rejectsOversizedHistoryAndMissingCaptureFiles() {
        val root = Files.createTempDirectory("clyde-history").toFile()
        try {
            val project = File(root, "root/projects/demo").apply { mkdirs() }
            val dir = File(project, ".clydevibe/device-tests").apply { mkdirs() }
            val history = File(dir, "history.tsv")
            history.writeText("x".repeat((DeviceTestHistory.MAX_HISTORY_BYTES + 1).toInt()))
            assertTrue(DeviceTestHistory.load(root, project).warning.orEmpty().contains("2 MB"))
            history.writeText("20261229-120000-1\tDEVICE1\t/missing.log\t/missing.png\n")
            val result = DeviceTestHistory.load(root, project)
            assertTrue(result.captures.isEmpty())
            assertNotNull(result.warning)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun rejectsSymlinksThatEscapeTheCaptureDirectory() {
        val root = Files.createTempDirectory("clyde-history").toFile()
        try {
            val project = File(root, "root/projects/demo").apply { mkdirs() }
            val dir = File(project, ".clydevibe/device-tests").apply { mkdirs() }
            val secret = File(project, "private.log").apply { writeText("secret") }
            val shot = File(dir, "run.png").apply { writeBytes(byteArrayOf(1)) }
            val link = File(dir, "outside.log")
            runCatching { Files.createSymbolicLink(link.toPath(), secret.toPath()) }.getOrElse {
                return
            }
            File(dir, "history.tsv").writeText(
                "20261229-120000-1\tDEVICE1\t/${link.relativeTo(root).path}\t/${shot.relativeTo(root).path}\n"
            )
            assertTrue(DeviceTestHistory.load(root, project).captures.isEmpty())
            assertFalse(DeviceTestHistory.isSafeCaptureFile(root, project, link, 1024))
        } finally {
            root.deleteRecursively()
        }
    }
}
