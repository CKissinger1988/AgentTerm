#!/usr/bin/env python3
"""Read-only bounded Git metadata and tracked-diff fingerprints; never output paths or diffs."""
import hashlib
import os
import re
import selectors
import subprocess
import sys
import time

GIT = "/usr/bin/git"
LIMIT = 4 * 1024 * 1024
TIMEOUT = 15
ENV = {"PATH": "/usr/bin:/bin", "HOME": os.environ.get("HOME", "/root"),
       "LC_ALL": "C", "GIT_OPTIONAL_LOCKS": "0", "GIT_TERMINAL_PROMPT": "0",
       "GIT_CONFIG_GLOBAL": "/dev/null", "GIT_CONFIG_SYSTEM": "/dev/null"}


def bounded_output(cmd, limit=LIMIT, env=ENV, cwd=None, timeout=TIMEOUT, stderr=subprocess.DEVNULL):
    proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=stderr,
                            env=env, cwd=cwd, start_new_session=True)
    try:
        deadline = time.monotonic() + timeout
        data = bytearray()
        with selectors.DefaultSelector() as sel:
            sel.register(proc.stdout, selectors.EVENT_READ)
            while True:
                left = deadline - time.monotonic()
                if left <= 0 or not sel.select(left):
                    raise ValueError("snapshot timeout")
                chunk = os.read(proc.stdout.fileno(), 65536)
                if not chunk:
                    break
                if len(data) + len(chunk) > limit:
                    raise ValueError("snapshot size limit")
                data.extend(chunk)
        if proc.wait(timeout=max(0.01, deadline - time.monotonic())) != 0:
            raise ValueError("command failed")
        return bytes(data)
    finally:
        if proc.poll() is None:
            # Kill only the helper's own, newly created process group.
            import signal
            try:
                os.killpg(proc.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
            proc.wait()
        proc.stdout.close()


def git(*args, limit=LIMIT):
    return bounded_output([GIT, "-c", "core.fsmonitor=false", "-c", "core.untrackedCache=false",
                           "-c", "core.hooksPath=/dev/null", *args], limit=limit)


def tool_versions():
    # Fixed system locations, isolated working directory and environment. Never return raw output.
    import json
    import shutil
    probes = {"git": ("git", "--version"), "node": ("node", "--version"),
              "go": ("go", "version"), "cargo": ("cargo", "--version"),
              "rustc": ("rustc", "--version"), "java": ("java", "-version")}
    env = {"PATH": "/usr/local/bin:/usr/bin:/bin", "HOME": "/nonexistent",
           "LC_ALL": "C", "GOTOOLCHAIN": "local", "RUSTUP_HOME": "/nonexistent"}
    versions = {"python": ".".join(str(x) for x in sys.version_info[:3])}
    for name, args in probes.items():
        versions[name] = None
        for directory in ("/usr/local/bin", "/usr/bin", "/bin"):
            executable = os.path.join(directory, args[0])
            if not os.path.isfile(executable) or not os.access(executable, os.X_OK):
                continue
            try:
                output = bounded_output([executable, *args[1:]], limit=4096, env=env, cwd="/", timeout=2,
                                        stderr=subprocess.STDOUT)
                match = re.search(rb"(?<![0-9A-Za-z])(?:go|v)?([0-9]{1,5}[.][0-9]{1,5}(?:[.][0-9]{1,5})?)(?![0-9A-Za-z])", output)
                if match:
                    versions[name] = match.group(1).decode("ascii")
            except (OSError, ValueError, subprocess.SubprocessError):
                pass
            break
    # Resolve names in the inherited project PATH without executing those files or returning paths.
    search_path = os.environ.get("PATH")
    presence = {name: bool(shutil.which("python3" if name == "python" else name, path=search_path)) if search_path else None
                for name in versions}
    print("CV_TOOL_VERSIONS_2", json.dumps({"versions": versions, "path": presence}, separators=(",", ":")))


def digest(data):
    return hashlib.sha256(data).hexdigest()


def snapshot():
    root = git("rev-parse", "--show-toplevel", limit=4096)
    head = git("rev-parse", "--verify", "HEAD", limit=128).strip()
    if len(head) not in (40, 64) or any(x not in b"0123456789abcdef" for x in head):
        raise ValueError("invalid HEAD")
    status_args = ("status", "--porcelain=v1", "-z", "--untracked-files=all", "--no-renames",
                   "--ignore-submodules=none")
    status = git(*status_args)
    entries = status.split(b"\0")
    if entries[-1] != b"" or any(len(x) < 4 or x[2:3] != b" " for x in entries[:-1]):
        raise ValueError("invalid status")
    changes = len(entries) - 1
    diff_args = ("diff", "--no-ext-diff", "--no-textconv", "--binary", "--ignore-submodules=none")
    tracked = git(*diff_args, "HEAD", "--")
    staged = git(*diff_args, "--cached", "HEAD", "--")
    # Reject observed concurrent status/HEAD changes while collecting.
    if (head != git("rev-parse", "--verify", "HEAD", limit=128).strip() or status != git(*status_args) or
        tracked != git(*diff_args, "HEAD", "--") or staged != git(*diff_args, "--cached", "HEAD", "--")):
        raise ValueError("changed during snapshot")
    print("CV_GIT_SNAPSHOT_1", digest(root), head.decode("ascii"), changes,
          digest(status), digest(tracked), digest(staged))


def change_budget(areas):
    if len(areas) > 5 or any(not area or len(area) > 160 or
            any(part in ("", ".", "..") for part in area.split("/")) or
            any(not (c.isascii() and (c.isalnum() or c in "/._-")) for c in area)
            for area in areas):
        raise ValueError("invalid protected area")
    root = git("rev-parse", "--show-toplevel", limit=4096).rstrip(b"\n")
    if os.fsencode(os.path.realpath(os.getcwd())) != root:
        raise ValueError("budget requires repository root")
    head = git("rev-parse", "--verify", "HEAD", limit=128).strip()
    if len(head) not in (40, 64) or any(x not in b"0123456789abcdef" for x in head):
        raise ValueError("invalid HEAD")
    status_args = ("status", "--porcelain=v1", "-z", "--untracked-files=all", "--no-renames",
                   "--ignore-submodules=none")
    diff_args = ("diff", "--numstat", "-z", "--no-renames", "--no-ext-diff",
                 "--no-textconv", "--ignore-submodules=none")
    status = git(*status_args)
    staged = git(*diff_args, "--cached", "HEAD", "--")
    unstaged = git(*diff_args, "--")
    patch_args = ("diff", "--binary", "--no-renames", "--no-ext-diff", "--no-textconv", "--ignore-submodules=none")
    staged_patch = digest(git(*patch_args, "--cached", "HEAD", "--"))
    unstaged_patch = digest(git(*patch_args, "--"))
    entries = status.split(b"\0")
    if entries[-1] != b"" or any(len(x) < 4 or x[2:3] != b" " for x in entries[:-1]):
        raise ValueError("invalid status")
    changes = {x[3:] for x in entries[:-1]}
    if len(changes) != len(entries) - 1:
        raise ValueError("duplicate paths")
    unknown = {x[3:] for x in entries[:-1] if x[:2] in
               (b"??", b"DD", b"AU", b"UD", b"UA", b"DU", b"AA", b"UU")}
    lines = 0
    measured = set()
    for data in (staged, unstaged):
        records = data.split(b"\0")
        if records[-1] != b"":
            raise ValueError("invalid numstat")
        for record in records[:-1]:
            added, removed, path = record.split(b"\t", 2)
            if not path or path not in changes:
                raise ValueError("inconsistent changed path")
            measured.add(path)
            if added == b"-" and removed == b"-":
                unknown.add(path)
            elif added.isdigit() and removed.isdigit() and len(added) <= 10 and len(removed) <= 10:
                lines += int(added) + int(removed)
            else:
                raise ValueError("invalid numstat count")
    unknown.update(changes - measured)
    protected = [area.encode("ascii") for area in areas]
    hits = sum(any(p == area or p.startswith(area + b"/") for area in protected) for p in changes)
    if (head != git("rev-parse", "--verify", "HEAD", limit=128).strip() or status != git(*status_args) or
        staged != git(*diff_args, "--cached", "HEAD", "--") or unstaged != git(*diff_args, "--") or
        staged_patch != digest(git(*patch_args, "--cached", "HEAD", "--")) or
        unstaged_patch != digest(git(*patch_args, "--"))):
        raise ValueError("changed during measurement")
    fingerprint = digest(b"\0".join([head, digest(status).encode(), digest(staged).encode(),
                                      digest(unstaged).encode(), staged_patch.encode(), unstaged_patch.encode(), *protected]))
    print("CV_CHANGE_BUDGET_1", head.decode("ascii"), len(changes), lines, len(unknown), hits, fingerprint)


if __name__ == "__main__":
    try:
        if len(sys.argv) > 1:
            if sys.argv[1:] == ["--tool-versions"]:
                tool_versions()
            elif sys.argv[1] == "--change-budget":
                change_budget(sys.argv[2:])
            else:
                raise ValueError("invalid operation")
        else:
            snapshot()
    except (OSError, ValueError, subprocess.SubprocessError):
        print("CV_CHANGE_BUDGET_UNAVAILABLE" if len(sys.argv) > 1 else "CV_GIT_SNAPSHOT_UNAVAILABLE")
        raise SystemExit(1)
