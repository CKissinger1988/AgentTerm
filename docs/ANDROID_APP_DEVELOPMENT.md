# Building Android apps in ClydeVibe

ClydeVibe can create native Android project source inside the Ubuntu workspace. Use **Dashboard → Create project from template → Android app (Kotlin)** for a starter project with:

- Gradle Kotlin DSL and Android Gradle Plugin
- Kotlin Android application module using Jetpack Compose and Material 3
- Android manifest and launcher Activity
- AndroidX dependencies and API 35 configuration
- README with build instructions

The normal IDE **Build** action recognizes Android Gradle projects and routes them through `clydevibe-android build`. The helper assembles a debug APK and copies it into the project's `dist/` directory; the IDE's artifact panel can then expose the APK for installation.

## Toolchain setup

In the project's terminal, run:

```sh
clydevibe-android doctor
clydevibe-android install
clydevibe-android doctor
```

The installer provisions Java 17, Gradle 8.9, and Android SDK packages available from Ubuntu. If an Android SDK Manager is present, it also requests API 35 and Build Tools 35.0.0.

## ARM64 build limitation

The Ubuntu workspace on Galaxy devices is ARM64 under PRoot. Android's SDK/NDK host tools are architecture-sensitive; some Google build components (notably `aapt2`) are distributed as x86_64 Linux executables. Those cannot run natively in ARM64 PRoot. The doctor checks for missing SDK components and reports an x86_64-only aapt2 rather than silently implying local builds are supported.

Source editing, agent-assisted project generation, Gradle project management, and build-task orchestration remain available. When the local SDK lacks compatible host binaries, APK assembly needs a compatible remote Linux build host. A complete integrated remote Android build/ADB device workflow is a follow-on work item; this helper does not claim to provide it yet.

The CLI terminal and all coding agents remain available throughout Android project work.
