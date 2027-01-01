#!/usr/bin/env python3
"""Exercise the managed profile helper without a device."""
import pathlib
import subprocess
import sys
import tempfile
import unittest

HELPER = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/assets/scripts/clydevibe-profile-instructions.py"
BEGIN = b"<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_BEGIN -->\n"
END = b"<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_END -->\n"


class ProfileInstructionTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = pathlib.Path(self.temp.name) / "project"
        self.root.mkdir()
        self.notes = pathlib.Path(self.temp.name) / "instructions"
        self.notes.write_bytes(b"review this project")

    def launch(self, claude=False):
        return subprocess.run(
            [sys.executable, "-I", str(HELPER), str(self.notes), "1" if claude else "0"],
            cwd=self.root, capture_output=True, check=False,
        )

    def test_preserves_user_bytes_and_replaces_only_managed_block(self):
        agents = self.root / "AGENTS.md"
        agents.write_bytes(b"user before\r\n" + BEGIN + b"old\n" + END + b"user after")
        result = self.launch(claude=True)
        self.assertEqual(0, result.returncode, result.stderr)
        expected = b"user before\r\n" + BEGIN + b"review this project\n" + END + b"user after"
        self.assertEqual(expected, agents.read_bytes())
        self.assertIn(b"review this project", (self.root / "CLAUDE.md").read_bytes())
        self.assertEqual(0, self.launch(claude=True).returncode)
        self.assertEqual(expected, agents.read_bytes())
        self.notes.write_bytes(b"")
        self.assertEqual(0, self.launch().returncode)
        self.assertEqual(b"user before\r\nuser after", agents.read_bytes())
        self.assertEqual(b"", (self.root / "CLAUDE.md").read_bytes())

    def test_unmatched_marker_does_not_drop_user_text_or_modify_other_files(self):
        agents = self.root / "AGENTS.md"
        original = b"before\n" + BEGIN + b"important user text\n"
        agents.write_bytes(original)
        claude = self.root / "CLAUDE.md"
        claude.write_bytes(b"claude existing")
        self.assertNotEqual(0, self.launch(claude=True).returncode)
        self.assertEqual(original, agents.read_bytes())
        self.assertEqual(b"claude existing", claude.read_bytes())
        self.assertFalse((self.root / ".clydevibe/AGENT_INSTRUCTIONS.md").exists())

    def test_linked_metadata_directory_and_files_are_rejected(self):
        outside = pathlib.Path(self.temp.name) / "outside"
        outside.mkdir()
        secret = outside / "AGENT_INSTRUCTIONS.md"
        secret.write_bytes(b"do not overwrite")
        alias = self.root / ".clydevibe"
        alias.symlink_to(outside, target_is_directory=True)
        self.assertNotEqual(0, self.launch().returncode)
        self.assertEqual(b"do not overwrite", secret.read_bytes())
        alias.unlink()
        alias.mkdir()
        (alias / "AGENT_INSTRUCTIONS.md").symlink_to(secret)
        self.assertNotEqual(0, self.launch().returncode)
        self.assertEqual(b"do not overwrite", secret.read_bytes())
        self.assertFalse((self.root / "AGENTS.md").exists())

    def test_linked_agents_file_and_reserved_markers_are_rejected(self):
        outside = pathlib.Path(self.temp.name) / "outside"
        outside.write_bytes(b"external")
        agents = self.root / "AGENTS.md"
        agents.symlink_to(outside)
        self.assertNotEqual(0, self.launch().returncode)
        self.assertEqual(b"external", outside.read_bytes())
        agents.unlink()
        self.notes.write_bytes(BEGIN + b"bad")
        self.assertNotEqual(0, self.launch().returncode)
        self.assertFalse(agents.exists())


if __name__ == "__main__":
    unittest.main()
