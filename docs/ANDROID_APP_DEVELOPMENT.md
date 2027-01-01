# Building and testing Android apps in ClydeVibe

ClydeVibe can create native Android project source inside the Ubuntu workspace. Use **Dashboard → Create project from template → Android app (Kotlin)** for a starter project with:

- Gradle Kotlin DSL and Android Gradle Plugin
- Kotlin Android application module using Jetpack Compose and Material 3
- Android manifest and launcher Activity
- AndroidX dependencies and API 35 configuration
- README with build instructions

The normal IDE **Build** action recognizes Android Gradle projects and routes them through `clydevibe-android build`. The helper assembles a debug APK and copies it into the project's `dist/` directory; the IDE's artifact panel can then expose the APK for installation.

## App bundles

Use **Command palette → Build Android App Bundle** or run `clydevibe-android bundle .`. This runs the app module's `bundleRelease` task and copies newly generated release AABs into `dist/`. AABs are distribution artifacts, not directly installable APKs. The helper does not create, upload, or configure signing keys, and successful assembly does not certify signing.

For a compatible remote host, the updated Android workflow template offers a manual **Run workflow** choice of `aab` and publishes the separate `android-aab` artifact. Push-triggered builds and normal remote-build remain debug APK only. Existing project workflows are not overwritten; review and commit the updated template before dispatching. Release signing must be configured in the project's own Gradle configuration and verified independently.

## Toolchain setup

In the project's terminal, run:

```sh
clydevibe-android doctor
clydevibe-android install
clydevibe-android doctor
```

The installer provisions Java 17, Gradle 8.9, and Android SDK packages available from Ubuntu. If an Android SDK Manager is present, it also requests API 35 and Build Tools 35.0.0. Android platform tools (ADB) are installed when available from the configured Ubuntu package sources.

## ARM64 build limitation

The Ubuntu workspace on Galaxy devices is ARM64 under PRoot. Android's SDK/NDK host tools are architecture-sensitive; some Google build components (notably `aapt2`) are distributed as x86_64 Linux executables. Those cannot run natively in ARM64 PRoot. The doctor checks for missing SDK components and reports an x86_64-only aapt2 rather than silently implying local builds are supported.

Source editing, agent-assisted project generation, Gradle project management, and build-task orchestration remain available. When the local SDK lacks compatible host binaries, APK assembly needs a compatible remote Linux build host. The `remote-build` helper uses a clean, committed feature branch and the repository's Android GitHub Actions workflow; it refuses to push from the default branch or with uncommitted changes.

## Device bridge and test loop

The optional ADB bridge supports devices that the Linux environment can reach through ADB, including USB devices exposed to the environment and Android Wireless Debugging connections. On ARM64, prefer the Ubuntu ARM64 `android-sdk-platform-tools` package when available; a host-incompatible ADB binary cannot run in the PRoot environment.

For wireless debugging, enable **Developer options → Wireless debugging** on the target Android device. Use its pairing address and pairing code, then its separate connection address:

```sh
clydevibe-android device pair 192.0.2.10:37123 123456
clydevibe-android device connect 192.0.2.10:5555
clydevibe-android device devices
clydevibe-android device select 192.0.2.10:5555
clydevibe-android device current
```

Use the exact serial shown by `adb devices -l` when selecting a device. Pairing and connecting do not automatically select a target. The selected serial is stored in the user's private Linux config; it is not a credential. Install and launch actions require an explicitly selected, online, authorized device:

```sh
clydevibe-android device install dist/app-debug.apk
clydevibe-android device launch com.example.myapp
clydevibe-android device logcat
clydevibe-android device screenshot
clydevibe-android device capture smoke-test
clydevibe-android device history
clydevibe-android device disconnect
```

Device captures are stored under `.clydevibe/device-tests/` in the current project. A capture saves a timestamped logcat snapshot and screenshot and appends a per-project history row. Logcat can contain personal information, access tokens, URLs, and application data; inspect and redact it before sharing or committing. The bridge does not silently install, launch, clear logs, or choose among multiple connected devices.

In the IDE device history log viewer, **Crash clues** re-reads the saved capture after the same safety checks and lists bounded, redacted fatal/runtime/ANR/process-death line clues. A filled application ID keeps only clues that mention that exact package nearby. These are pattern matches only — not a verified root cause, not new instrumentation, and not UI or hardware acceptance.

This is an ADB command-line workflow, not an Android emulator or a hardware-device farm. USB availability depends on Android host permissions and whether the USB device is exposed to the Linux environment. Wireless debugging requires the target's pairing approval and reachable network. The bridge does not bypass Android authorization or signing checks.

The CLI terminal and all coding agents remain available throughout Android project work.
