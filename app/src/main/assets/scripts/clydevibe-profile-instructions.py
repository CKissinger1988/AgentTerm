#!/usr/bin/env python3
"""Replace only complete ClydeVibe instruction blocks; never follow project symlinks."""
import fcntl
import os
import secrets
import stat
import sys

LIMIT = 1024 * 1024
FLAGS = os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK
AGENT = (b"<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_BEGIN -->",
         b"<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_END -->")
CLAUDE = (b"<!-- CLYDEVIBE_CLAUDE_INSTRUCTIONS_BEGIN -->",
          b"<!-- CLYDEVIBE_CLAUDE_INSTRUCTIONS_END -->")


def bounded_read(name, directory=None, missing=False):
    try:
        fd = os.open(name, FLAGS, dir_fd=directory)
    except FileNotFoundError:
        if missing:
            return b"", None
        raise
    with os.fdopen(fd, "rb") as stream:
        info = os.fstat(stream.fileno())
        if not stat.S_ISREG(info.st_mode) or info.st_size > LIMIT:
            raise ValueError("not a bounded regular file")
        data = stream.read(LIMIT + 1)
        if len(data) > LIMIT:
            raise ValueError("file too large")
        return data, info


def replace_block(original, notes, markers):
    begin, end = markers
    lines = original.splitlines(keepends=True)
    start = [i for i, line in enumerate(lines) if line.rstrip(b"\r\n") == begin]
    finish = [i for i, line in enumerate(lines) if line.rstrip(b"\r\n") == end]
    if start or finish:
        if len(start) != 1 or len(finish) != 1 or start[0] >= finish[0]:
            raise ValueError("malformed managed instruction markers")
        before = b"".join(lines[:start[0]])
        after = b"".join(lines[finish[0] + 1:])
    else:
        before, after = original, b""
    if not notes.strip():
        return before + after
    separator = b"" if not before or before.endswith(b"\n") else b"\n"
    block = begin + b"\n" + notes
    if not block.endswith(b"\n"):
        block += b"\n"
    return before + separator + block + end + b"\n" + after


def identity(info):
    if info is None:
        return None
    return (info.st_dev, info.st_ino, info.st_mode, info.st_size,
            info.st_mtime_ns, info.st_ctime_ns)


def recheck(directory, name, expected):
    try:
        actual = os.stat(name, dir_fd=directory, follow_symlinks=False)
    except FileNotFoundError:
        actual = None
    if identity(actual) != identity(expected):
        raise ValueError("instruction file changed during preparation")


def apply(notes_path, claude):
    notes, _ = bounded_read(notes_path)
    notes.decode("utf-8", errors="strict")
    if any(marker in notes.splitlines() for marker in AGENT + CLAUDE):
        raise ValueError("instructions contain reserved markers")
    root = os.open(".", os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
    hidden = lock = None
    staged = []
    try:
        try:
            os.mkdir(".clydevibe", 0o700, dir_fd=root)
        except FileExistsError:
            pass
        hidden = os.open(".clydevibe", os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW, dir_fd=root)
        lock = os.open(".profile-instructions.lock", os.O_CREAT | os.O_RDWR | os.O_NOFOLLOW | os.O_NONBLOCK,
                       0o600, dir_fd=hidden)
        if not stat.S_ISREG(os.fstat(lock).st_mode):
            raise ValueError("invalid profile lock")
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)

        # Validate every managed file before writing any of them.
        jobs = []
        for filename, markers, block_notes in (
            ("AGENTS.md", AGENT, notes),
            ("CLAUDE.md", CLAUDE, notes if claude else b""),
        ):
            data, info = bounded_read(filename, root, missing=True)
            updated = replace_block(data, block_notes, markers)
            if updated != data or (info is None and updated):
                jobs.append((root, filename, info, updated, 0o644))
        data, info = bounded_read("AGENT_INSTRUCTIONS.md", hidden, missing=True)
        if data != notes or info is None:
            jobs.append((hidden, "AGENT_INSTRUCTIONS.md", info, notes, 0o600))

        for directory, filename, info, updated, default_mode in jobs:
            if len(updated) > LIMIT:
                raise ValueError("updated instruction file too large")
            temp = ".profile-instructions-" + secrets.token_hex(16)
            fd = os.open(temp, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW,
                         0o600, dir_fd=directory)
            staged.append((directory, temp, filename, info))
            with os.fdopen(fd, "wb") as stream:
                stream.write(updated)
                stream.flush()
                os.fchmod(stream.fileno(), stat.S_IMODE(info.st_mode) & 0o777 if info else default_mode)
                os.fsync(stream.fileno())

        # Check all original identities before promoting any file.
        for directory, _, filename, info in staged:
            recheck(directory, filename, info)
        for directory, temp, filename, info in staged:
            recheck(directory, filename, info)
            os.replace(temp, filename, src_dir_fd=directory, dst_dir_fd=directory)
    finally:
        for directory, temp, _, _ in staged:
            try:
                os.unlink(temp, dir_fd=directory)
            except FileNotFoundError:
                pass
        if lock is not None:
            os.close(lock)
        if hidden is not None:
            os.close(hidden)
        os.close(root)


if __name__ == "__main__":
    try:
        if len(sys.argv) != 3 or sys.argv[2] not in ("0", "1"):
            raise ValueError("invalid arguments")
        apply(sys.argv[1], sys.argv[2] == "1")
    except (OSError, ValueError):
        print("Profile instructions could not be prepared safely. Check linked, changed, oversized or malformed instruction files.", file=sys.stderr)
        sys.exit(1)
