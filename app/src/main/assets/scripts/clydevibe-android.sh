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
  clydevibe-android build [DIR]     Build locally and copy APKs into DIR/dist
  clydevibe-android remote-build    Push a clean branch, run GitHub Actions, download its APK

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

remote_build() {
  project="$(pwd -P)"
  branch="$(git branch --show-current 2>/dev/null || true)"
  [ -n "$branch" ] || { echo "Remote builds require a Git branch." >&2; exit 2; }
  if [ "${1:-$branch}" != "$branch" ]; then
    echo "Switch to the requested branch before running remote-build; refusing to push a different branch implicitly." >&2
    exit 2
  fi
  command -v gh >/dev/null 2>&1 || { echo "GitHub CLI is missing; install it with clydevibe-setup." >&2; exit 127; }
  gh auth status >/dev/null 2>&1 || { echo "Sign in with 'gh auth login' before remote builds." >&2; exit 2; }
  gh auth setup-git
  git remote get-url origin >/dev/null 2>&1 || { echo "No Git remote named origin is configured." >&2; exit 2; }
  default_branch="$(gh repo view --json defaultBranchRef --jq '.defaultBranchRef.name' 2>/dev/null || true)"
  [ -n "$default_branch" ] || { echo "Could not determine the GitHub repository's default branch." >&2; exit 2; }
  [ "$branch" != "$default_branch" ] || {
    echo "Create a feature branch first; remote-build will not push directly to the default branch ($default_branch)." >&2; exit 2;
  }
  if [ ! -f .github/workflows/android-build.yml ]; then
    workflow_template="/usr/local/share/clydevibe/android-build.yml"
    [ -f "$workflow_template" ] || { echo "Android remote-build workflow template is missing from this ClydeVibe installation." >&2; exit 2; }
    mkdir -p .github/workflows
    cp "$workflow_template" .github/workflows/android-build.yml
    echo "Created .github/workflows/android-build.yml. Review, commit, and push it, then rerun clydevibe-android remote-build."
    exit 2
  fi
  git ls-files --error-unmatch .github/workflows/android-build.yml >/dev/null 2>&1 || {
    echo "Commit .github/workflows/android-build.yml first, then rerun remote-build." >&2; exit 2;
  }
  if [ -n "$(git status --porcelain)" ]; then
    echo "Commit or stash project changes before remote-build; no files were pushed." >&2
    exit 2
  fi
  head_sha="$(git rev-parse HEAD)"
  echo "Pushing branch $branch ($head_sha) to origin for an Android build…"
  git push -u origin "$branch"
  run_id=""
  attempt=0
  while [ "$attempt" -lt 30 ]; do
    run_id="$(gh run list --workflow android-build.yml --branch "$branch" --limit 10 --json databaseId,headSha --jq ".[] | select(.headSha == \"$head_sha\") | .databaseId" 2>/dev/null | head -n 1 || true)"
    [ -n "$run_id" ] && break
    attempt=$((attempt + 1))
    sleep 5
  done
  [ -n "$run_id" ] || { echo "No GitHub Actions run appeared for commit $head_sha." >&2; exit 3; }
  gh run watch "$run_id" --exit-status
  mkdir -p "$project/dist/remote"
  gh run download "$run_id" --dir "$project/dist/remote"
  find "$project/dist/remote" -type f -name '*.apk' -exec cp -f {} "$project/dist/" \\;
  if ! find "$project/dist" -maxdepth 1 -type f -name '*.apk' | grep -q .; then
    echo "Workflow succeeded but no APK artifact was downloaded." >&2
    exit 4
  fi
  find "$project/dist" -maxdepth 1 -type f -name '*.apk' -print
}

case "${1:-help}" in
  doctor) doctor ;;
  install) install_toolchain ;;
  build) shift; build_project "${1:-.}" ;;
  remote-build) shift; remote_build "${1:-}" ;;
  help|-h|--help) usage ;;
  *) usage >&2; exit 2 ;;
esac
