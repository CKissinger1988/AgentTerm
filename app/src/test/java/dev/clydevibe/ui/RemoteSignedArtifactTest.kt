package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64

class RemoteSignedArtifactTest {
    @Test fun signedStatementBindsContentPathAndBuild() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val key = Base64.getEncoder().encodeToString(pair.public.encoded)
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(pair.public.encoded)
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        val observation = RemoteSignedArtifact.Observation(4, "a".repeat(64))
        fun statement(path: String = "out/app.apk", build: String = "ci/12",
                      observed: RemoteSignedArtifact.Observation = observation) =
            RemoteSignedArtifact.statement(observed, path, build)
        val signed = Signature.getInstance("SHA256withRSA").run {
            initSign(pair.private)
            update(statement())
            Base64.getEncoder().encodeToString(sign())
        }
        assertTrue(RemoteSignedArtifact.verify(statement(), key, fingerprint, signed))
        assertFalse(RemoteSignedArtifact.verify(statement(build = "ci/13"), key, fingerprint, signed))
        assertFalse(RemoteSignedArtifact.verify(statement(path = "out/other.apk"), key, fingerprint, signed))
        assertFalse(RemoteSignedArtifact.verify(statement(observed = observation.copy(sha256 = "b".repeat(64))), key, fingerprint, signed))
        assertTrue(runCatching { RemoteSignedArtifact.verify(statement(), key, "0".repeat(64), signed) }.isFailure)
        assertTrue(runCatching { statement(path = "../artifact") }.isFailure)
        assertTrue(runCatching { statement(build = "x\nsha256=abc") }.isFailure)
    }

    @Test fun observesOnlyBoundedCanonicalLocalArtifact() {
        val root = Files.createTempDirectory("signed-artifact").toFile().canonicalFile
        try {
            val directory = File(root, RemoteArtifactTransfer.DIRECTORY)
            assertTrue(directory.mkdirs())
            val file = File(directory, "artifact.bin").apply { writeText("abc") }
            val observed = RemoteSignedArtifact.observe(root, file.name)
            assertEquals(3L, observed.size)
            assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", observed.sha256)
            assertTrue(runCatching { RemoteSignedArtifact.observe(root, "../artifact.bin") }.isFailure)
            val alias = File(directory, "alias.bin")
            Files.createSymbolicLink(alias.toPath(), file.toPath())
            assertTrue(runCatching { RemoteSignedArtifact.observe(root, alias.name) }.isFailure)
        } finally {
            root.deleteRecursively()
        }
    }
}
