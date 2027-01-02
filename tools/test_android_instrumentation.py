import os
import pathlib
import subprocess
import tempfile
import unittest

SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/assets/scripts/clydevibe-android.sh"


class InstrumentationTest(unittest.TestCase):
    def test_pinned_device_and_result_validation(self):
        with tempfile.TemporaryDirectory() as directory:
            adb = pathlib.Path(directory) / "adb"
            adb.write_text("""#!/bin/sh
if [ "$1" = devices ]; then
  printf 'List of devices attached\\nserial123\\tdevice\\n'
elif [ "$1" = -s ] && [ "$2" = serial123 ]; then
  if [ "${RESULT:-pass}" = pass ]; then
    printf 'OK (2 tests)\\nINSTRUMENTATION_CODE: -1\\n'
  else
    printf 'FAILURES!!!\\nINSTRUMENTATION_CODE: -1\\n'
  fi
else
  exit 3
fi
""")
            adb.chmod(0o755)
            env = dict(os.environ, HOME=directory, PATH=directory + os.pathsep + os.environ["PATH"])
            def run(serial, component, result="pass"):
                return subprocess.run(["sh", str(SCRIPT), "device", "instrument", serial, component],
                                      env=dict(env, RESULT=result), capture_output=True, timeout=15)
            self.assertEqual(run("serial123", "example.test/androidx.test.Runner").returncode, 0)
            self.assertNotEqual(run("serial123", "example.test/androidx.test.Runner", "fail").returncode, 0)
            self.assertNotEqual(run("other", "example.test/androidx.test.Runner").returncode, 0)
            self.assertNotEqual(run("serial123", "example.test/Runner;id").returncode, 0)


if __name__ == "__main__":
    unittest.main()
