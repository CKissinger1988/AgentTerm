# ClydeVibe

A native Android terminal app, built around **OpenCode**, with **OpenAI Codex CLI** available as an alternative.
You own the source: branding, signing and distribution are yours.

* Own terminal emulator (xterm-compatible, truecolor, alt screen, mouse, bracketed paste, OSC 52 clipboard, ...) and
  own PTY layer (under 200 lines of C). No third-party terminal library.
* Runs an unprivileged **Ubuntu 24.04 LTS ARM64/AMD64** userland inside the app using **PRoot** (no Android root needed). First launch downloads
  the official Ubuntu Base archive (about 30 MB, SHA-256 verified), then provisions a mobile developer toolchain and two AI coding agents.
* Tabs, a foreground service so agents keep working with the screen off, an extra-keys row (Esc/Ctrl/Alt/arrows/Fn/...),
  pinch-to-zoom, text selection, tap-to-open links with confirmation, launcher shortcuts for Codex and OpenCode.
* Mouse-over tooltips for terminal controls, extra keys, IDE actions, and desktop controls in DeX.
* OpenCode is the default first agent; Codex remains available as a secondary tab.
* USB CDC-ACM and paired Bluetooth SPP serial devices can be exposed to the Linux environment through `agentterm-device`.

## Build

Requirements: Android Studio (Ladybug or newer), and via *SDK Manager*: Android SDK Platform 35,
**NDK (Side by side)** and **CMake 3.22.1**.

```
Open the ClydeVibe folder in Android Studio -> let Gradle sync -> Run.
```

Command line: `./gradlew assembleRelease` (needs `ANDROID_HOME` set) -> `app/build/outputs/apk/release/`.

### Sign it with your key

```
keytool -genkeypair -v -keystore agentterm.jks -alias agentterm -keyalg RSA -keysize 4096 -validity 36500
cp keystore.properties.example keystore.properties     # then edit the 4 values
./gradlew assembleRelease
```

Without `keystore.properties`, local release builds use the local debug key and can only update an install signed by that same key. GitHub Actions publishes a release only when the repository has these Actions secrets configured: `CLYDEVIBE_KEYSTORE_BASE64`, `CLYDEVIBE_KEYSTORE_PASSWORD`, `CLYDEVIBE_KEY_ALIAS`, and `CLYDEVIBE_KEY_PASSWORD`. Keep the keystore and its passwords backed up; Android requires the same signing key for in-place app updates.
Install with `adb install -r app/build/outputs/apk/release/app-release.apk` or copy the APK to the phone.

## First run

1. Launch. An overlay shows PRoot unpacking and Ubuntu Base downloading (needs internet).
2. The first terminal runs `agentterm-setup` automatically. It installs core terminal, Git, Node.js, Python, native build and quality tools, then provisions Codex and OpenCode 2.
3. OpenCode starts by default. Use **+** to open additional OpenCode tabs, Codex, or a shell.

## Developer workspace

Install optional stacks inside Ubuntu/PRoot:

```sh
agentterm-tools list
agentterm-tools install core       # GitHub CLI, lazygit, editors, tmux and search tools
agentterm-tools install web        # pnpm, TypeScript and Vite
agentterm-tools install python     # isolated Python tooling and uv
agentterm-tools install native     # GCC, Clang, CMake, Ninja and GDB
agentterm-tools install go
agentterm-tools install rust
agentterm-tools install java       # OpenJDK 21 and Gradle
agentterm-tools install database   # SQLite and database clients
agentterm-tools install mcp        # Node/Python MCP runtimes and uv
agentterm-tools update

# Detect, build and test the project in the current directory
agentterm-test detect
agentterm-test doctor
agentterm-test test
agentterm-test build

# Create and manage opt-in project extensions
agentterm-plugin create release-check
agentterm-plugin list
agentterm-plugin enable release-check
agentterm-plugin run release-check help
agentterm-plugin disable release-check
```

