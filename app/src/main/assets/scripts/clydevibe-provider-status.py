#!/usr/bin/env python3
"""Local inventory only: never execute a provider, read auth files, or contact a service."""
import json
import os
import pathlib
import platform
import re
import shutil
import stat

PACKAGES = {"opencode": None, "codex": "@openai/codex", "claude": "@anthropic-ai/claude-code",
            "grok": "@xai-official/grok", "freebuff": "freebuff"}
VERSION = re.compile(r"[0-9]+\.[0-9]+\.[0-9]+(?:[-+][0-9A-Za-z.-]+)*")
LIMIT = 1024 * 1024


def package_version(command, expected):
    if expected is None:
        return "-"
    try:
        parents = pathlib.Path(command).resolve(strict=True).parents
        for parent in list(parents)[:6]:
            path = parent / "package.json"
            try:
                fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
                with os.fdopen(fd, "rb") as source:
                    info = os.fstat(source.fileno())
                    if not stat.S_ISREG(info.st_mode) or info.st_size > LIMIT:
                        continue
                    data = source.read(LIMIT + 1)
                if len(data) > LIMIT:
                    continue
                package = json.loads(data)
                if not isinstance(package, dict) or package.get("name") != expected:
                    continue
                version = package.get("version")
                if isinstance(version, str) and len(version) <= 80 and VERSION.fullmatch(version):
                    return version
            except (OSError, ValueError, UnicodeError):
                continue
    except (OSError, RuntimeError):
        pass
    return "-"


def architecture(command, machine):
    try:
        resolved = pathlib.Path(command).resolve(strict=True)
        fd = os.open(resolved, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
        with os.fdopen(fd, "rb") as source:
            if not stat.S_ISREG(os.fstat(source.fileno()).st_mode):
                return "unknown"
            header = source.read(20)
        if header.startswith(b"#!"):
            return "launcher"
        if len(header) != 20 or not header.startswith(b"\x7fELF"):
            return "unknown"
        native = {"aarch64": 183, "x86_64": 62}.get(machine)
        if native is None:
            return "unknown"
        if header[4:6] != b"\x02\x01":
            return "mismatch"
        return "matching-elf" if int.from_bytes(header[18:20], "little") == native else "mismatch"
    except (OSError, RuntimeError):
        return "unknown"


def inventory():
    machine = platform.machine()
    if machine not in ("aarch64", "x86_64"):
        machine = "unknown"
    print("CV_PROVIDER_STATUS_1", machine)
    for cli, package in PACKAGES.items():
        command = shutil.which(cli)
        if command is None:
            print(cli, "missing", "-", "unknown")
        else:
            print(cli, "found", package_version(command, package), architecture(command, machine))


if __name__ == "__main__":
    inventory()
