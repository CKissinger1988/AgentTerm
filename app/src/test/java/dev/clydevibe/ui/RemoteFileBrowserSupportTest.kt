package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class RemoteFileBrowserSupportTest {
    private val profile = RemoteSshProfile("dev.example.com", "builder", 2222, "/srv/remote project")

    @Test fun buildsNonInteractiveReadOnlyDirectoryListingCommand() {
        val command = RemoteFileBrowserSupport.directoryCommand(profile, "src/O'Reilly")
        assertTrue(command.contains("ssh -T -p 2222"))
        assertTrue(command.contains("-o BatchMode=yes"))
        assertTrue(command.contains("-o StrictHostKeyChecking=yes"))
        assertTrue(command.contains("find -P ."))
        assertTrue(command.contains(RemoteSshProfile.shellQuote("/srv/remote project/src/O'Reilly")))
        assertFalse(command.contains("StrictHostKeyChecking=ask"))
        assertFalse(command.contains("rm "))
    }

    @Test fun parsesRegularFilesAndDirectoriesAndSkipsSymlinksOrMalformedLines() {
        val listing = RemoteFileBrowserSupport.parseListing(
            "d\t0\tsrc\nf\t1024\tREADME.md\nl\t0\tprivate-link\nx\t3\tbad\nf\t4\tbad\u0000name\n"
        )
        assertEquals(2, listing.entries.size)
        assertTrue(listing.entries.first().isDirectory)
        assertEquals("src", listing.entries.first().name)
        assertEquals("README.md", listing.entries.last().name)
        assertEquals(3, listing.skippedEntries)
    }

    @Test fun boundsLargeDirectoryListings() {
        val output = (1..250).joinToString("\n") { "f\t1\tfile$it" }
        val listing = RemoteFileBrowserSupport.parseListing(output)
        assertEquals(RemoteFileBrowserSupport.MAX_ENTRIES, listing.entries.size)
        assertTrue(listing.truncated)
    }

    @Test fun navigatesOnlyWithinTheConfiguredRemoteRoot() {
        assertEquals("src/main", RemoteFileBrowserSupport.childPath("src", "main"))
        assertEquals("src", RemoteFileBrowserSupport.parentPath("src/main"))
        assertEquals("", RemoteFileBrowserSupport.parentPath("src"))
        assertThrows(IllegalArgumentException::class.java) {
            RemoteFileBrowserSupport.childPath("src", "../etc")
        }
        assertThrows(IllegalArgumentException::class.java) {
            RemoteFileBrowserSupport.directoryCommand(profile, "/etc")
        }
    }

    @Test fun buildsSafeBoundedScpDownloadCommands() {
        val command = RemoteFileBrowserSupport.downloadCommand(
            profile, "src/O'Reilly file.txt", "/root/projects/demo/remote-downloads/file.txt"
        )
        assertTrue(command.startsWith("exec scp -p -P 2222"))
        assertTrue(command.contains("-o BatchMode=yes"))
        assertTrue(command.contains(RemoteSshProfile.shellQuote("/srv/remote project/src/O'Reilly file.txt")))
        assertTrue(command.contains(RemoteSshProfile.shellQuote("/root/projects/demo/remote-downloads/file.txt")))
        assertThrows(IllegalArgumentException::class.java) {
            RemoteFileBrowserSupport.downloadCommand(profile, "../secret", "/root/projects/demo/file")
        }
        assertThrows(IllegalArgumentException::class.java) {
            RemoteFileBrowserSupport.downloadCommand(profile, "file.txt", "/root/projects/../secret")
        }
    }

    @Test fun sanitizesDownloadedNames() {
        assertEquals("weird_name.txt", RemoteFileBrowserSupport.safeDownloadName("weird name.txt"))
        assertThrows(IllegalArgumentException::class.java) {
            RemoteFileBrowserSupport.safeDownloadName("../secret")
        }
    }
}