Profiles are optional to control first-run size and storage. Package availability follows the Ubuntu 24.04 repositories and the optional toolchain sources configured by ClydeVibe. Android SDK/NDK, Flutter, Kubernetes clusters and container daemons are not assumed to run locally in PRoot.

### On-device project testing

Open **Settings → Developer workspace → On-device project testing** from a saved project profile, or run `agentterm-test` in that project's directory. The helper detects Node.js, Python, Go, Rust, Gradle, Maven and CMake projects, provides a toolchain check, and offers explicit `test` and `build` actions. Use `agentterm-test run "your command"` for a custom command; it displays the command and requires typing `RUN` before execution. Results and compiler/test output stay in the terminal so the AI agent can inspect failures and help fix them.

This is local execution inside the app's Ubuntu/PRoot Linux environment, not an Android emulator or a full hardware-device farm. Android app builds may need an Android SDK/NDK and remote build host; Docker/Podman daemons, privileged containers and kernel-dependent integration tests are not assumed to work inside PRoot. Native compilation and test feasibility depend on the installed toolchain, device architecture, memory and available storage.

**Update everything now** upgrades Ubuntu packages and only advances Codex/OpenCode when their update commands report a newer version. ClydeVibe checks the latest published GitHub release and only downloads an APK with a higher version; Android still asks you to confirm installation. Main-branch builds publish a unique increasing app version so the updater can distinguish them from the already-installed APK.

### Plugins and extensions

ClydeVibe provides an opt-in local shell-extension manager. Create an extension with `agentterm-plugin create NAME`, or install a local extension directory containing `plugin.sh` with `agentterm-plugin install /path/to/extension`. Review the source before enabling it. Extensions install disabled, do not run at startup, and execute only when explicitly invoked with `agentterm-plugin run NAME [ARGS...]`. They can be disabled or removed from the manager. Custom extension code runs with the Linux environment user's privileges (root inside PRoot) and can access files available to that environment; this is not a security sandbox. Do not install untrusted extensions or store secrets in extension code.

For richer integrations, ClydeVibe's existing MCP and agent-skill support remains available: MCP servers expose tools to compatible agents, while Codex/OpenCode skills provide reusable workflows and instructions. These are distinct from ClydeVibe shell extensions.

## Local and remote LLMs

ClydeVibe supports OpenAI-compatible inference endpoints, including LM Studio's desktop server and llama.cpp:

```sh
# On the desktop, enable LM Studio's local server and note its LAN address.
agentterm-llm connect http://192.168.1.50:1234/v1 YOUR_API_KEY
agentterm-llm status

# Optional on-device CPU inference (builds llama.cpp; requires substantial storage/RAM).
agentterm-tools install llama
agentterm-llm serve /sdcard/Download/model.gguf 8080
```

LM Studio is a desktop application; ClydeVibe connects to its server over a reachable network and does not claim the desktop app itself runs on Android. The llama.cpp profile builds a generic ARM64 CPU server with native CPU tuning disabled. Model size, context length, speed and feasibility depend on each phone's RAM, thermals and storage. GPU acceleration is not assumed. Local inference listens on 127.0.0.1 by default.

Use `agentterm-llm` for help and endpoint status. Configure the resulting OpenAI-compatible base URL and key in OpenCode or Codex model-provider settings; never commit API keys into project configuration.

Example OpenCode provider entry (merge it into your existing `opencode.json`, replacing the model ID and URL):

```json
{
  "$schema": "https://opencode.ai/config.json",
  "provider": {
    "agentterm-local": {
      "npm": "@ai-sdk/openai-compatible",
      "name": "ClydeVibe local / LM Studio",
      "options": {
        "baseURL": "http://127.0.0.1:8080/v1",
        "apiKey": "lm-studio"
      },
      "models": {
        "your-model-id": { "name": "Your local model" }
      }
    }
  },
  "model": "agentterm-local/your-model-id"
}
```

