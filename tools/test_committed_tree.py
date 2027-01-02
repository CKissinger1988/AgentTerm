#!/usr/bin/env python3
"""Exercise the bundled committed-tree reader against disposable repositories."""
import hashlib
import json
import pathlib
import subprocess
import tempfile
import unittest

HELPER = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/assets/scripts/clydevibe-handoff-snapshot.py"


class CommittedTreeTest(unittest.TestCase):
    def test_exact_local_objects_only(self):
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)

            def git(*args):
                return subprocess.check_output(["git", "-C", directory, *args], stderr=subprocess.DEVNULL)

            def preview(repo, head, *extra):
                return subprocess.run(["python3", "-I", str(HELPER), "--committed-tree", repo, head, *extra],
                                      cwd=directory, capture_output=True, text=True)

            git("init", "-q")
            git("config", "user.name", "Test")
            git("config", "user.email", "test@example.invalid")
            (root / "file.txt").write_text("committed\n")
            (root / "link").symlink_to("file.txt")
            (root / "large").write_text("x" * 8193)
            (root / "binary").write_bytes(b"a\0b")
            git("add", ".")
            git("commit", "-qm", "initial")
            head = git("rev-parse", "HEAD").decode().strip()
            repo = hashlib.sha256(git("rev-parse", "--show-toplevel")).hexdigest()
            (root / "file.txt").write_text("dirty\n")
            (root / "untracked").write_text("not in commit")
            before = git("status", "--porcelain=v1", "-z")
            result = preview(repo, head)
            self.assertEqual(0, result.returncode, result.stderr)
            tree = json.loads(result.stdout.removeprefix("CV_COMMITTED_TREE_1 "))
            entries = {entry["path"]: entry for entry in tree["entries"]}
            self.assertNotIn("untracked", entries)
            self.assertEqual("120000", entries["link"]["mode"])
            blob = preview(repo, head, entries["file.txt"]["oid"])
            self.assertEqual("committed\n", json.loads(blob.stdout.removeprefix("CV_COMMITTED_TREE_1 "))["text"])
            for name in ("link", "large", "binary"):
                self.assertNotEqual(0, preview(repo, head, entries[name]["oid"]).returncode)
            self.assertNotEqual(0, preview("0" * 64, head).returncode)
            self.assertNotEqual(0, preview(repo, "0" * 40).returncode)
            self.assertEqual(before, git("status", "--porcelain=v1", "-z"))
            self.assertEqual("dirty\n", (root / "file.txt").read_text())
            git("config", "remote.origin.promisor", "true")
            self.assertNotEqual(0, preview(repo, head).returncode)


if __name__ == "__main__":
    unittest.main()
