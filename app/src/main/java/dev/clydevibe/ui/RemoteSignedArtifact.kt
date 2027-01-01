package dev.clydevibe.ui

import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** Verifies a builder's signed assertion about an observed local artifact, not the build process. */
internal object RemoteSignedArtifact {
    private val hex = Regex("[0-9a-f]{64}")
    private val build = Regex("[A-Za-z0-9][A-Za-z0-9._:/@+-]{0,255}")
    private val path = Regex("[A-Za-z0-9._/-]{1,1024}")

    data class Observation(val size: Long, val sha256: String)

    private fun hash(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }

    fun statement(observation: Observation, remotePath: String, buildReference: String): ByteArray {
        require(observation.size in 0..RemoteArtifactTransfer.MAX_BYTES.toLong() && hex.matches(observation.sha256))
        require(path.matches(remotePath) && remotePath.split('/').none { it.isEmpty() || it == "." || it == ".." }) {
            "Enter a relative artifact path with letters, digits, dots, underscores, slashes or hyphens."
        }
        require(build.matches(buildReference)) { "Enter a bounded build reference, such as a commit or CI run ID." }
        return ("ClydeVibe-artifact-v1\npath=$remotePath\nbuild=$buildReference\n" +
            "size=${observation.size}\nsha256=${observation.sha256}\n").toByteArray(Charsets.UTF_8)
    }

    fun observe(root: File, name: String): Observation {
        require(RemoteArtifactTransfer.projectCurrent(root) && RemoteArtifactTransfer.validName(name))
        val directory = File(root, RemoteArtifactTransfer.DIRECTORY)
        val file = File(directory, name)
        require(directory.isDirectory && directory.canonicalFile == directory.absoluteFile &&
            file.canonicalFile == file.absoluteFile && !Files.isSymbolicLink(file.toPath())) { "Artifact path is missing or redirected." }
        val p = file.toPath()
        fun attributes() = Files.readAttributes(p, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        val before = attributes()
        require(before.isRegularFile && before.size() in 0..RemoteArtifactTransfer.MAX_BYTES.toLong()) {
            "Artifact must be a regular file of at most 8 MiB."
        }
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        Files.newByteChannel(p, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { channel ->
            val buffer = ByteBuffer.allocate(8192)
            while (true) {
                buffer.clear()
                val count = channel.read(buffer)
                if (count < 0) break
                require(count > 0) { "Artifact read stalled." }
                size += count
                require(size <= before.size()) { "Artifact size changed." }
                digest.update(buffer.array(), 0, count)
            }
        }
        val after = attributes()
        require(after.isRegularFile && size == before.size() && after.size() == size &&
            before.fileKey() == after.fileKey() && before.lastModifiedTime() == after.lastModifiedTime() &&
            before.creationTime() == after.creationTime() && file.canonicalFile == file.absoluteFile &&
            directory.canonicalFile == directory.absoluteFile && RemoteArtifactTransfer.projectCurrent(root)) {
            "Artifact or project changed while reading."
        }
        return Observation(size, hash(digest.digest()))
    }

    private fun decode(input: String, max: Int): ByteArray {
        require(input.length <= max && input.all { it in 'A'..'Z' || it in 'a'..'z' ||
            it in '0'..'9' || it in "+/=" || it in " \r\n\t" }) { "Invalid base64 input." }
        return Base64.getDecoder().decode(input.filterNot { it in " \r\n\t" })
    }

    fun verify(statement: ByteArray, publicKey: String, expectedFingerprint: String, signature: String): Boolean {
        require(statement.size in 1..2048)
        require(hex.matches(expectedFingerprint)) { "Enter the independently trusted SHA-256 public-key fingerprint in lowercase hex." }
        val encoded = decode(publicKey, 4096)
        val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(encoded)) as RSAPublicKey
        require(key.modulus.bitLength() in 2048..4096 && key.encoded.contentEquals(encoded)) {
            "Use a canonical 2048–4096 bit RSA SubjectPublicKeyInfo public key."
        }
        require(hash(MessageDigest.getInstance("SHA-256").digest(encoded)) == expectedFingerprint) {
            "Public key does not match the independently trusted fingerprint."
        }
        val sig = decode(signature, 1024)
        require(sig.size == (key.modulus.bitLength() + 7) / 8) { "Signature length does not match key." }
        return Signature.getInstance("SHA256withRSA").run {
            initVerify(key)
            update(statement)
            verify(sig)
        }
    }
}