For Codex, merge a provider section into `~/.codex/config.toml`:

```toml
model_provider = "agentterm-local"
[model_providers.agentterm-local]
name = "ClydeVibe local / LM Studio"
base_url = "http://127.0.0.1:8080/v1"
wire_api = "responses"
requires_openai_auth = false
```

For LM Studio, replace the URL with its reachable desktop address and select the model ID reported by its `/v1/models` endpoint. Preserve existing provider entries and model settings.

## Cloud storage setup and project backups

Open **Settings → Developer workspace → Cloud connections & storage** to start the guided setup. ClydeVibe installs rclone on demand, opens its secure provider wizard, then lets you test the connection and optionally back up the current project. Supported backends include Google Drive, OneDrive, Dropbox, S3-compatible storage, Backblaze B2, WebDAV and SFTP.

```sh
agentterm-cloud wizard
agentterm-cloud status
agentterm-cloud backup drive:ClydeVibe/my-project
agentterm-cloud restore drive:ClydeVibe/my-project
```

The backup command copies the current project without deleting cloud files. Restore asks for confirmation and copies into the current folder; same-named files may be overwritten. `sync` is intentionally separate and requires typing `SYNC` because it can delete destination files. Credentials are stored in rclone's private config. Use `agentterm-cloud encrypt-config` to protect that config with a password. Grant ClydeVibe Android shared-storage access before using `/sdcard` paths.

## DeX, tablet and external-display workstation

ClydeVibe adapts its terminal workspace to the available Android window width. At 720dp and wider (or 600dp in landscape), it switches to a desktop layout with a persistent workspace/session rail, a larger terminal canvas, and a compact toolbar. Smaller windows keep the phone-style tab strip. The layout responds when the Android window is resized, including supported DeX and multi-window configurations.

The activity is explicitly resizable for desktop windowing. The desktop layout shows the active saved agent profile/project and lets you switch or create sessions without sacrificing terminal width.

Open **⋮ → Open LXQt desktop** to install and run a minimal LXQt session in its own resizable app window. It installs LXQt core, Openbox, a file manager and terminal, OpenSSH and FreeRDP clients, plus a loopback-only TigerVNC/noVNC bridge inside the existing Ubuntu environment. SSH and RDP desktop launchers prompt for the destination and credentials as needed. The viewer is embedded in ClydeVibe; the desktop server is stopped when its window closes. This is an optional graphical environment and is not included in the default Linux setup.

### Hardware keyboard shortcuts

| Shortcut | Action |
| --- | --- |
| Ctrl + Tab / Ctrl + Shift + Tab | Next / previous session |
| Ctrl + 1–9 | Switch to session 1–9 |
| Ctrl + Shift + N | New session using the default agent |
| Ctrl + Shift + P | Open the AI vibe-coding command center |
| Ctrl + Shift + S | Open Settings |
| Ctrl + Shift + W | Close current session after confirmation |
| Ctrl + Plus / Minus | Increase / decrease terminal font size |

The main menu also includes a keyboard-shortcuts reference. Standard terminal key combinations continue to be handled by the terminal when they are not reserved above. Hardware mouse and trackpad selection/context-menu support remains available.

The responsive layout is based on Android window size and orientation rather than Samsung-specific APIs, so it is intended to work on Samsung DeX, Android tablets, and other resizable external-display environments. Actual behavior still depends on the device manufacturer's desktop/windowing implementation.

## Mobile vibe-coding command center

Tap the **✦** button in the terminal toolbar while an OpenCode or Codex session is active. Choose a ready-made prompt for feature planning, implementation, debugging, code review, regression tests or project explanation. Review and customize the prompt before sending it. ClydeVibe pastes the complete multi-line prompt into the active agent session; it does not silently submit tasks or run them in the background.

## Safe Git checkpoints for AI coding

ClydeVibe includes a small Git safety helper for preserving work before an AI agent makes changes:

