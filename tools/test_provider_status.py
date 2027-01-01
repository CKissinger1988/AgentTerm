#!/usr/bin/env python3
"""Local package/ELF inventory fixtures. No provider CLI is executed."""
import importlib.util
import pathlib
import sys
import tempfile
import unittest

sys.dont_write_bytecode = True
HELPER = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/assets/scripts/clydevibe-provider-status.py"
spec = importlib.util.spec_from_file_location("status_helper", HELPER)
status = importlib.util.module_from_spec(spec)
spec.loader.exec_module(status)


class ProviderStatusTests(unittest.TestCase):
    def test_exact_package_version_and_script_launcher(self):
        with tempfile.TemporaryDirectory() as root:
            folder = pathlib.Path(root) / "package"
            folder.mkdir()
            package = folder / "package.json"
            package.write_text('{"name":"@openai/codex","version":"1.2.3"}')
            cli = folder / "cli"
            cli.write_text("#!/bin/sh\nexit 99\n")
            self.assertEqual("1.2.3", status.package_version(cli, "@openai/codex"))
            self.assertEqual("-", status.package_version(cli, "freebuff"))
            self.assertEqual("launcher", status.architecture(cli, "aarch64"))
            package.write_text('{"name":"@openai/codex","version":"secret token"}')
            self.assertEqual("-", status.package_version(cli, "@openai/codex"))

    def test_elf_architecture_and_non_regular_refusal(self):
        with tempfile.TemporaryDirectory() as root:
            file = pathlib.Path(root) / "cli"
            header = bytearray(20)
            header[:6] = b"\x7fELF\x02\x01"
            header[18:20] = (183).to_bytes(2, "little")
            file.write_bytes(header)
            self.assertEqual("matching-elf", status.architecture(file, "aarch64"))
            self.assertEqual("mismatch", status.architecture(file, "x86_64"))
            self.assertEqual("unknown", status.architecture(root, "aarch64"))


if __name__ == "__main__":
    unittest.main()
