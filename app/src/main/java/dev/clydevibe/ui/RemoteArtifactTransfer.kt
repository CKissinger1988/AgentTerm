package dev.clydevibe.ui

import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64

/** Bounded, digest-verified retrieval of one regular remote file into the local project. */
internal object RemoteArtifactTransfer {
    const val MAX_SELECTION = 5

    fun candidates(folder: List<String>, entries: List<RemoteReadBrowser.Entry>): List<List<String>> =
        entries.take(RemoteReadBrowser.MAX_ENTRIES).filterNot { it.directory }
            .map { folder + it.name.split('/') }.filter(::eligible).distinct()

    fun selection(paths: List<List<String>>, indices: List<Int>): List<List<String>>? {
        if (indices.size !in 1..MAX_SELECTION || indices.distinct().size != indices.size) return null
        val chosen = indices.sorted().map { paths.getOrNull(it)?.toList() ?: return null }
        return chosen.takeIf { it.all(::eligible) && it.distinct().size == it.size }
    }

    const val MAX_BYTES = 8 * 1024 * 1024
    const val MAX_OUTPUT_CHARS = 12_000_000
    const val DIRECTORY = ".clydevibe/remote-artifacts"
    const val MAX_PREVIEW_CHARS = 256
    const val MAX_PREVIEW_AGE_MS = 5 * 60 * 1000L
    private const val PREVIEW = "CV_REMOTE_ARTIFACT_PREVIEW"
    private const val BEGIN = "CV_REMOTE_ARTIFACT_BEGIN"
    private const val END = "CV_REMOTE_ARTIFACT_END"
    private val hashPattern = Regex("[0-9a-f]{64}")
    private const val MAX_IGNORE_BYTES = 4096
    private val namePattern = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")

    data class Preview(val sha256: String, val size: Int)

    /** Advisory local record of a reviewed retrieval. It is not authenticated build provenance. */
    data class Provenance(
        val remotePath: String,
        val projectBinding: String,
        val profileBinding: String,
        val retrievedAtMs: Long,
    )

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
directory = source = None
try:
    args = sys.argv[1:]
    mode = args.pop(0) if args and args[0] in ('--preview', '--expect') else '--legacy'
    expected = None
    if mode == '--expect':
        expected = (args.pop(0), int(args.pop(0)))
    root, *parts = args
    if not parts or len(parts) > 32 or any(p in ('', '.', '..') or '/' in p for p in parts):
        raise ValueError('path')
    if not root.startswith('/'): raise ValueError('root')
    # Linux permits traversal without directory listing permission (including Termux).
    dir_flags = getattr(os, 'O_PATH', os.O_RDONLY) | os.O_DIRECTORY | os.O_NOFOLLOW
    directory = os.open('/', dir_flags)
    for part in root.split('/'):
        if part in ('', '.'): continue
        if part == '..': raise ValueError('root')
        child = os.open(part, dir_flags, dir_fd=directory)
        os.close(directory)
        directory = child
    for part in parts[:-1]:
        child = os.open(part, dir_flags, dir_fd=directory)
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
    after = os.fstat(source)
    identity = lambda st: (st.st_dev, st.st_ino, st.st_size, st.st_mtime_ns, st.st_ctime_ns)
    current = os.stat(name, dir_fd=directory, follow_symlinks=False)
    if len(chunks) > limit or len(chunks) != opened.st_size or identity(info) != identity(opened) or identity(opened) != identity(after) or identity(after) != identity(current):
        raise ValueError('size')
    data = bytes(chunks)
    digest = hashlib.sha256(data).hexdigest()
    if expected is not None and expected != (digest, len(data)):
        raise ValueError('reviewed file changed')
    if mode == '--preview':
        sys.stdout.write('CV_REMOTE_ARTIFACT_PREVIEW ' + digest + ' ' + str(len(data)) + '\n')
    else:
        sys.stdout.write('CV_REMOTE_ARTIFACT_BEGIN ' + digest + ' ' + str(len(data)) + '\n')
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

    fun previewCommand(profile: RemoteSshProfile, segments: List<String>): String =
        commandWithArgs(profile, segments, listOf("--preview"))