```sh
agentterm-git status
agentterm-git checkpoint "Before implementing settings"
agentterm-git diff
agentterm-git history
agentterm-git restore
```

A checkpoint stores tracked and untracked changes in Git stash and leaves the working tree clean for the agent. Restore asks for confirmation and reapplies the latest ClydeVibe checkpoint without deleting the saved snapshot. It can produce normal Git merge conflicts if the project has changed since the checkpoint; resolve those with Git as usual. The helper never commits, resets, or force-overwrites project history.

## Agent context compaction

Open **Settings → AI context → Compact active agent chat** while an OpenCode or Codex session is active. ClydeVibe sends the agent's native `/compact` command, asking it to summarize older conversation history and continue with a smaller context. You can also type `/compact` directly in either agent. Compaction is handled by the agent itself; it does not change the model's context-window size or guarantee a fixed token reduction. Agent-native automatic compaction remains responsible for handling context limits during long sessions.

## MCP servers and agent skills

```sh
agentterm-tools install mcp
agentterm-mcp init
agentterm-mcp list
codex mcp add my-server -- npx -y @modelcontextprotocol/server-filesystem /path/to/workspace

agentterm-skill create release-checklist
agentterm-skill list
```

MCP servers are user-selected processes, not blindly enabled by ClydeVibe. Review server source and requested filesystem/network permissions before connecting them. Keep secrets in environment variables and out of Git. Skills are scaffolded into both project-local `.agents/skills/NAME/SKILL.md` and `.opencode/skills/NAME/SKILL.md` directories.

Existing Alpine installations are migrated to Ubuntu 24.04 on app update. User projects, home files, agent credentials, and workspace settings are copied into the new rootfs; System packages and integrated CLIs are provisioned again for Ubuntu/glibc; project-built binaries may need to be rebuilt. If migration is interrupted, run `agentterm-migrate` again.

## Authentication

- Codex: `codex login` prints a URL; tap it (or use the built-in URL confirmation). Or configure an API key.
- OpenCode: `opencode auth login`, or use `/connect` inside the TUI.
- Credentials live inside the Linux environment (`/root/.codex`, `/root/.local/share/opencode`). "Reset Linux environment" deletes them.

Update the agents later with `agentterm-update`.

## Using it

| Action | How |
|---|---|
| Scroll history | Drag. In full-screen apps with mouse reporting the drag sends wheel events; otherwise it sends arrow keys |
| Select + copy | Long-press (selects a word), drag to extend, tap **Copy** |
| Paste | Selection menu, the **PASTE** key, the ⋮ menu, or Ctrl+Shift+V on a hardware keyboard |
| Font size | Pinch, or Settings → Appearance |
| Newline without sending | **⏎ nl** key (Ctrl+J), or Shift+Enter on a hardware keyboard. Both agents treat it as "insert newline" |
| Open a link | Tap it, confirm the dialog |
| Close a tab | Long-press the tab, or `exit` |
| Settings | Tap **⋮ → Settings** for appearance, terminal, Linux, agent, device and app preferences. |
| Quit everything | Notification -> **Exit** |

## Cloud connections and storage

ClydeVibe provides **rclone** for cloud storage from the Android ARM64 Linux environment. It is installed on demand the first time you open Cloud connections, keeping the default Linux install smaller.
Open **⋮ → Settings → Developer workspace → Cloud connections & storage**, or run
`agentterm-cloud help` in a terminal.

You can also install it manually with `agentterm-cloud setup` or `agentterm-tools install cloud`.

Connect a provider with `agentterm-cloud connect` (the full interactive `rclone config`
wizard). Rclone supports Google Drive, Microsoft OneDrive, Dropbox, S3-compatible storage,
Backblaze B2, WebDAV, SFTP, and many other providers. The provider's own sign-in or
credential flow is used; ClydeVibe does not proxy cloud credentials.

Common operations:

