#!/bin/sh
# Host-runnable checks for ClydeVibe's Linux shell helpers.
set -eu
root="$(cd "$(dirname "$0")/.." && pwd)"
scripts="$root/app/src/main/assets/scripts"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

check() {
  if "$@"; then return 0; fi
  echo "FAILED: $*" >&2
  exit 1
}

# ---- clydevibe-profile -------------------------------------------------------
mkdir -p "$tmp/home" "$tmp/bin" "$tmp/project"
export HOME="$tmp/home"
export CLYDEVIBE_PROFILE_HOME="$HOME/.local/share/clydevibe/profiles"
export FAKE_TOOLS_LOG="$tmp/tools.log"
cat > "$tmp/bin/clydevibe-tools" <<'EOF'
#!/bin/sh
printf '%s\n' "$*" >> "$FAKE_TOOLS_LOG"
EOF
chmod +x "$tmp/bin/clydevibe-tools"
cp "$scripts/clydevibe-profile.sh" "$tmp/bin/clydevibe-profile"
cp "$scripts/clydevibe-test.sh" "$tmp/bin/clydevibe-test"
cp "$scripts/clydevibe-android.sh" "$tmp/bin/clydevibe-android"
chmod +x "$tmp/bin/clydevibe-profile" "$tmp/bin/clydevibe-test" "$tmp/bin/clydevibe-android"
export PATH="$tmp/bin:$PATH"
cd "$tmp/project"

check clydevibe-profile help >/dev/null
check sh -n "$scripts/clydevibe-profile.sh"
check sh -n "$scripts/clydevibe-test.sh"
check sh -n "$scripts/clydevibe-android.sh"
grep -F 'Android app (Kotlin)' "$root/app/src/main/java/dev/clydevibe/MainActivity.kt" >/dev/null
grep -F 'applicationId = "$androidApplicationId"' "$root/app/src/main/java/dev/clydevibe/MainActivity.kt" >/dev/null
grep -F 'org.jetbrains.kotlin.plugin.compose' "$root/app/src/main/java/dev/clydevibe/MainActivity.kt" >/dev/null
grep -F 'androidx.compose.material3:material3' "$root/app/src/main/java/dev/clydevibe/MainActivity.kt" >/dev/null
grep -F 'ComponentActivity' "$root/app/src/main/java/dev/clydevibe/MainActivity.kt" >/dev/null
grep -F 'clydevibe-android remote-build' "$scripts/clydevibe-android.sh" >/dev/null
grep -F 'HeyClydeWakeService' "$root/app/src/main/java/dev/clydevibe/MainActivity.kt" >/dev/null
grep -F 'android:foregroundServiceType="microphone"' "$root/app/src/main/AndroidManifest.xml" >/dev/null
grep -F 'android.permission.RECORD_AUDIO' "$root/app/src/main/AndroidManifest.xml" >/dev/null
grep -F 'beginObdSession' "$root/app/src/main/java/dev/clydevibe/external/ExternalDeviceManager.kt" >/dev/null
grep -F 'OBD / OBD-II WORKBENCH' "$root/app/src/main/java/dev/clydevibe/obd/ObdWorkbenchActivity.kt" >/dev/null
grep -F 'Mode 04' "$root/app/src/main/java/dev/clydevibe/obd/ObdWorkbenchActivity.kt" >/dev/null
grep -F 'decodeVin' "$root/app/src/main/java/dev/clydevibe/obd/ObdProtocol.kt" >/dev/null
grep -F 'decodeReadiness' "$root/app/src/main/java/dev/clydevibe/obd/ObdProtocol.kt" >/dev/null
grep -F 'exportDataLog' "$root/app/src/main/java/dev/clydevibe/obd/ObdWorkbenchActivity.kt" >/dev/null
grep -F 'READ_PENDING_CODES' "$root/app/src/main/java/dev/clydevibe/voice/VoiceCommandRouter.kt" >/dev/null
grep -F 'CalibrationFileAnalyzer' "$root/app/src/main/java/dev/clydevibe/obd/CalibrationFileAnalyzer.kt" >/dev/null
grep -F 'CalibrationWorkbenchActivity' "$root/app/src/main/AndroidManifest.xml" >/dev/null
grep -F 'Files.move' "$root/app/src/main/java/dev/clydevibe/obd/CalibrationWorkbenchActivity.kt" >/dev/null

