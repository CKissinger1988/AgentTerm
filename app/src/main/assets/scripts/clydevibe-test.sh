#!/bin/sh
# Project-aware build/test helper. Commands run only when explicitly requested.
set -eu

usage() {
  cat <<'HELP'
ClydeVibe project testing
  clydevibe-test detect       Detect the project and show suggested commands
  clydevibe-test doctor       Check locally available build/test tools
  clydevibe-test test         Run the detected project's test suite
  clydevibe-test build        Run the detected project's build
  clydevibe-test run COMMAND  Review and explicitly approve a custom command

Supported project hints: Node.js, Python, Go, Rust, Gradle, Maven and CMake.
Android SDK-dependent builds may require a remote build host; PRoot is not a
replacement for the Android SDK/NDK or a privileged container runtime.
HELP
}
have() { command -v "$1" >/dev/null 2>&1; }
detect() {
  if [ -f package.json ]; then
    if [ -f pnpm-lock.yaml ] && have pnpm; then echo pnpm
    elif [ -f yarn.lock ] && have yarn; then echo yarn
    elif have npm; then echo npm
    else echo node-package-manager-missing; fi
  elif [ -f pyproject.toml ] || [ -f pytest.ini ] || [ -f setup.cfg ]; then echo python
  elif [ -f go.mod ]; then echo go
  elif [ -f Cargo.toml ]; then echo rust
  elif [ -f gradlew ] || [ -f build.gradle ] || [ -f build.gradle.kts ]; then echo gradle
  elif [ -f pom.xml ]; then echo maven
  elif [ -f CMakeLists.txt ]; then echo cmake
  else echo unknown
  fi
}
doctor() {
  printf 'Project: %s\n' "$PWD"
  printf 'Detected: %s\n' "$(detect)"
  for t in git node npm pnpm yarn python3 pytest go cargo rustc java gradle mvn cmake ninja make ctest; do
    if have "$t"; then printf '  [ok] %s\n' "$t"; else printf '  [--] %s\n' "$t"; fi
  done
}
run_test() {
  case "$(detect)" in
    npm) npm test ;;
    pnpm) pnpm test ;;
    yarn) yarn test ;;
    python) if have pytest; then pytest -q; else python3 -m unittest discover -v; fi ;;
    go) go test ./... ;;
    rust) cargo test ;;
    gradle) if [ -x ./gradlew ]; then ./gradlew test; else gradle test; fi ;;
    maven) mvn test ;;
    cmake) if [ -d build ]; then ctest --test-dir build --output-on-failure; else echo "No build/ directory. Run 'clydevibe-test build' first."; return 2; fi ;;
    *) echo "Could not identify a supported project. Use 'clydevibe-test run COMMAND'."; return 2 ;;
  esac
}
run_build() {
  case "$(detect)" in
    npm) npm run build ;;
    pnpm) pnpm build ;;
    yarn) yarn build ;;
    python) python3 -m compileall -q . ;;
    go) go build ./... ;;
    rust) cargo build ;;
    gradle)
      if [ -f app/src/main/AndroidManifest.xml ] && have clydevibe-android; then
        clydevibe-android build .
      elif [ -x ./gradlew ]; then ./gradlew assembleDebug
      else gradle assemble
      fi
      ;;
    maven) mvn package -DskipTests ;;
    cmake) cmake -S . -B build -DCMAKE_BUILD_TYPE=Debug && cmake --build build -j2 ;;
    *) echo "Could not identify a supported project. Use 'clydevibe-test run COMMAND'."; return 2 ;;
  esac
}
cmd="${1:-help}"
case "$cmd" in
  detect) printf 'Detected project: %s\n' "$(detect)" ;;
  doctor) doctor ;;
  test) run_test ;;
  build) run_build ;;
  run)
    shift
    [ "$#" -gt 0 ] || { usage; exit 2; }
    command_text="$*"
    printf 'About to execute this custom command in %s:\n  %s\n' "$PWD" "$command_text"
    printf 'Type RUN to approve: '
    IFS= read -r answer
    [ "$answer" = RUN ] || { echo "Cancelled."; exit 1; }
    sh -lc "$command_text"
    ;;
  help|-h|--help) usage ;;
  *) usage; exit 2 ;;
esac