```sh
agentterm-cloud remotes
agentterm-cloud ls gdrive:
agentterm-cloud copy /root/projects/app gdrive:Backups/app
agentterm-cloud copy gdrive:Shared /sdcard/Shared
agentterm-cloud about gdrive:
agentterm-cloud check /root/projects/app gdrive:Backups/app
agentterm-cloud sync /root/projects/app gdrive:Backups/app
```

Run `agentterm-cloud encrypt-config` to protect the saved rclone connection file with a
config password. Rclone prompts for that password when the encrypted config is used.
The config is stored in the private Linux home at `/root/.config/rclone/rclone.conf`;
do not commit it or paste credentials into project files. Resetting the Linux environment
removes this file, so export a protected backup before resetting.

**Important:** `sync` mirrors the source and can delete destination files; the helper
requires you to type `SYNC` before it runs. Use `copy` for non-destructive uploads.
Grant ClydeVibe shared-storage access before copying to or from `/sdcard`. Cloud file
copy, listing, verification and sync work through rclone; FUSE-based cloud mounting is
not enabled in the Android proot environment.

## External devices

* USB and Bluetooth keyboards work as Android hardware keyboards; physical modifiers combine with the app's Ctrl/Alt
  sticky keys.
* USB and Bluetooth mice can send wheel, left/middle/right-button, and motion events to applications that enable
  terminal mouse tracking.
* Pair Bluetooth serial adapters in Android Settings, then select them from **⋮ -> USB/Bluetooth external devices**.
  USB adapters are permissioned when selected.
* Tablets use larger top-bar and extra-key controls and hide the soft keyboard while a physical keyboard is available.
* `agentterm-device` is a raw serial stream on localhost port 35001. USB drivers cover common FTDI, CP210x, CH34x,
  PL2303, CDC-ACM, and related chipsets. Bluetooth supports SPP and BLE UART-style adapters using Nordic UART,
  HM-10/FFE0, or compatible write/notify characteristics.
  Proprietary BLE adapters without a UART-like GATT service are not supported. The bridge does not interpret OBD-II
  protocols; use your own client and take care not to send commands that could affect vehicle operation.
* `agentterm-obd` sends the standard adapter setup commands and queries supported OBD-II PIDs (`0100`); it does not
  send vehicle-control commands. Select an adapter in the app first. An ELM327-compatible OBD-II adapter is required.

`/sdcard`: menu -> *Grant storage access*, then open a new tab.

## Android gotchas

* **Phantom process killer (Android 12+)** may kill background child processes. On a computer, once per device:
  `adb shell "settings put global settings_enable_monitor_phantom_procs false"` (Android 14/15 may also need
  `adb shell device_config put activity_manager max_phantom_processes 2147483647`). Also exclude the app from battery optimisation.
* **targetSdk is 28 on purpose.** Android 10+ blocks running files from the app's data directory for apps targeting API 29+,
  and proot has to be run from there (Termux makes the same trade-off). Consequence: this is a **side-loaded** app, not a Play Store app,
  and a future Android release could raise the minimum target SDK it will install.
* Codex's own Linux sandbox (Landlock/seccomp) cannot work inside proot, so the app writes `sandbox_mode = "danger-full-access"` to
  `~/.codex/config.toml` once. Approvals still follow `approval_policy`. Android's app sandbox is your real boundary.
* proot adds overhead (ptrace). The menu has an experimental *seccomp* switch that speeds it up on devices where it works.

## Rebranding

1. `app/src/main/res/values/strings.xml` -> `app_name`; colors in `colors.xml`; icon in `res/drawable/ic_launcher_foreground.xml`.
2. `applicationId` in `app/build.gradle.kts`. If you change it, also change `targetPackage` in `res/xml/shortcuts.xml`.
   (The Kotlin package `dev.agentterm` and `namespace` can stay as they are.)
3. Terminal theme: `term/Palette.kt`. Shell prompt and aliases: `BASHRC` in `env/RootfsConfigurator.kt`.
4. What gets installed on first run: `SETUP_SCRIPT` in the same file.

