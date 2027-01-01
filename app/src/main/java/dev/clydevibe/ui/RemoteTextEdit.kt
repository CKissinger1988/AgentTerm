package dev.clydevibe.ui

import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.Base64

/** Explicit, bounded replacement of existing regular UTF-8 source files on a trusted SSH host. */
internal object RemoteTextEdit {
    const val MAX_BYTES = RemoteReadBrowser.MAX_PREVIEW_BYTES
    private const val SUCCESS = "CV_REMOTE_EDIT_SAVED"
    private val hashPattern = Regex("[0-9a-f]{64}")

    private fun bytes(text: String): ByteArray {
        require(text.length <= MAX_BYTES && text.none {
            it.isISOControl() && it !in setOf('\n', '\r', '\t')
        }) { "Only bounded UTF-8 text files can be edited." }
        val buffer = Charsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(text))
        require(buffer.remaining() <= MAX_BYTES) { "The edit exceeds the 16,000-byte limit." }
        return ByteArray(buffer.remaining()).apply { buffer.get(this) }
    }

    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun digest(text: String): String = digest(bytes(text))

    private fun component(value: String): Boolean = value.isNotEmpty() && value.length <= 255 &&
        value !in setOf(".", "..") && value.none { it == '/' || it.isISOControl() || it == '\uFFFD' ||
            Character.getType(it) == Character.FORMAT.toInt() }

    private fun sensitive(value: String): Boolean {
        val name = value.lowercase()
        return name == ".env" || name.startsWith(".env.") || name.startsWith("id_rsa") ||
            name.startsWith("id_ed25519") || name.endsWith(".pem") || name.endsWith(".key") ||
            name.endsWith(".jks") || name.endsWith(".p12") || name == ".git" || name == ".ssh"
    }

    fun eligiblePath(segments: List<String>): Boolean =
        segments.isNotEmpty() && segments.size <= 32 && segments.all { component(it) && !sensitive(it) }

    fun editable(segments: List<String>, preview: RemoteReadBrowser.Preview): Boolean =
        !preview.truncated && eligiblePath(segments) && runCatching { bytes(preview.text) }.isSuccess

    // A directory FD and O_NOFOLLOW protect referenced child paths. A cooperative
    // flock plus immediate stat/digest revalidation detects ordinary concurrent edits.
    // This is not a security boundary against a hostile process modifying the remote filesystem.
    internal val writer = """
import fcntl, hashlib, os, stat, sys, uuid

root, expected, replacement, *parts = sys.argv[1:]
limit = 16000
directory = source = temporary = None
temp_name = None
try:
    if not parts or any(p in ('', '.', '..') or '/' in p for p in parts):
        raise ValueError('path')
    data = sys.stdin.buffer.read(limit + 1)
    if len(data) > limit or hashlib.sha256(data).hexdigest() != replacement:
        raise ValueError('replacement')
    data.decode('utf-8')
    directory = os.open(root, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
    for part in parts[:-1]:
        child = os.open(part, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW, dir_fd=directory)
        os.close(directory)
        directory = child
    name = parts[-1]
    if not stat.S_ISREG(os.stat(name, dir_fd=directory, follow_symlinks=False).st_mode):
        raise ValueError('file type')
    source = os.open(name, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK, dir_fd=directory)
    fcntl.flock(source, fcntl.LOCK_EX | fcntl.LOCK_NB)

    def identity(info):
        return (info.st_dev, info.st_ino, info.st_mode, info.st_uid, info.st_gid,
                info.st_nlink, info.st_size, info.st_mtime_ns, info.st_ctime_ns)

    def read_source():
        os.lseek(source, 0, os.SEEK_SET)
        chunks = bytearray()
        while len(chunks) <= limit:
            chunk = os.read(source, min(8192, limit + 1 - len(chunks)))
            if not chunk:
                break
            chunks.extend(chunk)
        if len(chunks) > limit:
            raise ValueError('size')
        return bytes(chunks)

    original = os.fstat(source)
    if not stat.S_ISREG(original.st_mode) or original.st_nlink != 1 or original.st_uid != os.geteuid():
        raise ValueError('file type or ownership')
    if original.st_size > limit or original.st_mode & 0o7000 or not original.st_mode & stat.S_IWUSR:
        raise ValueError('size or permissions')
    listxattr = getattr(os, 'listxattr', None)
    if listxattr is None:
        raise ValueError('extended metadata inspection unavailable on remote host')
    if listxattr(source):
        raise ValueError('extended metadata')
    if hashlib.sha256(read_source()).hexdigest() != expected:
        raise ValueError('changed')
    if identity(os.fstat(source)) != identity(original):
        raise ValueError('changed')
    temp_name = '.clydevibe-edit-' + uuid.uuid4().hex
    temporary = os.open(temp_name, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, 0o600, dir_fd=directory)
    if os.fstat(temporary).st_gid != original.st_gid:
        os.fchown(temporary, -1, original.st_gid)
    view = memoryview(data)
    while view:
        count = os.write(temporary, view)
        if count <= 0:
            raise OSError('write')
        view = view[count:]
    os.fchmod(temporary, stat.S_IMODE(original.st_mode))
    if listxattr(temporary):
        raise ValueError('inherited metadata')
    os.fsync(temporary)
    if identity(os.fstat(temporary)) != identity(os.stat(temp_name, dir_fd=directory, follow_symlinks=False)):
        raise ValueError('temporary changed')
    if hashlib.sha256(read_source()).hexdigest() != expected:
        raise ValueError('changed')
    if identity(os.fstat(source)) != identity(original) or identity(os.stat(name, dir_fd=directory, follow_symlinks=False)) != identity(original):
        raise ValueError('changed')
    os.replace(temp_name, name, src_dir_fd=directory, dst_dir_fd=directory)
    temp_name = None
    os.fsync(directory)
    print('CV_REMOTE_EDIT_SAVED ' + replacement, flush=True)
except Exception:
    # Do not print source text, remote configuration, exception arguments or command bodies.
    print('CV_REMOTE_EDIT_NOT_CONFIRMED', file=sys.stderr, flush=True)
    sys.exit(2)
finally:
    if temporary is not None:
        os.close(temporary)
    if temp_name is not None and directory is not None:
        try:
            os.unlink(temp_name, dir_fd=directory)
        except OSError:
            pass
    if source is not None:
        os.close(source)
    if directory is not None:
        os.close(directory)
""".trimIndent()

    fun command(profile: RemoteSshProfile, segments: List<String>, preview: RemoteReadBrowser.Preview, replacement: String): String {
        require(profile.validationError() == null && editable(segments, preview)) { "That file is not eligible for remote editing." }
        val expected = digest(preview.text)
        val data = bytes(replacement)
        val replacementHash = digest(data)
        require(expected != replacementHash) { "No changes to save." }
        val quote = profile::shellQuote
        val remote = listOf("python3", "-I", "-c", writer, profile.remotePath, expected, replacementHash)
            .plus(segments).joinToString(" ", transform = quote)
        // Send content over SSH stdin, not remote command-line arguments.
        val encoded = Base64.getEncoder().encodeToString(data)
        return "set -o pipefail; printf '%s' ${quote(encoded)} | base64 -d | " +
            "timeout --kill-after=2s 25s ssh -T -p ${profile.port} " +
            "-o BatchMode=yes -o StrictHostKeyChecking=yes -o ConnectTimeout=8 -o ConnectionAttempts=1 " +
            "-o ServerAliveInterval=5 -o ServerAliveCountMax=2 -o ClearAllForwardings=yes -o ForwardAgent=no " +
            "-o PermitLocalCommand=no ${quote(profile.destination)} ${quote(remote)}"
    }

    fun eligibleCreation(segments: List<String>): Boolean = eligiblePath(segments) &&
        segments.last().matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) &&
        !segments.last().endsWith(".")

    // Publish a fully written same-directory temporary file via link(), which never
    // replaces an existing destination. Any ambiguous outcome must be inspected.
    internal val creator = """
import hashlib, os, stat, sys, uuid
root, expected, *parts = sys.argv[1:]
directory = temp = None
name = None
try:
    if not root.startswith('/') or not parts or any(p in ('', '.', '..') or '/' in p for p in parts):
        raise ValueError('path')
    data = sys.stdin.buffer.read(16001)
    if len(data) > 16000 or hashlib.sha256(data).hexdigest() != expected:
        raise ValueError('data')
    data.decode('utf-8')
    directory = os.open('/', os.O_RDONLY | os.O_DIRECTORY)
    for part in root.split('/')[1:] + parts[:-1]:
        if not part:
            continue
        if part in ('.', '..'):
            raise ValueError('root')
        child = os.open(part, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW, dir_fd=directory)
        os.close(directory)
        directory = child
    candidate = '.clydevibe-create-' + uuid.uuid4().hex
    temp = os.open(candidate, os.O_RDWR | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, 0o600, dir_fd=directory)
    name = candidate
    view = memoryview(data)
    while view:
        count = os.write(temp, view)
        if count <= 0:
            raise OSError('write')
        view = view[count:]
    os.fchmod(temp, 0o600)
    os.fsync(temp)
    os.lseek(temp, 0, os.SEEK_SET)
    observed = bytearray()
    while len(observed) <= 16000:
        chunk = os.read(temp, min(8192, 16001 - len(observed)))
        if not chunk:
            break
        observed.extend(chunk)
    if hashlib.sha256(observed).hexdigest() != expected:
        raise ValueError('temporary data changed')
    source = os.fstat(temp)
    current = os.stat(name, dir_fd=directory, follow_symlinks=False)
    if not stat.S_ISREG(current.st_mode) or source.st_ino != current.st_ino or source.st_dev != current.st_dev:
        raise ValueError('temporary changed')
    os.link(name, parts[-1], src_dir_fd=directory, dst_dir_fd=directory, follow_symlinks=False)
    os.unlink(name, dir_fd=directory)
    name = None
    published = os.stat(parts[-1], dir_fd=directory, follow_symlinks=False)
    if source.st_ino != published.st_ino or source.st_dev != published.st_dev or published.st_size != len(data):
        raise ValueError('destination changed')
    os.fsync(directory)
    print('CV_REMOTE_CREATE_SAVED ' + expected, flush=True)
except Exception:
    print('CV_REMOTE_CREATE_NOT_CONFIRMED', file=sys.stderr, flush=True)
    sys.exit(2)
finally:
    if temp is not None:
        os.close(temp)
    if name is not None and directory is not None:
        try:
            os.unlink(name, dir_fd=directory)
        except OSError:
            pass
    if directory is not None:
        os.close(directory)
""".trimIndent()

    fun createCommand(profile: RemoteSshProfile, segments: List<String>, text: String): String {
        require(profile.validationError() == null && eligibleCreation(segments)) { "That path is not eligible for creation." }
        val data = bytes(text)
        val expected = digest(data)
        val quote = profile::shellQuote
        val remote = listOf("python3", "-I", "-c", creator, profile.remotePath, expected)
            .plus(segments).joinToString(" ", transform = quote)
        val encoded = Base64.getEncoder().encodeToString(data)
        return "set -o pipefail; printf '%s' ${quote(encoded)} | base64 -d | " +
            "timeout --kill-after=2s 25s ssh -T -p ${profile.port} " +
            "-o BatchMode=yes -o StrictHostKeyChecking=yes -o ConnectTimeout=8 -o ConnectionAttempts=1 " +
            "-o ServerAliveInterval=5 -o ServerAliveCountMax=2 -o ClearAllForwardings=yes -o ForwardAgent=no " +
            "-o PermitLocalCommand=no ${quote(profile.destination)} ${quote(remote)}"
    }

    fun confirmedCreation(output: String, expected: String): Boolean = hashPattern.matches(expected) &&
        output.lineSequence().map { it.trim() }.count { it == "CV_REMOTE_CREATE_SAVED $expected" } == 1

    fun confirmed(output: String, expected: String): Boolean = hashPattern.matches(expected) &&
        output.lineSequence().map { it.trim() }.count { it == "$SUCCESS $expected" } == 1
}
