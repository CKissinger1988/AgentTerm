package dev.clydevibe.ui

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64

/** Bounded, digest-verified retrieval of one regular remote file into the local project. */
internal object RemoteArtifactTransfer {
    const val MAX_BYTES = 8 * 1024 * 1024
    const val MAX_OUTPUT_CHARS = 12_000_000
    const val DIRECTORY = ".clydevibe/remote-artifacts"
    private const val BEGIN = "CV_REMOTE_ARTIFACT_BEGIN"
    private const val END = "CV_REMOTE_ARTIFACT_END"
    private val hashPattern = Regex("[0-9a-f]{64}")
    private val namePattern = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")

    data class Transfer(val sha256: String, val size: Int, val bytes: ByteArray) {
        override fun equals(other: Any?): Boolean = other is Transfer &&
            sha256 == other.sha256 && size == other.size && bytes.contentEquals(other.bytes)
        override fun hashCode(): Int = 31 * (31 * sha256.hashCode() + size) + bytes.contentHashCode()
    }

    private fun component(value: String): Boolean = value.isNotEmpty() && value.length <= 255 &&
        value !in setOf(".", "..") && value.none { it == '/' || it.isISOControl() || it == '\uFFFD' ||
            Character.getType(it) == Character.FORMAT.toInt() }

    private fun sensitive(value: String): Boolean {
        val name = value.lowercase()
        return name == ".env" || name.startsWith(".env.") || name.startsWith("id_rsa") ||
            name.startsWith("id_ed25519") || name.endsWith(".pem") || name.endsWith(".key") ||
            name.endsWith(".jks") || name.endsWith(".p12") || name == ".git" || name == ".ssh"
    }

    fun eligible(segments: List<String>): Boolean =
        segments.isNotEmpty() && segments.size <= 32 && segments.all { component(it) && !sensitive(it) }

    fun validName(name: String): Boolean = namePattern.matches(name) && !name.endsWith(".")

    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    internal val script = """
import base64, hashlib, os, stat, sys

limit = 8388608
root, *parts = sys.argv[1:]
directory = source = None
try:
    if not parts or len(parts) > 32 or any(p in ('', '.', '..') or '/' in p for p in parts):
        raise ValueError('path')
    directory = os.open(root, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
    for part in parts[:-1]:
        child = os.open(part, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW, dir_fd=directory)
        os.close(directory)
        directory = child
    name = parts[-1]
    info = os.stat(name, dir_fd=directory, follow_symlinks=False)
    if not stat.S_ISREG(info.st_mode):
        raise ValueError('file type')
    source = os.open(name, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK, dir_fd=directory)
    opened = os.fstat(source)
    if not stat.S_ISREG(opened.st_mode) or opened.st_size > limit:
        raise ValueError('size')
    chunks = bytearray()
    while len(chunks) <= limit:
        chunk = os.read(source, min(65536, limit + 1 - len(chunks)))
        if not chunk:
            break
        chunks.extend(chunk)
    if len(chunks) > limit or len(chunks) != opened.st_size:
        raise ValueError('size')
    data = bytes(chunks)
    sys.stdout.write('CV_REMOTE_ARTIFACT_BEGIN ' + hashlib.sha256(data).hexdigest() + ' ' + str(len(data)) + '\n')
    sys.stdout.write(base64.encodebytes(data).decode('ascii'))
    sys.stdout.write('CV_REMOTE_ARTIFACT_END\n')
    sys.stdout.flush()
except Exception:
    print('CV_REMOTE_ARTIFACT_UNAVAILABLE', file=sys.stderr, flush=True)
    sys.exit(2)
finally:
    if source is not None:
        os.close(source)
    if directory is not None:
        os.close(directory)
""".trimIndent()

    fun command(profile: RemoteSshProfile, segments: List<String>): String {
        require(profile.validationError() == null) { "Invalid SSH profile." }
        require(eligible(segments)) { "That remote file is not eligible for retrieval." }
        val quote = profile::shellQuote
        val remote = listOf("python3", "-I", "-c", script, profile.remotePath).plus(segments)
            .joinToString(" ", transform = quote)
        return "timeout --kill-after=3s 90s ssh -T -p ${profile.port} " +
            "-o BatchMode=yes -o StrictHostKeyChecking=yes -o ConnectTimeout=8 -o ConnectionAttempts=1 " +
            "-o ServerAliveInterval=5 -o ServerAliveCountMax=2 -o ClearAllForwardings=yes -o ForwardAgent=no " +
            "-o PermitLocalCommand=no ${quote(profile.destination)} ${quote(remote)}"
    }