## Layout

```
app/src/main/cpp/pty.c                 forkpty-style spawn, resize, wait, signal  (+ JNI glue)
term/TerminalEmulator.kt               VT/xterm parser + screen buffer (pure Kotlin, no Android deps)
term/TerminalSession.kt                PTY fd, reader thread, writer queue
service/TerminalService.kt             owns sessions; foreground notification; wake lock
ui/TerminalView.kt                     renderer, gestures, selection, IME, keys
ui/GlyphRenderer.kt                    box-drawing and block characters drawn as geometry
env/TarExtractor.kt, Installer.kt ...  safe tar.gz extraction, download + checksum, rootfs glue scripts
env/LaunchBuilder.kt                   builds the proot command line
```

## Testing

* `./gradlew test` runs the JUnit tests (emulator, tar extractor, key encoder).
* `tools/test-pty.sh` builds `pty.c` for your desktop and spawns real processes through the JNI binding.
* `tools/test-live.sh` runs the emulator against real programs on a PTY (shell, Python curses, tput, the xdg-open shim).
  Both scripts need gcc, a JDK, `kotlinc`, and (for the second) python3.

### Verification

The latest Linux ARM64 workspace run passed 56 JUnit tests, `tools/test-pty.sh`, `tools/test-live.sh`, Android Lint, and Gradle debug/release APK builds. AAPT2 ran through QEMU x86_64 emulation and the APKs included both ARM64 and x86_64 native libraries. The local release artifact uses this workspace's debug signing key; configure `keystore.properties` for a stable release signer before distributing updates.

Physical-device behavior remains unverified here, including PRoot, LXQt rendering and input, RDP/SSH sessions, Android installer flows, and USB/Bluetooth hardware. Run these checks on the target Galaxy/DeX device before publishing a release.

## Known limitations

Kitty keyboard protocol is supported for applications that negotiate it; combining characters and emoji ZWJ sequences are
composed; no text reflow on rotation (full-screen apps redraw themselves); IME composition text is
shown only after it commits; box-drawing double lines use the font; only arm64-v8a and x86_64.


## Native project IDE workspace

ClydeVibe includes a resizable, offline-first native project workspace for editing source files inside the PRoot Linux project tree. Open it from the terminal overflow menu (**Open project IDE**) or with **Ctrl+Shift+E**.

The first IDE workspace milestone provides:
- A project explorer with common generated/vendor directories excluded from browsing.
- Quick Open, project-wide text search, and in-file Find.
- Multiple open file tabs, unsaved-change indicators, save, and a cursor/line status bar.
- Lightweight syntax coloring for common programming and configuration languages.
- In-IDE Build and Test output, with a Stop action, using the managed project-test helper when installed and common toolchain fallbacks otherwise.
- A Git Changes panel with per-file diffs and access to safe checkpoints and restore.
- A project preview panel that can connect to an existing localhost HTTP or HTTPS server, or start an editable project command inside Ubuntu/PRoot. Common `package.json` dev/start scripts and static `index.html` projects get a suggested command.
- A responsive explorer/editor layout on wide windows and a compact file picker on phones. DeX and wide windows can show the editor beside the preview, Git Changes or task output, with a draggable divider.
- Hardware keyboard shortcuts: Ctrl+S save, Ctrl+P Quick Open, Ctrl+F Find, Ctrl+W close the IDE, and Ctrl+Shift+P open the command center.

The editor intentionally limits direct editing to recognized text files no larger than 2 MiB. This native editor is a foundation, not a claim of full VS Code or Android Studio parity: language-server completion, refactoring, integrated debugger/breakpoints, Gradle variant management and Android emulator support remain follow-on work. Android builds/tests run in the Linux environment; installing or debugging an APK on a separate device depends on available Android tooling and device permissions. A preview server started from the IDE runs while the IDE is open and is stopped when the IDE closes.
