#!/usr/bin/env python3
"""Exercise the external-session Git sampler against local disposable repositories."""
import hashlib
import pathlib
import subprocess
import tempfile
import unittest

HELPER = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/assets/scripts/clydevibe-handoff-snapshot.py"


class AgentChangeBudgetTest(unittest.TestCase):
    def test_nested_directory_binding_and_no_mutation(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp).resolve()
            def git(*args):
                return subprocess.check_output(["git", "-C", tmp, *args], stderr=subprocess.DEVNULL)
            git("init", "-q")
            git("config", "user.name", "Test")
            git("config", "user.email", "test@example.invalid")
            (root / "src").mkdir()
            (root / "src/a").write_text("one\n")
            git("add", ".")
            git("commit", "-qm", "base")
            (root / "src/a").write_text("one\ntwo\n")
            (root / "other").write_text("untracked")
            before = git("status", "--porcelain=v1", "-z")
            command = ["python3", "-I", str(HELPER), "--agent-change-budget", "src"]
            def sample():
                return subprocess.check_output(command, cwd=root / "src").decode().split()
            fields = sample()
            self.assertEqual(fields[0], "CV_AGENT_BUDGET_1")
            expected = hashlib.sha256(git("rev-parse", "--show-toplevel")).hexdigest()
            self.assertEqual(fields[1], expected)
            self.assertEqual(fields[3:7], ["2", "1", "1", "1"])
            self.assertEqual(fields, sample())
            self.assertEqual(before, git("status", "--porcelain=v1", "-z"))
            (root / "src/a").write_text("one\nthree\n")
            changed = sample()
            self.assertEqual(fields[:7], changed[:7])
            self.assertNotEqual(fields[7], changed[7])
            # Configured filters are refused before status or diff can execute them.
            marker = root / "filter-ran"
            git("config", "filter.test.clean", "touch " + str(marker))
            (root / ".gitattributes").write_text("* filter=test\n")
            self.assertNotEqual(subprocess.run(command, cwd=root / "src", capture_output=True).returncode, 0)
            self.assertFalse(marker.exists())
            git("config", "--unset", "filter.test.clean")
            git("config", "remote.origin.promisor", "true")
            self.assertNotEqual(subprocess.run(command, cwd=root / "src", capture_output=True).returncode, 0)


if __name__ == "__main__":
    unittest.main()
