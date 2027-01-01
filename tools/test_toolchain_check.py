import os
import pathlib
import subprocess
import tempfile
import unittest

SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/assets/scripts/clydevibe-tools.sh"


class ToolchainCheckTest(unittest.TestCase):
    def check(self, path, *args):
        return subprocess.run(
            ["/bin/sh", str(SCRIPT), "check", *args],
            env={**os.environ, "PATH": str(path)}, capture_output=True, text=True
        )

    def test_presence_does_not_execute_tool(self):
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            tool = root / "go"
            marker = root / "executed"
            tool.write_text(f"#!/bin/sh\n: > '{marker}'\n")
            tool.chmod(0o755)
            result = self.check(root, "go")
            self.assertEqual(result.returncode, 0)
            self.assertIn("[present] go", result.stdout)
            self.assertFalse(marker.exists())

    def test_missing_and_unknown_fail(self):
        with tempfile.TemporaryDirectory() as directory:
            result = self.check(directory, "remote")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[missing] ssh", result.stdout)
            self.assertNotEqual(self.check(directory, "unknown").returncode, 0)
            self.assertIn("[missing] lazygit", self.check(directory, "lazygit").stdout)
            all_result = self.check(directory, "all")
            self.assertNotEqual(all_result.returncode, 0)
            self.assertIn("[missing] fdfind", all_result.stdout)
            self.assertIn("[missing] rclone", all_result.stdout)
            self.assertNotIn("llama-server", all_result.stdout)
            self.assertNotEqual(self.check(directory, "go", "extra").returncode, 0)


if __name__ == "__main__":
    unittest.main()
