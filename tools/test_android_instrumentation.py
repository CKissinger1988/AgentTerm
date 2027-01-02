import hashlib
import os
import pathlib
import subprocess
import tempfile
import unittest

SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/assets/scripts/clydevibe-android.sh"


class InstrumentationTest(unittest.TestCase):
    def test_pinned_device_and_bounded_report_history(self):
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            adb = root / "adb"
            adb.write_text("""#!/bin/sh
if [ "$1" = devices ]; then
  printf 'List of devices attached\\nserial123\\tdevice\\n'
elif [ "$1" = -s ] && [ "$2" = serial123 ] && [ "$3" = shell ] &&
     [ "$4" = am ] && [ "$5" = instrument ] && [ "$6" = -w ] && [ "$7" = -r ] &&
     [ "$8" = example.test/androidx.test.Runner ]; then
  case "${RESULT:-pass}" in
    pass) printf 'secret test output\\nOK (2 tests)\\nINSTRUMENTATION_CODE: -1\\n' ;;
    fail) printf 'secret test output\\nFAILURES!!!\\nINSTRUMENTATION_CODE: -1\\n' ;;
    unknown) printf 'secret test output\\nINSTRUMENTATION_CODE: -1\\n' ;;
    timeout) exit 124 ;;
    large) head -c 1100000 /dev/zero; printf '\\nOK (2 tests)\\nINSTRUMENTATION_CODE: -1\\n' ;;
  esac
else
  exit 3
fi
""")
            adb.chmod(0o755)
            env = dict(os.environ, HOME=directory, CLYDEVIBE_ADB=str(adb), PATH=directory + os.pathsep + os.environ["PATH"])

            def run(*args, result="pass"):
                return subprocess.run(["sh", str(SCRIPT), "device", *args], cwd=root,
                                      env=dict(env, RESULT=result), capture_output=True, text=True, timeout=15)

            component = "example.test/androidx.test.Runner"
            for result, expected in (("pass", "PASSED"), ("fail", "FAILED"),
                                     ("unknown", "UNCONFIRMED"), ("timeout", "UNCONFIRMED"),
                                     ("large", "UNCONFIRMED")):
                response = run("instrument", "serial123", component, result=result)
                self.assertEqual(response.returncode == 0, result == "pass", response.stderr)
                self.assertIn("Instrumentation outcome: " + expected, response.stdout)
                self.assertNotIn("secret test output", response.stdout + response.stderr)
                report_path = next(line.split(": ", 1)[1] for line in response.stdout.splitlines()
                                   if line.startswith("Instrumentation report: "))
                report = pathlib.Path(report_path).read_bytes()
                self.assertIn(("Outcome: " + expected).encode(), report)
                self.assertIn(("Component: " + component).encode(), report)
                self.assertNotIn(b"secret test output", report)
                digest = hashlib.sha256(report).hexdigest()
                self.assertIn("Instrumentation report SHA-256: " + digest, response.stdout)

            history = run("instrument-history")
            self.assertEqual(history.returncode, 0)
            self.assertEqual(len(history.stdout.splitlines()), 5)
            self.assertNotIn("secret test output", history.stdout)
            self.assertNotEqual(run("instrument", "other", component).returncode, 0)
            self.assertNotEqual(run("instrument", "serial123", "example.test/Runner;id").returncode, 0)
            self.assertEqual(len(run("instrument-history").stdout.splitlines()), 5)
            pathlib.Path(report_path).write_text("altered report")
            self.assertEqual(len(run("instrument-history").stdout.splitlines()), 4)


if __name__ == "__main__":
    unittest.main()