clydevibe-profile list | grep -F 'No saved profiles' >/dev/null
clydevibe-profile show | grep -F 'No profile selected' >/dev/null
if clydevibe-profile save '../escape' core 2>/dev/null; then echo "accepted bad name" >&2; exit 1; fi
if clydevibe-profile save 'valid' 'core,unknown-pack' 2>/dev/null; then echo "accepted bad tool" >&2; exit 1; fi
if clydevibe-profile apply 'missing' 2>/dev/null; then echo "accepted missing profile" >&2; exit 1; fi
if clydevibe-profile delete 'missing' 2>/dev/null; then echo "accepted missing delete" >&2; exit 1; fi

clydevibe-profile save mobile-web 'web,native' >/dev/null
check test -f "$CLYDEVIBE_PROFILE_HOME/mobile-web"
check test -f "$tmp/project/.clydevibe/profile"
check grep -Fx 'NAME=mobile-web' "$CLYDEVIBE_PROFILE_HOME/mobile-web" >/dev/null
check grep -Fx 'TOOLS=web,native' "$CLYDEVIBE_PROFILE_HOME/mobile-web" >/dev/null
check grep -Fx 'mobile-web' "$tmp/project/.clydevibe/profile" >/dev/null
clydevibe-profile show | grep -F 'Project profile: mobile-web' >/dev/null
clydevibe-profile list | grep -F '*mobile-web' >/dev/null

clydevibe-profile apply mobile-web >/dev/null
check grep -Fx 'install web' "$FAKE_TOOLS_LOG" >/dev/null
check grep -Fx 'install native' "$FAKE_TOOLS_LOG" >/dev/null

clydevibe-profile delete mobile-web >/dev/null
check test ! -f "$CLYDEVIBE_PROFILE_HOME/mobile-web"
check grep -Fx 'mobile-web' "$tmp/project/.clydevibe/profile" >/dev/null
clydevibe-profile show | grep -F 'Saved template not found: mobile-web' >/dev/null

clydevibe-profile save backup 'core,cloud' >/dev/null
check grep -Fx 'TOOLS=core,cloud' "$CLYDEVIBE_PROFILE_HOME/backup" >/dev/null
clydevibe-profile list | grep -F '*backup' >/dev/null

# Profile files must never contain credentials or environment secrets.
CLYDEVIBE_FAKE_SECRET='sk-should-never-be-saved' clydevibe-profile save safe core >/dev/null
if grep -R -F 'sk-should-never-be-saved' "$CLYDEVIBE_PROFILE_HOME" >/dev/null 2>&1; then
  echo "profile stored a secret" >&2; exit 1
fi

# ---- clydevibe-test ----------------------------------------------------------
check test "$(clydevibe-test detect)" = 'Detected project: unknown'
: > "$tmp/project/package.json"
check test "$(clydevibe-test detect)" = 'Detected project: npm'
clydevibe-android help | grep -F 'Android development' >/dev/null
clydevibe-android help | grep -F 'remote-build' >/dev/null
grep -F 'android-actions/setup-android@v3' "$scripts/android-build.yml" >/dev/null
grep -F 'actions/upload-artifact@v4' "$scripts/android-build.yml" >/dev/null
clydevibe-android doctor | grep -F 'Android SDK root:' >/dev/null
if clydevibe-android build "$tmp/project" >/dev/null 2>&1; then
  echo "Android build accepted a folder without a Gradle Android project" >&2; exit 1
fi
clydevibe-test doctor | grep -F 'Detected: npm' >/dev/null
reply="$(printf 'NO\n' | clydevibe-test run 'printf SHOULD_NOT_RUN' || true)"
case "$reply" in *'Cancelled.'*) ;; *) echo "custom command confirmation was not cancelled" >&2; exit 1;; esac
printf 'RUN\n' | clydevibe-test run 'printf ALLOWED' | grep -F 'ALLOWED' >/dev/null

echo "Shell helper tests passed."