    fun command(profile: RemoteSshProfile, segments: List<String>, preview: Preview? = null): String {
        require(preview == null || validPreview(preview)) { "Invalid reviewed artifact identity." }
        return commandWithArgs(profile, segments, preview?.let { listOf("--expect", it.sha256, it.size.toString()) }.orEmpty())
    }

    private fun validPreview(preview: Preview): Boolean =
        hashPattern.matches(preview.sha256) && preview.size in 0..MAX_BYTES

    fun parsePreview(output: String): Result<Preview> = runCatching {
        require(output.length <= MAX_PREVIEW_CHARS) { "Remote preview exceeded its limit." }
        val header = output.trimEnd('\r', '\n').split(' ')
        require(header.size == 3 && header[0] == PREVIEW) { "Remote preview is malformed." }
        val size = header[2].toIntOrNull() ?: error("Remote preview size is invalid.")
        Preview(header[1], size).also { require(validPreview(it)) { "Remote preview identity is invalid." } }
    }

    private fun commandWithArgs(profile: RemoteSshProfile, segments: List<String>, extra: List<String>): String {
        require(profile.validationError() == null) { "Invalid SSH profile." }
        require(eligible(segments)) { "That remote file is not eligible for retrieval." }
        val quote = profile::shellQuote
        val remote = (listOf("python3", "-I", "-c", script) + extra + profile.remotePath + segments)
            .joinToString(" ", transform = quote)
        return "timeout --kill-after=3s 90s ssh -T -p ${profile.port} " +
            "-o BatchMode=yes -o StrictHostKeyChecking=yes -o ConnectTimeout=8 -o ConnectionAttempts=1 " +
            "-o ServerAliveInterval=5 -o ServerAliveCountMax=2 -o ClearAllForwardings=yes -o ForwardAgent=no " +
            "-o PermitLocalCommand=no ${quote(profile.destination)} ${quote(remote)}"
    }

    fun parse(output: String): Result<Transfer> = runCatching {
        require(output.length <= MAX_OUTPUT_CHARS) { "Remote output exceeded the retrieval limit." }
        val lines = output.lineSequence().filter { it.isNotEmpty() }.iterator()
        require(lines.hasNext()) { "Remote response was missing or incomplete." }
        val first = lines.next()
        require(first.length <= 100 && first.startsWith("$BEGIN ")) { "Remote digest header is malformed." }
        val header = first.split(' ')
        require(header.size == 3 && hashPattern.matches(header[1])) { "Remote digest header is malformed." }
        val size = header[2].toIntOrNull()
        require(size != null && size in 0..MAX_BYTES) { "Remote file exceeds the 8 MiB retrieval limit." }
        val expectedLength = ((size + 2) / 3) * 4
        val encoded = StringBuilder(minOf(expectedLength, 65536))
        var ended = false
        while (lines.hasNext()) {
            val line = lines.next()
            require(!ended) { "Remote response contained data after its end marker." }
            if (line == END) {
                ended = true
            } else {
                require(line.length <= expectedLength - encoded.length) { "Remote payload exceeded its declared size." }
                encoded.append(line)
            }
        }
        require(ended && encoded.length == expectedLength) { "Remote response was missing or incomplete." }
        val bytes = runCatching { Base64.getDecoder().decode(encoded.toString()) }.getOrElse {
            error("Remote payload is not valid base64.")
        }
        require(bytes.size == size) { "Remote payload size did not match its header." }
        require(digest(bytes) == header[1]) { "Remote payload digest did not match its header." }
        Transfer(header[1], size, bytes)
    }

    /** The reviewed destination must remain an existing, canonical directory. Never recreate it. */
    fun projectCurrent(root: File): Boolean = runCatching {
        root.isDirectory && root.absoluteFile == root.canonicalFile
    }.getOrDefault(false)

    fun provenanceFileName(requestedName: String): String = "$requestedName.provenance.json"