    fun parse(output: String): Result<Transfer> = runCatching {
        require(output.length <= MAX_OUTPUT_CHARS) { "Remote output exceeded the retrieval limit." }
        val lines = output.lineSequence().map { it.trimEnd('\r') }.filter { it.isNotEmpty() }.toList()
        require(lines.size >= 2 && lines.first().startsWith("$BEGIN ") && lines.last() == END) {
            "Remote response was missing or incomplete."
        }
        require(lines.count { it.startsWith("$BEGIN ") } == 1 && lines.count { it == END } == 1) {
            "Remote response had duplicate framing."
        }
        val header = lines.first().split(' ')
        require(header.size == 3 && hashPattern.matches(header[1])) { "Remote digest header is malformed." }
        val size = header[2].toIntOrNull()
        require(size != null && size in 0..MAX_BYTES) { "Remote file exceeds the 8 MiB retrieval limit." }
        val encoded = lines.subList(1, lines.size - 1).joinToString("")
        require(encoded.length <= ((MAX_BYTES + 2) / 3) * 4) { "Remote payload exceeds the retrieval limit." }
        val bytes = runCatching { Base64.getDecoder().decode(encoded) }.getOrElse {
            error("Remote payload is not valid base64.")
        }
        require(bytes.size == size) { "Remote payload size did not match its header." }
        require(digest(bytes) == header[1]) { "Remote payload digest did not match its header." }
        Transfer(header[1], size, bytes)
    }

    fun save(root: File, requestedName: String, transfer: Transfer): Result<File> = runCatching {
        require(validName(requestedName)) { "Enter a simple file name of at most 128 letters, digits, dots, underscores or hyphens." }
        require(transfer.bytes.size == transfer.size && transfer.bytes.size <= MAX_BYTES) { "Transfer is larger than the limit." }
        require(digest(transfer.bytes) == transfer.sha256) { "Transfer digest changed." }
        val base = root.canonicalFile
        val stateDir = File(base, ".clydevibe")
        require(!Files.isSymbolicLink(stateDir.toPath())) { "The project .clydevibe directory must not be a symbolic link." }
        if (stateDir.exists()) require(stateDir.isDirectory) { "The project .clydevibe path is not a directory." }
        val directory = File(stateDir, "remote-artifacts")
        require(!Files.isSymbolicLink(directory.toPath())) { "The remote-artifacts directory must not be a symbolic link." }
        if (!directory.exists()) require(directory.mkdirs() || directory.isDirectory) { "Could not create the remote-artifacts directory." }
        require(directory.isDirectory) { "The remote-artifacts path is not a directory." }
        require(directory.canonicalPath.startsWith(base.path + File.separator)) { "Artifact directory escapes the project." }
        val ignore = File(directory, ".gitignore")
        require(!Files.isSymbolicLink(ignore.toPath())) { "The remote-artifacts .gitignore must not be a symbolic link." }
        if (!ignore.exists()) require(ignore.createNewFile() || ignore.isFile) { "Could not create the artifact .gitignore." }
        require(ignore.isFile) { "The remote-artifacts .gitignore is not a regular file." }
        if (ignore.length() == 0L) ignore.writeText("*\n!.gitignore\n")
        val destination = File(directory, requestedName)
        require(!Files.isSymbolicLink(destination.toPath())) { "The destination must not be a symbolic link." }
        require(destination.createNewFile()) { "An artifact named $requestedName already exists. Choose another name." }
        try {
            FileOutputStream(destination).use { output ->
                output.write(transfer.bytes)
                output.flush()
                output.fd.sync()
            }
            val saved = destination.readBytes()
            require(saved.size == transfer.size && digest(saved) == transfer.sha256) {
                "Saved artifact digest did not match the retrieved file."
            }
        } catch (failure: Throwable) {
            destination.delete()
            throw failure
        }
        destination
    }
}
