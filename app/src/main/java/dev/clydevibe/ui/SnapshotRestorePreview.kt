package dev.clydevibe.ui

/** Snapshot inspection and restore share a bounded, structural archive validation path. */
internal object SnapshotRestorePreview {
    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
    private val hashPattern = Regex("[0-9a-f]{64}")

    // Ubuntu 24.04 provides Python 3.12 and tarfile's data extraction filter.
    // The same opened regular file is hashed, scanned and (if approved) extracted.
    private val validator = """
import ctypes, hashlib, json, os, posixpath, shutil, stat, sys, tarfile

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

def rename_noreplace(source, destination):
    libc = ctypes.CDLL(None, use_errno=True)
    require(hasattr(libc, 'renameat2'), 'Atomic no-replace rename is unavailable')
    result = libc.renameat2(-100, os.fsencode(source), -100, os.fsencode(destination), 1)
    if result != 0:
        error = ctypes.get_errno()
        raise OSError(error, os.strerror(error), destination)

def show_metadata(path, expected):
    try:
        fd = os.open(path + '.json', os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
        with os.fdopen(fd, 'rb') as source:
            info = os.fstat(source.fileno())
            require(stat.S_ISREG(info.st_mode) and info.st_size <= 4096, 'Invalid metadata')
            raw = source.read(4097)
            require(len(raw) <= 4096 and len(raw) == info.st_size, 'Changed or oversized metadata')
            meta = json.loads(raw)
        require(meta.get('sha256') == expected and meta.get('version') == 1, 'Metadata mismatch')
        print('Recorded provenance (advisory, not authenticated):')
        for field in ('created', 'branch', 'commit', 'task'):
            value = meta.get(field)
            if isinstance(value, str) and value:
                print(field.capitalize() + ':', ascii(value)[:300])
    except (OSError, ValueError, TypeError, AttributeError):
        print('Recorded provenance unavailable or does not match this archive.')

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
                show_metadata(archive_path, before)
                for member in members[:100]:
                    print(ascii(member.name)[:200])
                print('Entries:', len(members))
                print('Expanded regular-file bytes:', total)
                if len(members) > 100:
                    print('Only first 100 entries shown')
                print('Clydevibe-SHA256:', before)
            else:
                # Stage beside the destination, then promote with no-replace rename.
                # A failed extraction must not leave a destination the user might open.
                target_abs = os.path.abspath(target)
                parent = os.path.dirname(target_abs)
                name = os.path.basename(target_abs)
                require(parent and name not in ('', '.', '..') and not os.path.lexists(target_abs),
                        'Restore destination unavailable')
                require(os.path.isdir(parent) and os.path.realpath(parent) == parent,
                        'Restore parent must be a real directory without linked ancestors')
                initial_parent = os.stat(parent, follow_symlinks=False)
                def check_parent():
                    current = os.stat(parent, follow_symlinks=False)
                    require(os.path.realpath(parent) == parent and
                            (current.st_dev, current.st_ino) == (initial_parent.st_dev, initial_parent.st_ino),
                            'Restore parent changed')
                staging = None
                try:
                    for attempt in range(8):
                        candidate = os.path.join(parent, '.%s.clydevibe-restore-%d-%d' % (name, os.getpid(), attempt))
                        try:
                            os.mkdir(candidate, 0o700)
                            staging = candidate
                            break
                        except FileExistsError:
                            continue
                    require(staging is not None, 'Unable to create restore staging directory')
                    regular = [m for m in members if not (m.issym() or m.islnk())]
                    links = [m for m in members if m.issym() or m.islnk()]
                    check_parent()
                    archive.extractall(path=staging, members=regular + links, filter='data')
                    require(digest(source) == before, 'Archive changed during extraction')
                    check_parent()
                    rename_noreplace(staging, target_abs)
                    staging = None
                finally:
                    if staging and os.path.lexists(staging):
                        check_parent()
                        shutil.rmtree(staging)

try:
    main()
except Exception as error:
    print('Snapshot rejected:', str(error)[:300], file=sys.stderr)
    sys.exit(2)
""".trimIndent()

    private val creator = """
import datetime, hashlib, json, os, stat, subprocess, sys, tempfile

project, archive, task = sys.argv[1:]
project, archive = os.path.abspath(project), os.path.abspath(archive)
directory = os.path.dirname(archive)
if os.path.realpath(project) != project or not os.path.isdir(project) or os.path.realpath(directory) != directory:
    raise ValueError('Snapshot project or storage path is linked or unavailable')
if os.path.commonpath([project, directory]) == project:
    raise ValueError('Snapshot storage cannot be inside the project')
os.makedirs(directory, mode=0o700, exist_ok=True)
parent = os.stat(directory, follow_symlinks=False)
def check_parent():
    current = os.stat(directory, follow_symlinks=False)
    if (os.path.realpath(directory) != directory or not stat.S_ISDIR(current.st_mode) or
            (current.st_dev, current.st_ino) != (parent.st_dev, parent.st_ino)):
        raise ValueError('Snapshot storage changed')
check_parent()
if os.path.lexists(archive) or os.path.lexists(archive + '.json'):
    raise FileExistsError('Snapshot or metadata destination already exists')
def git_value(*args):
    try:
        return subprocess.check_output(['git', '-C', project, *args],
            stderr=subprocess.DEVNULL, timeout=5).decode('utf-8', 'replace').strip()[:250]
    except (OSError, subprocess.SubprocessError):
        return ''

branch = git_value('symbolic-ref', '--quiet', '--short', 'HEAD')
commit = git_value('rev-parse', '--verify', 'HEAD')
fd, temporary = tempfile.mkstemp(prefix='.snapshot-', dir=directory)
os.close(fd)
metadata = None
try:
    check_parent()
    tar_env = dict(os.environ)
    tar_env.pop('TAR_OPTIONS', None)
    subprocess.run(['/usr/bin/tar', "--exclude=.git", "--exclude=node_modules", "--exclude=build",
        "--exclude=.gradle", "--exclude=.cxx", "--exclude=.clydevibe/snapshots",
        '-czf', temporary, '-C', project, '.'], check=True, env=tar_env)
    check_parent()
    if os.path.getsize(temporary) > 4 * 1024**3:
        raise ValueError('Archive exceeds 4 GiB')
    with open(temporary, 'rb') as source:
        digest = hashlib.file_digest(source, 'sha256').hexdigest()
    if branch != git_value('symbolic-ref', '--quiet', '--short', 'HEAD') or commit != git_value('rev-parse', '--verify', 'HEAD'):
        branch, commit = '', ''
    fd, metadata = tempfile.mkstemp(prefix='.metadata-', dir=directory)
    with os.fdopen(fd, 'w') as output:
        json.dump(dict(version=1, sha256=digest, created=datetime.datetime.now(datetime.timezone.utc).isoformat(),
                       branch=branch, commit=commit, task=task[:250]), output)
    check_parent()
    # Exclusive same-filesystem publication; never replace a pre-existing archive or sidecar.
    # An interruption between these steps can leave a valid archive without advisory metadata.
    os.link(temporary, archive, follow_symlinks=False)
    os.link(metadata, archive + '.json', follow_symlinks=False)
finally:
    for path in (temporary, metadata):
        if path and os.path.lexists(path):
            check_parent()
            os.unlink(path)
""".trimIndent()

    fun createCommand(project: String, archive: String, task: String): String =
        "timeout --kill-after=2s 300s python3 -c ${quote(creator)} ${quote(project)} ${quote(archive)} ${quote(task.take(250))}"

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
