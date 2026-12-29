#!/bin/sh
# Android application toolchain helper for ClydeVibe's Ubuntu/PRoot workspace.
set -eu

SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/lib/android-sdk}}"
GRADLE_VERSION="8.9"
GRADLE_HOME="${HOME}/.local/share/clydevibe/gradle-${GRADLE_VERSION}"

usage() {
  cat <<'HELP'
ClydeVibe Android development
  clydevibe-android doctor          Inspect Java, Gradle, Android SDK and build tools
  clydevibe-android install         Install Java/Gradle and available Ubuntu Android SDK packages
  clydevibe-android build [DIR]     Build an Android project and copy APKs into DIR/dist

New projects: Dashboard -> Create project from template -> Android app (Kotlin).
The Android SDK is host-architecture-sensitive. On ARM64, some Google SDK build
tools (especially aapt2) may be x86_64-only; doctor reports this rather than
claiming that an SDK install guarantees a working local build.
HELP
}

find_sdkmanager() {
  command -v sdkmanager 2>/dev/null && return 0
  for candidate in "$SDK_ROOT/cmdline-tools/latest/bin/sdkmanager" "$SDK_ROOT/tools/bin/sdkmanager"; do
    [ ! -x "$candidate" ] || { printf '%s\n' "$candidate"; return 0; }
  done
  return 1
}

doctor() {
  echo "Android project: ${PWD}"
  echo "Host architecture: $(dpkg --print-architecture 2>/dev/null || uname -m)"
  if command -v java >/dev/null 2>&1; then java -version 2>&1 | head -n 1; else echo "[missing] Java"; fi
  if command -v gradle >/dev/null 2>&1; then gradle --version | sed -n '1,8p'; else echo "[missing] Gradle"; fi
  echo "Android SDK root: $SDK_ROOT"
  [ -d "$SDK_ROOT" ] && echo "[ok] SDK directory" || echo "[missing] SDK directory"
  [ -f "$SDK_ROOT/platforms/android-35/android.jar" ] && echo "[ok] Android platform 35" || echo "[missing] Android platform 35"
  [ -x "$SDK_ROOT/build-tools/35.0.0/aapt2" ] && echo "[ok] Build tools 35.0.0" || echo "[missing] Build tools 35.0.0"
  [ -x "$SDK_ROOT/platform-tools/adb" ] && echo "[ok] Android platform tools" || echo "[missing] adb"
  if [ -x "$SDK_ROOT/build-tools/35.0.0/aapt2" ] && command -v file >/dev/null 2>&1; then
    file "$SDK_ROOT/build-tools/35.0.0/aapt2"
    case "$(dpkg --print-architecture 2>/dev/null || uname -m)" in
      arm64|aarch64)
        if file "$SDK_ROOT/build-tools/35.0.0/aapt2" | grep -qi 'x86-64'; then
          echo "[blocked] aapt2 is x86_64; it cannot execute natively in this ARM64 PRoot."
        fi
        ;;
    esac
  fi
  if find_sdkmanager >/dev/null 2>&1; then echo "[ok] sdkmanager available"; else echo "[missing] sdkmanager"; fi
  echo "Use clydevibe-android install to install the locally available components."
}

install_toolchain() {
  if [ "$(id -u)" -ne 0 ]; then
    echo "Run this command inside ClydeVibe's Ubuntu rootfs as its configured root user." >&2
    exit 2
  fi
  export DEBIAN_FRONTEND=noninteractive
  apt-get update
  apt-get install -y --no-install-recommends ca-certificates curl unzip file openjdk-17-jdk
  packages=""
  for package in android-sdk android-sdk-platform-tools android-sdk-build-tools; do
    if apt-cache show "$package" >/dev/null 2>&1; then packages="$packages $package"; fi
  done
  if [ -n "$packages" ]; then
    # shellcheck disable=SC2086
    apt-get install -y --no-install-recommends $packages || echo "Some distro Android SDK packages were unavailable; continuing with the available tools."
  fi

  mkdir -p "$(dirname "$GRADLE_HOME")"
  if [ ! -x "$GRADLE_HOME/bin/gradle" ]; then
    archive="/tmp/gradle-${GRADLE_VERSION}-bin.zip"
    curl -fL --retry 3 "https://services.gradle.org/distributions/gradle-${GRADLE_VERSION}-bin.zip" -o "$archive"
    unzip -q -o "$archive" -d "$(dirname "$GRADLE_HOME")"
    rm -f "$archive"
  fi
  mkdir -p /usr/local/bin
  ln -sf "$GRADLE_HOME/bin/gradle" /usr/local/bin/gradle

  mkdir -p /etc/profile.d
  cat > /etc/profile.d/clydevibe-android.sh <<EOF
export ANDROID_HOME="$SDK_ROOT"
export ANDROID_SDK_ROOT="$SDK_ROOT"
export PATH="\$ANDROID_HOME/platform-tools:\$ANDROID_HOME/cmdline-tools/latest/bin:\$PATH"
EOF

  manager="$(find_sdkmanager 2>/dev/null || true)"
  if [ -n "$manager" ]; then
    yes | "$manager" --sdk_root="$SDK_ROOT" --licenses >/dev/null 2>&1 || true
    "$manager" --sdk_root="$SDK_ROOT" "platforms;android-35" "build-tools;35.0.0" "platform-tools" || {
      echo "sdkmanager could not provision Google Android SDK components on this host." >&2
      echo "The project source/template remains usable; use a compatible remote build host for APK assembly." >&2
    }
  else
    echo "No sdkmanager is available from the installed Ubuntu packages."
    echo "The Android project template is ready, but a complete SDK platform/build-tools install is still required."
  fi
  echo "Android toolchain bootstrap finished. Review 'clydevibe-android doctor' before building."
}

build_project() {
  project="$(cd "${1:-.}" && pwd)"
  [ -f "$project/settings.gradle" ] || [ -f "$project/settings.gradle.kts" ] || {
    echo "No Gradle settings file found in $project" >&2; exit 2;
  }
  [ -f "$project/app/build.gradle" ] || [ -f "$project/app/build.gradle.kts" ] || {
    echo "No Android app module found at app/build.gradle(.kts)" >&2; exit 2;
  }
  cd "$project"
  if [ -x ./gradlew ]; then ./gradlew --no-daemon assembleDebug
  elif command -v gradle >/dev/null 2>&1; then gradle --no-daemon assembleDebug
  else echo "Gradle is missing. Run clydevibe-android install." >&2; exit 127
  fi
  mkdir -p "$project/dist"
  found=0
  for apk in "$project"/app/build/outputs/apk/*/*.apk; do
    [ -f "$apk" ] || continue
    cp -f "$apk" "$project/dist/"
    echo "APK: $project/dist/${apk##*/}"
    found=1
  done
  [ "$found" -eq 1 ] || { echo "Build finished but no APK artifact was found." >&2; exit 3; }
}

case "${1:-help}" in
  doctor) doctor ;;
  install) install_toolchain ;;
  build) shift; build_project "${1:-.}" ;;
  help|-h|--help) usage ;;
  *) usage >&2; exit 2 ;;
esac
