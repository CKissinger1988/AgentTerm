package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkspaceProfileCompatibilityTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun distinguishesLocalPrerequisitesFromRemoteReviewAndPreservesSizing() {
        val root = temp.newFolder("ubuntu")
        File(root, "root/project").mkdirs()
        val shell = PortableWorkspaceProfiles.Entry(SessionKind.SHELL, false, PortableWorkspaceProfiles.Size(100, 32))
        val codex = PortableWorkspaceProfiles.Entry(SessionKind.CODEX, false)
        val remoteCodex = codex.copy(remote = true)
        val entries = listOf(shell, codex, codex, remoteCodex)

        fun preview(runtimeInstalled: Boolean = true) = requireNotNull(
            WorkspaceProfileCompatibility.inspect(entries, "Destination", "/root/project", root, runtimeInstalled)
        )
        assertEquals(listOf("RUNTIME_UNAVAILABLE", "RUNTIME_UNAVAILABLE", "REMOTE_REVIEW"),
            preview(false).groups.map { it.status.name })
        assertEquals(WorkspaceProfileCompatibility.Status.SHELL_UNAVAILABLE, preview().groups.first().status)
        writeFile(root, "bin/sh", true)
        writeFile(root, "usr/bin/env", true)
        assertEquals(WorkspaceProfileCompatibility.Status.SETUP_REQUIRED, preview().groups[1].status)
        writeFile(root, "root/.clydevibe/setup.done")
        val before = preview()
        assertEquals(WorkspaceProfileCompatibility.Status.CLI_UNVERIFIED, before.groups[1].status)
        writeFile(root, "usr/local/bin/codex", true)

        val after = preview()
        assertNotEquals(before, after)
        assertEquals("Destination", after.workspace)
        assertEquals("/root/project", after.project)
        assertEquals(shell.size, after.groups.first().entry.size)
        assertEquals(listOf(1, 2, 1), after.groups.map { it.count })
        assertEquals(listOf("SHELL_PRESENT", "CLI_PRESENT", "REMOTE_REVIEW"), after.groups.map { it.status.name })
    }

    @Test fun rejectsAnInvalidProjectAndIgnoresExecutablesOutsideTheGuest() {
        val root = temp.newFolder("ubuntu")
        val outside = temp.newFolder("outside")
        writeFile(root, "bin/bash", true)
        writeFile(root, "usr/bin/env", true)
        writeFile(root, "root/.clydevibe/setup.done")
        val codex = writeFile(outside, "codex", true)
        val link = File(root, "usr/bin/codex")
        Files.createSymbolicLink(link.toPath(), codex.toPath())
        Files.createSymbolicLink(File(root, "root/escape").toPath(), outside.toPath())
        val entries = listOf(PortableWorkspaceProfiles.Entry(SessionKind.CODEX, false))

        fun preview(path: String) = WorkspaceProfileCompatibility.inspect(entries, "Default", path, root, true)
        assertNull(preview("/root/missing"))
        assertNull(preview("/root/escape"))
        val report = requireNotNull(preview("/root"))
        assertEquals(WorkspaceProfileCompatibility.Status.CLI_UNVERIFIED, report.groups.single().status)
    }

    private fun writeFile(root: File, path: String, executable: Boolean = false): File =
        File(root, path).apply {
            parentFile?.mkdirs()
            writeText("fixture")
            if (executable) check(setExecutable(true))
        }
}