    fun provenanceText(requestedName: String, transfer: Transfer, provenance: Provenance): String {
        require(validName(requestedName)) { "Enter a simple file name of at most 128 letters, digits, dots, underscores or hyphens." }
        require(hashPattern.matches(transfer.sha256) && transfer.size in 0..MAX_BYTES) { "Transfer digest changed." }
        val segments = provenance.remotePath.split('/')
        require(eligible(segments) && provenance.remotePath.length <= 1024) { "Remote artifact path is not eligible." }
        require(hashPattern.matches(provenance.projectBinding) && hashPattern.matches(provenance.profileBinding)) {
            "Artifact provenance binding is invalid."
        }
        require(provenance.retrievedAtMs > 0L) { "Artifact provenance time is invalid." }
        fun quote(value: String) = buildString {
            append('"')
            value.forEach { ch ->
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    else -> append(ch)
                }
            }
            append('"')
        }
        return "{" +
            "\"schema\":1," +
            "\"localName\":${quote(requestedName)}," +
            "\"remotePath\":${quote(provenance.remotePath)}," +
            "\"size\":${transfer.size}," +
            "\"sha256\":${quote(transfer.sha256)}," +
            "\"retrievedAtMs\":${provenance.retrievedAtMs}," +
            "\"projectBinding\":${quote(provenance.projectBinding)}," +
            "\"profileBinding\":${quote(provenance.profileBinding)}," +
            "\"advisory\":true" +
            "}\n"
    }

    /** Keep artifacts and advisory records ignored; preserve custom files without overwriting. */
    private fun protectsArtifacts(ignore: File): Boolean = runCatching {
        if (!Files.isRegularFile(ignore.toPath(), LinkOption.NOFOLLOW_LINKS) ||
            ignore.canonicalFile != ignore.absoluteFile || ignore.length() !in 1L..MAX_IGNORE_BYTES.toLong()) return@runCatching false
        val bytes = java.io.ByteArrayOutputStream()
        Files.newInputStream(ignore.toPath(), LinkOption.NOFOLLOW_LINKS).use { input ->
            val buffer = ByteArray(1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read == 0 || bytes.size() + read > MAX_IGNORE_BYTES) return@runCatching false
                bytes.write(buffer, 0, read)
            }
        }
        val rules = bytes.toString("UTF-8").lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }.toList()
        "*" in rules && rules.all { it == "*" || it == "!.gitignore" }
    }.getOrDefault(false)

    fun save(root: File, requestedName: String, transfer: Transfer, provenance: Provenance? = null): Result<File> = runCatching {
        require(validName(requestedName)) { "Enter a simple file name of at most 128 letters, digits, dots, underscores or hyphens." }
        require(transfer.bytes.size == transfer.size && transfer.bytes.size <= MAX_BYTES) { "Transfer is larger than the limit." }
        require(digest(transfer.bytes) == transfer.sha256) { "Transfer digest changed." }
        require(projectCurrent(root)) { "The reviewed local project no longer exists or was redirected." }
        val base = root.absoluteFile
        val stateDir = File(base, ".clydevibe")
        require(!Files.isSymbolicLink(stateDir.toPath())) { "The project .clydevibe directory must not be a symbolic link." }
        if (stateDir.exists()) require(stateDir.isDirectory) { "The project .clydevibe path is not a directory." }
        val directory = File(stateDir, "remote-artifacts")
        require(!Files.isSymbolicLink(directory.toPath())) { "The remote-artifacts directory must not be a symbolic link." }
        // Create only direct children: mkdirs() could silently recreate a deleted project.
        if (!stateDir.exists()) require(stateDir.mkdir() || stateDir.isDirectory) { "Could not create the project state directory." }
        require(projectCurrent(base) && !Files.isSymbolicLink(stateDir.toPath())) { "The reviewed project changed." }
        if (!directory.exists()) require(directory.mkdir() || directory.isDirectory) { "Could not create the remote-artifacts directory." }
        require(directory.isDirectory) { "The remote-artifacts path is not a directory." }
        require(directory.canonicalPath.startsWith(base.path + File.separator)) { "Artifact directory escapes the project." }
        val ignore = File(directory, ".gitignore")
        require(!Files.isSymbolicLink(ignore.toPath())) { "The remote-artifacts .gitignore must not be a symbolic link." }
        if (!ignore.exists()) {
            Files.write(ignore.toPath(), "*\n!.gitignore\n".toByteArray(Charsets.UTF_8),
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)
        }
        require(protectsArtifacts(ignore)) {
            "The remote-artifacts .gitignore must ignore all retrieved files. Review its rules; the file was not changed."
        }
        val destination = File(directory, requestedName)
        val path = destination.toPath()
        val provenancePath = provenance?.let {
            val file = File(directory, provenanceFileName(requestedName))
            require(!file.exists() && !Files.isSymbolicLink(file.toPath())) {
                "An artifact provenance record already exists for that name."
            }
            provenanceText(requestedName, transfer, it)
            file
        }
        // Create and write using the same file descriptor; never reopen an existing destination for writing.
        var identity: Any? = null
        try {
            FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE,
                StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { channel ->
                identity = Files.readAttributes(path, BasicFileAttributes::class.java,
                    LinkOption.NOFOLLOW_LINKS).fileKey()
                val data = ByteBuffer.wrap(transfer.bytes)
                while (data.hasRemaining()) channel.write(data)
                channel.force(true)
                require(channel.size() == transfer.size.toLong()) { "Saved artifact size did not match." }
                channel.position(0)
                val saved = ByteBuffer.allocate(transfer.size)
                while (saved.hasRemaining() && channel.read(saved) >= 0) { /* bounded by declared size */ }
                require(!saved.hasRemaining() && digest(saved.array()) == transfer.sha256) {
                    "Saved artifact digest did not match the retrieved file."
                }
                require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) &&
                    destination.canonicalFile == destination.absoluteFile &&
                    (identity == null || identity == Files.readAttributes(path, BasicFileAttributes::class.java,
                        LinkOption.NOFOLLOW_LINKS).fileKey())) { "Artifact path changed while saving." }
            }
        } catch (failure: Throwable) {
            // A failed CREATE_NEW has no identity: never delete an existing destination.
            if (identity != null) runCatching {
                val current = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                if (current.isRegularFile && current.fileKey() == identity) Files.deleteIfExists(path)
            }
            throw failure
        }
        if (provenance != null && provenancePath != null) {
            val recordPath = provenancePath.toPath()
            var recordIdentity: Any? = null
            try {
                val text = provenanceText(requestedName, transfer, provenance)
                val bytes = text.toByteArray(Charsets.UTF_8)
                FileChannel.open(recordPath, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE,
                    StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { channel ->
                    recordIdentity = Files.readAttributes(recordPath, BasicFileAttributes::class.java,
                        LinkOption.NOFOLLOW_LINKS).fileKey()
                    val data = ByteBuffer.wrap(bytes)
                    while (data.hasRemaining()) channel.write(data)
                    channel.force(true)
                    require(channel.size() == bytes.size.toLong()) { "Artifact provenance record did not match." }
                    channel.position(0)
                    val saved = ByteBuffer.allocate(bytes.size)
                    while (saved.hasRemaining() && channel.read(saved) >= 0) { /* bounded by declared size */ }
                    require(!saved.hasRemaining() && saved.array().contentEquals(bytes)) {
                        "Artifact provenance record did not match."
                    }
                    require(Files.isRegularFile(recordPath, LinkOption.NOFOLLOW_LINKS) &&
                        provenancePath.canonicalFile == provenancePath.absoluteFile &&
                        (recordIdentity == null || recordIdentity == Files.readAttributes(recordPath,
                            BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS).fileKey())) {
                        "Artifact provenance path changed while saving."
                    }
                }
            } catch (failure: Throwable) {
                if (recordIdentity != null) runCatching {
                    val current = Files.readAttributes(recordPath, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                    if (current.isRegularFile && current.fileKey() == recordIdentity) Files.deleteIfExists(recordPath)
                }
                if (identity != null) runCatching {
                    val current = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                    if (current.isRegularFile && current.fileKey() == identity) Files.deleteIfExists(path)
                }
                throw failure
            }
        }
        destination
    }
}
