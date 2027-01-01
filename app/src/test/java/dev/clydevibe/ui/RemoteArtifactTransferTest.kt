package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class RemoteArtifactTransferTest {
    private fun sha(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    @Test fun eligibilityAndFileNameValidationAreConservative() {
        assertTrue(RemoteArtifactTransfer.eligible(listOf("app", "build", "outputs", "app-release.apk")))
        assertTrue(RemoteArtifactTransfer.eligible(listOf("artifact.bin")))
        assertFalse(RemoteArtifactTransfer.eligible(emptyList()))
        assertFalse(RemoteArtifactTransfer.eligible(listOf("..", "file")))
        assertFalse(RemoteArtifactTransfer.eligible(listOf("folder/file")))
        assertFalse(RemoteArtifactTransfer.eligible(listOf("bad\nname")))
        assertFalse(RemoteArtifactTransfer.eligible(listOf(".env")))
        assertFalse(RemoteArtifactTransfer.eligible(listOf("folder", "id_rsa")))
        assertFalse(RemoteArtifactTransfer.eligible(listOf("signing.jks")))
        assertTrue(RemoteArtifactTransfer.validName("app-release.apk"))
        assertTrue(RemoteArtifactTransfer.validName("build_1.tar.gz"))
        assertFalse(RemoteArtifactTransfer.validName(""))
        assertFalse(RemoteArtifactTransfer.validName("../escape.apk"))
        assertFalse(RemoteArtifactTransfer.validName(".hidden"))
        assertFalse(RemoteArtifactTransfer.validName("dir/file.apk"))
        assertFalse(RemoteArtifactTransfer.validName("name."))
        assertFalse(RemoteArtifactTransfer.validName("a".repeat(129)))
    }

    @Test fun commandRequiresTrustedNoninteractiveSsh() {
        val profile = RemoteSshProfile("build.example.test", "dev", 2222, "/srv/project")
        val command = RemoteArtifactTransfer.command(profile, listOf("app", "output.apk"))
        assertTrue(command.contains("-o BatchMode=yes"))
        assertTrue(command.contains("-o StrictHostKeyChecking=yes"))
        assertTrue(command.contains("-p 2222"))
        assertTrue(command.contains("python3"))
        assertTrue(command, command.contains("app") && command.contains("output.apk"))
        assertFalse(command.contains("ssh-rsa"))
        assertTrue(runCatching { RemoteArtifactTransfer.command(profile, listOf(".env")) }.isFailure)
        assertTrue(runCatching { RemoteArtifactTransfer.command(profile.copy(host = "bad host"), listOf("a")) }.isFailure)
    }

    @Test fun remoteScriptTransfersOnlyBoundedRegularFilesAndParserRejectsTampering() {
        assumeTrue(runCatching { ProcessBuilder("bash", "-c", "command -v python3").start().waitFor() == 0 }.getOrDefault(false))
        val remote = Files.createTempDirectory("remote-artifact").toFile()
        val local = Files.createTempDirectory("local-project").toFile()
        try {
            val binary = byteArrayOf(0, 1, 2, 3, 127, -1, -2, 65, 66, 10, 13)
            File(remote, "sub").mkdirs()
            val file = File(remote, "sub/artifact.bin").apply { writeBytes(binary) }
            fun fetch(parts: List<String>, args: List<String> = emptyList()): Pair<Int, String> {
                val command = listOf("python3", "-I", "-c", RemoteArtifactTransfer.script) + args + remote.absolutePath + parts
                val process = ProcessBuilder(command).redirectErrorStream(false).start()
                val output = process.inputStream.bufferedReader().readText()
                val errors = process.errorStream.bufferedReader().readText()
                return process.waitFor() to (output + errors)
            }
            val alias = File(remote, "alias")
            Files.createSymbolicLink(alias.toPath(), File(remote, "sub").toPath())
            assertNotEquals(0, fetch(listOf("alias", "artifact.bin"), listOf("--preview")).first)
            val (previewCode, previewOutput) = fetch(listOf("sub", "artifact.bin"), listOf("--preview"))
            assertEquals(previewOutput, 0, previewCode)
            val preview = RemoteArtifactTransfer.parsePreview(previewOutput).getOrThrow()
            assertEquals(sha(binary), preview.sha256)
            assertEquals(binary.size, preview.size)
            assertFalse(previewOutput.contains("CV_REMOTE_ARTIFACT_BEGIN"))
            assertTrue(RemoteArtifactTransfer.parsePreview(previewOutput + "payload").isFailure)
            val identity = listOf("--expect", preview.sha256, preview.size.toString())
            val (reviewedCode, reviewedOutput) = fetch(listOf("sub", "artifact.bin"), identity)
            assertEquals(reviewedOutput, 0, reviewedCode)
            assertArrayEquals(binary, RemoteArtifactTransfer.parse(reviewedOutput).getOrThrow().bytes)
            file.writeBytes(binary.copyOf().apply { this[0] = 42 })
            val (staleCode, staleOutput) = fetch(listOf("sub", "artifact.bin"), identity)
            assertNotEquals(0, staleCode)
            assertFalse(staleOutput.contains("CV_REMOTE_ARTIFACT_BEGIN"))
            file.writeBytes(binary)
            val (code, output) = fetch(listOf("sub", "artifact.bin"))
            assertEquals(output, 0, code)
            val transfer = RemoteArtifactTransfer.parse(output).getOrThrow()
            assertArrayEquals(binary, transfer.bytes)
            assertEquals(binary.size, transfer.size)
            assertEquals(sha(binary), transfer.sha256)
            assertEquals(binary.size, RemoteArtifactTransfer.parse("""
                CV_REMOTE_ARTIFACT_BEGIN ${sha(binary)} ${binary.size}
                ${java.util.Base64.getEncoder().encodeToString(binary)}
                CV_REMOTE_ARTIFACT_END
            """.trimIndent()).getOrThrow().size)
            assertTrue(RemoteArtifactTransfer.parse(output.replace(sha(binary), "0".repeat(64))).isFailure)
            assertTrue(RemoteArtifactTransfer.parse(output.replaceFirst(Regex("[A-Za-z0-9+/]"), "!")).isFailure)
            assertTrue(RemoteArtifactTransfer.parse(output.lines().dropLast(2).joinToString("\n")).isFailure)
            assertTrue(RemoteArtifactTransfer.parse(output + "\nCV_REMOTE_ARTIFACT_END").isFailure)
            assertTrue(RemoteArtifactTransfer.parse(output.replace(" ${binary.size}\n", " 999\n")).isFailure)
            assertTrue(RemoteArtifactTransfer.parse("x".repeat(RemoteArtifactTransfer.MAX_OUTPUT_CHARS + 1)).isFailure)

            val provenance = RemoteArtifactTransfer.Provenance(
                "artifact.bin", "a".repeat(64), "b".repeat(64), 1_700_000_000_000L)
            val saved = RemoteArtifactTransfer.save(local, "artifact.bin", transfer, provenance).getOrThrow()
            assertEquals(".clydevibe/remote-artifacts/artifact.bin", saved.relativeTo(local).invariantSeparatorsPath)
            assertArrayEquals(binary, saved.readBytes())
            val record = File(saved.parentFile, "artifact.bin.provenance.json").readText()
            assertTrue(record.contains("\"sha256\":\"${sha(binary)}\""))
            assertTrue(record.contains("\"remotePath\":\"artifact.bin\""))
            assertTrue(record.contains("\"advisory\":true"))
            assertTrue(record.contains("\"localName\":\"artifact.bin\""))
            assertFalse(record.contains("build.example.test"))
            assertTrue(RemoteArtifactTransfer.save(local, "artifact.bin", transfer, provenance).isFailure)
            val leftover = File(saved.parentFile, "held.bin.provenance.json")
            leftover.writeText("{\"advisory\":true}\n")
            assertTrue(RemoteArtifactTransfer.save(local, "held.bin", transfer, provenance).isFailure)
            assertFalse(File(saved.parentFile, "held.bin").exists())
            assertEquals("{\"advisory\":true}\n", leftover.readText())
            leftover.delete()
            assertTrue(RemoteArtifactTransfer.save(local, "bad-binding.bin", transfer,
                provenance.copy(projectBinding = "not-a-digest")).isFailure)
            assertFalse(File(saved.parentFile, "bad-binding.bin").exists())
            assertFalse(File(saved.parentFile, "bad-binding.bin.provenance.json").exists())
            val linkRecord = File(saved.parentFile, "linked.bin.provenance.json")
            Files.createSymbolicLink(linkRecord.toPath(), saved.toPath())
            assertTrue(RemoteArtifactTransfer.save(local, "linked.bin", transfer, provenance).isFailure)
            assertTrue(Files.isSymbolicLink(linkRecord.toPath()))
            assertFalse(File(saved.parentFile, "linked.bin").exists())
            linkRecord.delete()
            assertEquals("*\n!.gitignore\n", File(local, ".clydevibe/remote-artifacts/.gitignore").readText())
            assertTrue(RemoteArtifactTransfer.save(local, "artifact.bin", transfer).isFailure)
            assertArrayEquals(binary, saved.readBytes())
            assertTrue(RemoteArtifactTransfer.parse(output.replace(" ${binary.size}\n", " 1\n")).isFailure)
            val link = File(saved.parentFile, "existing-link.bin")
            Files.createSymbolicLink(link.toPath(), saved.toPath())
            assertTrue(RemoteArtifactTransfer.save(local, link.name, transfer).isFailure)
            assertTrue(Files.isSymbolicLink(link.toPath()))
            assertArrayEquals(binary, saved.readBytes())
            val ignore = File(saved.parentFile, ".gitignore")
            ignore.writeText("")
            assertTrue(RemoteArtifactTransfer.save(local, "ignored.bin", transfer).isFailure)
            assertEquals("", ignore.readText())
            ignore.writeText("*.tmp\n")
            assertTrue(RemoteArtifactTransfer.save(local, "unignored.bin", transfer, provenance).isFailure)
            assertFalse(File(saved.parentFile, "unignored.bin").exists())
            assertEquals("*.tmp\n", ignore.readText())
            ignore.writeText("*\n!exposed.bin\n")
            assertTrue(RemoteArtifactTransfer.save(local, "exposed.bin", transfer, provenance).isFailure)
            assertFalse(File(saved.parentFile, "exposed.bin.provenance.json").exists())
            ignore.writeText("# Managed artifacts\n*\n!.gitignore\n")
            assertTrue(RemoteArtifactTransfer.save(local, "safe.bin", transfer, provenance).isSuccess)
            ignore.writeText("*\n!.gitignore\n")
            assertTrue(RemoteArtifactTransfer.save(local, "../escape.bin", transfer).isFailure)
            assertTrue(RemoteArtifactTransfer.save(local, "bad.bin", transfer.copy(sha256 = "0".repeat(64))).isFailure)

            File(remote, "empty.bin").writeBytes(ByteArray(0))
            val (emptyCode, emptyOutput) = fetch(listOf("empty.bin"))
            assertEquals(emptyOutput, 0, emptyCode)
            assertEquals(0, RemoteArtifactTransfer.parse(emptyOutput).getOrThrow().size)
            File(remote, "big.bin").writeBytes(ByteArray(RemoteArtifactTransfer.MAX_BYTES + 1))
            assertNotEquals(0, fetch(listOf("big.bin")).first)
            assertNotEquals(0, fetch(listOf("sub", "missing.bin")).first)
            assertNotEquals(0, fetch(listOf("..", "artifact.bin")).first)
            Files.createSymbolicLink(File(remote, "link").toPath(), file.toPath())
            assertNotEquals(0, fetch(listOf("link")).first)
            Files.createSymbolicLink(File(remote, "linkdir").toPath(), File(remote, "sub").toPath())
            assertNotEquals(0, fetch(listOf("linkdir", "artifact.bin")).first)
            assertNotEquals(0, fetch(emptyList()).first)

            val other = Files.createTempDirectory("local-symlink").toFile()
            try {
                File(other, ".clydevibe").delete()
                Files.createSymbolicLink(File(other, ".clydevibe").toPath(), local.toPath())
                assertTrue(RemoteArtifactTransfer.save(other, "other.bin", transfer).isFailure)
            } finally { other.deleteRecursively() }
        } finally {
            remote.deleteRecursively()
            local.deleteRecursively()
        }
    }

    @Test fun removedOrRedirectedReviewedProjectCannotReceiveArtifacts() {
        val parent = Files.createTempDirectory("reviewed-project-parent").toFile().canonicalFile
        try {
            val project = File(parent, "project").apply { mkdir() }
            val other = File(parent, "other").apply { mkdir() }
            val bytes = byteArrayOf(1, 2, 3)
            val transfer = RemoteArtifactTransfer.Transfer(sha(bytes), bytes.size, bytes)
            assertTrue(RemoteArtifactTransfer.projectCurrent(project))
            assertTrue(project.delete())
            assertFalse(RemoteArtifactTransfer.projectCurrent(project))
            assertTrue(RemoteArtifactTransfer.save(project, "artifact.bin", transfer).isFailure)
            assertFalse(project.exists())
            Files.createSymbolicLink(project.toPath(), other.toPath())
            assertFalse(RemoteArtifactTransfer.projectCurrent(project))
            assertTrue(RemoteArtifactTransfer.save(project, "artifact.bin", transfer).isFailure)
            assertFalse(File(other, ".clydevibe").exists())
            assertTrue(Files.isSymbolicLink(project.toPath()))
        } finally { parent.deleteRecursively() }
    }

    @Test fun reviewedSelectionUsesEligibleFilesInPageOrder() {
        val entries = listOf("a.apk", "sub/b.txt", ".ssh/key", "../bad", ".env", "a.apk")
            .map { RemoteReadBrowser.Entry(it, false) } + RemoteReadBrowser.Entry("dir", true)
        val paths = RemoteArtifactTransfer.candidates(listOf("out"), entries)
        assertEquals(listOf(listOf("out", "a.apk"), listOf("out", "sub", "b.txt")), paths)
        assertEquals(paths, RemoteArtifactTransfer.selection(paths, listOf(1, 0)))
        for (indices in listOf(emptyList(), listOf(1, 1), listOf(-1), listOf(2))) {
            assertNull(RemoteArtifactTransfer.selection(paths, indices))
        }
        val many = List(6) { listOf("file$it") }
        assertNull(RemoteArtifactTransfer.selection(many, many.indices.toList()))
        assertNull(RemoteArtifactTransfer.selection(listOf(listOf("secret.pem")), listOf(0)))
    }

    @Test fun outputBrowserRequiresCompletedSuccess() {
        val success = RemoteTaskHistory.Entry("id", "profile", 1L, 10L, RemoteTaskHistory.Outcome.SUCCESS, 0)
        assertTrue(RemoteTaskHistory.canBrowseOutputs(success))
        assertFalse(RemoteTaskHistory.canBrowseOutputs(success.copy(exitCode = 255)))
        assertFalse(RemoteTaskHistory.canBrowseOutputs(success.copy(sequenceId = "s", step = 1, total = 2)))
        assertTrue(RemoteTaskHistory.canBrowseOutputs(success.copy(sequenceId = "s", step = 2, total = 2)))
        RemoteTaskHistory.Outcome.entries.filterNot { it == RemoteTaskHistory.Outcome.SUCCESS }.forEach {
            assertFalse(RemoteTaskHistory.canBrowseOutputs(success.copy(outcome = it)))
        }
    }
}
