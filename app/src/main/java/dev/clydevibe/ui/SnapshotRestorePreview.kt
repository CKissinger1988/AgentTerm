package dev.clydevibe.ui

/** Snapshot inspection and restore share a bounded, structural archive validation path. */
internal object SnapshotRestorePreview {
    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
    private val hashPattern = Regex("[0-9a-f]{64}")

    // Ubuntu 24.04 provides Python 3.12 and tarfile's data extraction filter.
    // The same opened regular file is hashed, scanned and (if approved) extracted.
    private val validator = """
import hashlib, os, posixpath, stat, sys, tarfile

MAX_ENTRIES = 100000
MAX_BYTES = 4 * 1024**3

def require(condition, message):
    if not condition:
        raise ValueError(message)

def digest(source):
    result = hashlib.sha256()
    offset = 0
    while True:
        chunk = os.pread(source.fileno(), 1024 * 1024, offset)
        if not chunk:
            break
        offset += len(chunk)
        require(offset <= MAX_BYTES, 'Archive exceeds 4 GiB')
        result.update(chunk)
    return result.hexdigest()

def normalized(name):
    require(not name.startswith('/') and len(name) <= 1024 and
            not any(ord(c) < 32 or ord(c) == 127 for c in name),
            'Invalid absolute, oversized or control-character archive path')
    pieces = [part for part in name.split('/') if part not in ('', '.')]
    require(len(pieces) <= 64 and '..' not in pieces, 'Invalid archive path traversal or depth')
    return '/'.join(pieces)

def ancestors(path):
    parts = path.split('/')
    return ('/'.join(parts[:i]) for i in range(1, len(parts)))

def inspect(archive):
    entries = {}
    members = []
    total = 0
    for member in archive:
        require(len(members) < MAX_ENTRIES, 'Archive entry limit exceeded')
        path = normalized(member.name)
        require(path not in entries, 'Duplicate archive path')
        require(path or member.isdir(), 'Archive root must be a directory')
        require(member.isdir() or member.isreg() or member.issym() or member.islnk(),
                'Special archive entries are not supported')
        require(member.size >= 0 and (member.isreg() or member.size == 0),
                'Invalid member size')
        total += member.size
        require(total <= MAX_BYTES, 'Expanded archive exceeds 4 GiB')
        entries[path] = member
        members.append(member)
    for path, member in entries.items():
        require(all(parent not in entries or entries[parent].isdir() for parent in ancestors(path)),
                'Archive member has a non-directory ancestor')
        if member.issym() or member.islnk():
            require(bool(member.linkname), 'Empty archive link target')
            link = normalized(member.linkname)
            if member.issym():
                link = posixpath.join(posixpath.dirname(path), link).rstrip('/')
            # Only straightforward internal links; never follow chains or traversal.
            require(link != path and all(parent not in entries or entries[parent].isdir()
                    for parent in ancestors(link)), 'Archive link targets a non-directory ancestor')
            require(link in entries and (entries[link].isreg() or
                    (member.issym() and entries[link].isdir())), 'Archive link target is not a regular internal member')
    return members, total

def main():
    mode, archive_path, *args = sys.argv[1:]
    require(mode in ('preview', 'restore'), 'Invalid operation')
    require(hasattr(tarfile, 'data_filter'), 'Python tarfile data filter unavailable; update Ubuntu toolchain')
    fd = os.open(archive_path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    with os.fdopen(fd, 'rb') as source:
        info = os.fstat(source.fileno())
        require(stat.S_ISREG(info.st_mode) and info.st_size <= MAX_BYTES, 'Invalid or oversized archive')
        before = digest(source)
        if mode == 'restore':
            target, expected = args
            require(before == expected, 'Archive changed since review')
        with tarfile.open(fileobj=source, mode='r:gz') as archive:
            members, total = inspect(archive)
            require(digest(source) == before, 'Archive changed during inspection')
            if mode == 'preview':
                for member in members[:100]:
                    print(ascii(member.name)[:200])
                print('Entries:', len(members))
                print('Expanded regular-file bytes:', total)
                if len(members) > 100:
                    print('Only first 100 entries shown')
                print('Clydevibe-SHA256:', before)
            else:
                # Extract validated regular entries before internal links; never write through a link.
                os.mkdir(target, 0o700)
                regular = [m for m in members if not (m.issym() or m.islnk())]
                links = [m for m in members if m.issym() or m.islnk()]
                archive.extractall(path=target, members=regular + links, filter='data')
                require(digest(source) == before, 'Archive changed during extraction; do not open partial copy')

try:
    main()
except Exception as error:
    print('Snapshot rejected:', str(error)[:300], file=sys.stderr)
    sys.exit(2)
""".trimIndent()

    fun previewCommand(archive: String): String =
        "timeout --kill-after=2s 180s python3 -c ${quote(validator)} preview ${quote(archive)}"

    fun reviewedHash(output: String): String? =
        output.lineSequence().filter { it.isNotBlank() }.lastOrNull()
            ?.takeIf { it.startsWith("Clydevibe-SHA256: ") }
            ?.removePrefix("Clydevibe-SHA256: ")?.takeIf(hashPattern::matches)

    fun restoreCommand(archive: String, target: String, reviewedHash: String): String {
        require(hashPattern.matches(reviewedHash))
        return "timeout --kill-after=2s 300s python3 -c ${quote(validator)} restore " +
            "${quote(archive)} ${quote(target)} ${quote(reviewedHash)}"
    }
}
