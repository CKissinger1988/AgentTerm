package dev.clydevibe.env

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Files

class LinuxWorkingDirectoryTest {
    @Test fun resolvesExistingDirectoryInsideRootfs() {
        val root = Files.createTempDirectory("clydevibe-rootfs").toFile()
        try {
            root.resolve("root/projects/demo").mkdirs()
            assertEquals("/root/projects/demo", LinuxWorkingDirectory.resolve(root, "/root/projects/demo"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun resolvesRootDirectory() {
        val root = Files.createTempDirectory("clydevibe-rootfs").toFile()
        try {
            assertEquals("/", LinuxWorkingDirectory.resolve(root, "/"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun rejectsPathsThatEscapeRootfs() {
        val root = Files.createTempDirectory("clydevibe-rootfs").toFile()
        try {
            try {
                LinuxWorkingDirectory.resolve(root, "/../../outside")
                fail("Expected a rootfs escape to be rejected")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun rejectsMissingDirectories() {
        val root = Files.createTempDirectory("clydevibe-rootfs").toFile()
        try {
            try {
                LinuxWorkingDirectory.resolve(root, "/root/does-not-exist")
                fail("Expected a missing directory to be rejected")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
