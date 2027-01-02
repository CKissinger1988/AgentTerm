#!/usr/bin/env python3
"""Host fixture for the exact bundled read-only change-budget helper."""
import pathlib
import subprocess
import tempfile
import unittest

HELPER = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/assets/scripts/clydevibe-handoff-snapshot.py"

class ChangeBudgetTest(unittest.TestCase):
    def test_git_counts_staged_unstaged_untracked_and_protected(self):
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            def git(*args):
                return subprocess.check_output(["git", "-C", directory, *args], stderr=subprocess.DEVNULL)
            git("init", "-q")
            git("config", "user.name", "Test")
            git("config", "user.email", "test@example.invalid")
            (root / "src").mkdir()
            (root / "src/a").write_text("one\n")
            git("add", ".")
            git("commit", "-qm", "base")
            (root / "src/a").write_text("one\ntwo\n")
            git("add", "src/a")
            (root / "src/a").write_text("one\ntwo\nthree\n")
            (root / "untracked").write_text("unknown lines")
            before = git("status", "--porcelain=v1", "-z")
            args = ["python3", "-I", str(HELPER), "--change-budget", "src"]
            measured = subprocess.check_output(args, cwd=directory).decode().strip().split()
            self.assertEqual(measured[0], "CV_CHANGE_BUDGET_1")
            self.assertEqual(measured[2:6], ["2", "2", "1", "1"])
            self.assertEqual(before, git("status", "--porcelain=v1", "-z"))
            self.assertEqual(measured, subprocess.check_output(args, cwd=directory).decode().strip().split())
            # Same path and line counts, different tracked contents must invalidate approval.
            (root / "src/a").write_text("one\ntwo\nother\n")
            updated = subprocess.check_output(args, cwd=directory).decode().strip().split()
            self.assertEqual(measured[:6], updated[:6])
            self.assertNotEqual(measured[6], updated[6])
            self.assertNotEqual(0, subprocess.run(args, cwd=root / "src", capture_output=True).returncode)
            self.assertNotEqual(0, subprocess.run(args + ["../escape"], cwd=directory, capture_output=True).returncode)

if __name__ == "__main__":
    unittest.main()
