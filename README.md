# ClydeVibe

A native Android terminal app, built around **OpenCode**, with **OpenAI Codex CLI**, **Claude Code**, **Grok**, and **Freebuff** available as additional agent sessions.
You own the source: branding, signing and distribution are yours.

* Own terminal emulator (xterm-compatible, truecolor, alt screen, mouse, bracketed paste, OSC 52 clipboard, ...) and
  own PTY layer (under 200 lines of C). No third-party terminal library.
* Runs an unprivileged **Ubuntu 24.04 LTS ARM64/AMD64** userland inside the app using **PRoot** (no Android root needed). First launch downloads
  the official Ubuntu Base archive (about 30 MB, SHA-256 verified), then provisions a mobile developer toolchain and OpenCode, Codex and Claude Code.
* Tabs, a foreground service so agents keep working with the screen off, an extra-keys row (Esc/Ctrl/Alt/arrows/Fn/...),
  pinch-to-zoom, text selection, tap-to-open links with confirmation, launcher shortcuts for Codex, OpenCode, Grok, and Freebuff. Claude Code and a plain shell are started from the in-app new-session menu.
* Mouse-over tooltips for terminal controls, extra keys, IDE actions, and desktop controls in DeX.
* OpenCode is the default first agent; Codex, Claude Code, Grok, Freebuff, and a plain shell remain available as other tabs.
* USB CDC-ACM and paired Bluetooth SPP serial devices can be exposed to the Linux environment through `clydevibe-device`.

## Build

Requirements: Android Studio (Ladybug or newer), and via *SDK Manager*: Android SDK Platform 35,
**NDK (Side by side)** and **CMake 3.22.1**.

```
Open the ClydeVibe folder in Android Studio -> let Gradle sync -> Run.
```

Command line: `./gradlew assembleRelease` (needs `ANDROID_HOME` set) -> `app/build/outputs/apk/release/`.

### Sign it with your key

```
keytool -genkeypair -v -keystore clydevibe.jks -alias clydevibe -keyalg RSA -keysize 4096 -validity 36500
cp keystore.properties.example keystore.properties     # then edit the 4 values
./gradlew assembleRelease
```

Without `keystore.properties`, local release builds use the local debug key and can only update an install signed by that same key. All development builds are **Alpha**. CI publishes signed Alpha prereleases when the persistent test-signing secrets are configured. Stable publication is a separate explicitly requested workflow and requires these Actions secrets: `CLYDEVIBE_KEYSTORE_BASE64`, `CLYDEVIBE_KEYSTORE_PASSWORD`, `CLYDEVIBE_KEY_ALIAS`, and `CLYDEVIBE_KEY_PASSWORD`. Keep the keystore and its passwords backed up; Android requires the same signing key for in-place app updates.
Install with `adb install -r app/build/outputs/apk/release/app-release.apk` or copy the APK to the phone.

## First run

1. Launch. An overlay shows PRoot unpacking and Ubuntu Base downloading (needs internet).
2. The first terminal runs `clydevibe-setup` automatically. It installs core terminal, Git, Node.js, Python, native build and quality tools, then provisions Codex, Claude Code and OpenCode 2.
3. OpenCode starts by default. Use **+** to open additional OpenCode, Codex, Claude Code, Grok, or Freebuff tabs, or a shell. Grok and Freebuff require separate CLI installation.

## Developer workspace

Install optional stacks inside Ubuntu/PRoot:

```sh
clydevibe-tools list
clydevibe-tools install core       # GitHub CLI, lazygit, editors, tmux and search tools
clydevibe-tools install web        # pnpm, TypeScript and Vite
clydevibe-tools install python     # isolated Python tooling and uv
clydevibe-tools install native     # GCC, Clang, CMake, Ninja and GDB
clydevibe-tools install go
clydevibe-tools install rust
clydevibe-tools install java       # OpenJDK 21 and Gradle
clydevibe-tools install database   # SQLite and database clients
clydevibe-tools install mcp        # Node/Python MCP runtimes and uv
clydevibe-tools update

# Detect, build and test the project in the current directory
clydevibe-test detect
clydevibe-test doctor
clydevibe-test test
clydevibe-test build

# Create and manage opt-in project extensions
clydevibe-plugin create release-check
clydevibe-plugin list
clydevibe-plugin enable release-check
clydevibe-plugin run release-check help
clydevibe-plugin disable release-check
```

Profiles are optional to control first-run size and storage. Package availability follows the Ubuntu 24.04 repositories and the optional toolchain sources configured by ClydeVibe. Android SDK/NDK, Flutter, Kubernetes clusters and container daemons are not assumed to run locally in PRoot.

### On-device project testing

Open **Settings → Developer workspace → On-device project testing** from a saved project profile, or run `clydevibe-test` in that project's directory. The helper detects Node.js, Python, Go, Rust, Gradle, Maven and CMake projects, provides a toolchain check, and offers explicit `test` and `build` actions. Use `clydevibe-test run "your command"` for a custom command; it displays the command and requires typing `RUN` before execution. Results and compiler/test output stay in the terminal so the AI agent can inspect failures and help fix them.

This is local execution inside the app's Ubuntu/PRoot Linux environment, not an Android emulator or a full hardware-device farm. Android app builds may need an Android SDK/NDK and remote build host; Docker/Podman daemons, privileged containers and kernel-dependent integration tests are not assumed to work inside PRoot. Native compilation and test feasibility depend on the installed toolchain, device architecture, memory and available storage.

**Update everything now** upgrades Ubuntu packages, updates Codex only when npm reports a newer version, and refreshes Claude Code and OpenCode. ClydeVibe checks the latest published GitHub release and only downloads an APK with a higher version; Android still asks you to confirm installation. Alpha APK versions include their Android version code. The Alpha updater only selects newer Alpha prereleases and never falls back to stable releases; stable builds use the stable channel. A different signer still requires a separately approved installation migration.

### Reusable project tool profiles

Save named tool-pack selections in the Linux environment and link them to a project so its required toolchain can be restored later. Profiles are stored under `~/.local/share/clydevibe/profiles` and the current project link lives at `.clydevibe/profile`:

```
clydevibe-profile save mobile-web web,native
clydevibe-profile list
clydevibe-profile show
clydevibe-profile apply mobile-web
clydevibe-profile delete mobile-web
```

Supported packs are the same as `clydevibe-tools install`: `core`, `lazygit`, `web`, `python`, `native`, `go`, `rust`, `java`, `database`, `mcp`, `llama` and `cloud`. Profiles contain only tool-pack names; API keys and credentials are never stored. `apply` installs the selected packs explicitly and links the current project; `delete` removes the saved template without changing existing project links. Open **Settings → Developer workspace → Project profiles** for a shortcut. These reusable tool profiles are separate from the Android-side **Agent profiles & instructions** that remember an agent, project folder, model and `AGENTS.md` instructions. A saved model is passed to OpenCode, Codex, and Claude Code. Choose Grok and Freebuff models inside their CLIs. Profile launch preserves user-authored instruction text outside complete managed blocks and refuses linked or malformed instruction files.

### Plugins and extensions

ClydeVibe provides an opt-in local shell-extension manager. Create an extension with `clydevibe-plugin create NAME`, or install a local extension directory containing `plugin.sh` with `clydevibe-plugin install /path/to/extension`. Review the source before enabling it. Extensions install disabled, do not run at startup, and execute only when explicitly invoked with `clydevibe-plugin run NAME [ARGS...]`. They can be disabled or removed from the manager. Custom extension code runs with the Linux environment user's privileges (root inside PRoot) and can access files available to that environment; this is not a security sandbox. Do not install untrusted extensions or store secrets in extension code.

For richer integrations, ClydeVibe's existing MCP and agent-skill support remains available: MCP servers expose tools to compatible agents, while skill files provide reusable workflows and instructions. These are distinct from ClydeVibe shell extensions.

## Local and remote LLMs

ClydeVibe supports OpenAI-compatible inference endpoints, including LM Studio's desktop server and llama.cpp:

```sh
# On the desktop, enable LM Studio's local server and note its LAN address.
clydevibe-llm connect http://192.168.1.50:1234/v1 YOUR_API_KEY
clydevibe-llm status

# Optional on-device CPU inference (builds llama.cpp; requires substantial storage/RAM).
clydevibe-tools install llama
clydevibe-llm serve /sdcard/Download/model.gguf 8080
```

LM Studio is a desktop application; ClydeVibe connects to its server over a reachable network and does not claim the desktop app itself runs on Android. The llama.cpp profile builds a generic ARM64 CPU server with native CPU tuning disabled. Model size, context length, speed and feasibility depend on each phone's RAM, thermals and storage. GPU acceleration is not assumed. Local inference listens on 127.0.0.1 by default.

Use `clydevibe-llm` for help and endpoint status. Configure the resulting OpenAI-compatible base URL and key in the model-provider settings of the agent you are running. The example below is for OpenCode. Never commit API keys into project configuration.

Example OpenCode provider entry (merge it into your existing `opencode.json`, replacing the model ID and URL):

```json
{
  "$schema": "https://opencode.ai/config.json",
  "provider": {
    "clydevibe-local": {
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
  "model": "clydevibe-local/your-model-id"
}
```

For Codex, merge a provider section into `~/.codex/config.toml`:

```toml
model_provider = "clydevibe-local"
[model_providers.clydevibe-local]
name = "ClydeVibe local / LM Studio"
base_url = "http://127.0.0.1:8080/v1"
wire_api = "responses"
requires_openai_auth = false
```

For LM Studio, replace the URL with its reachable desktop address and select the model ID reported by its `/v1/models` endpoint. Preserve existing provider entries and model settings.

## Cloud storage setup and project backups

Open **Settings → Developer workspace → Cloud connections & storage** to start the guided setup. ClydeVibe installs rclone on demand, opens its secure provider wizard, then lets you test the connection and optionally back up the current project. Supported backends include Google Drive, OneDrive, Dropbox, S3-compatible storage, Backblaze B2, WebDAV and SFTP.

```sh
clydevibe-cloud wizard
clydevibe-cloud status
clydevibe-cloud backup drive:ClydeVibe/my-project
clydevibe-cloud restore drive:ClydeVibe/my-project
```

The backup command copies the current project without deleting cloud files. Restore asks for confirmation and copies into the current folder; same-named files may be overwritten. `sync` is intentionally separate and requires typing `SYNC` because it can delete destination files. Credentials are stored in rclone's private config. Use `clydevibe-cloud encrypt-config` to protect that config with a password. Grant ClydeVibe Android shared-storage access before using `/sdcard` paths.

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

## Agent activity timeline

Agent Operations includes a metadata-only activity timeline. Each event can show the local PTY child process id and whether that child was observed running. Those fields are local process observations. They do not record commands or terminal output, and they do not prove that an agent processed a task or finished work.

## Mobile vibe-coding command center

Tap the **✦** button in the terminal toolbar while an OpenCode, Codex, Claude Code, Grok, or Freebuff session is active. Choose a ready-made prompt for feature planning, implementation, debugging, code review, regression tests or project explanation. Review and customize the prompt before sending it. ClydeVibe pastes the complete multi-line prompt into the active agent session; it does not silently submit tasks or run them in the background.

## Agent handoffs in Alpha

For development coordination see [AGENT_HANDOFF.md](AGENT_HANDOFF.md).

Open **Agent Operations → Handoff order** to choose which agents can receive a task. Use the arrows to reorder them, then select **Save**. Suggestions start after the current agent and wrap to the top. **Pause handoffs** keeps the saved order. **Reset** restores the default selection when you save.

1. Check the workspace changes and stop any work that could conflict with the next agent.
2. Open the session menu for an unfinished task and select **Review with another agent**. Use **Set / edit task** first if the session has no task.
3. Choose a destination, remove sensitive details, then select **Preview**. This saves a local checkpoint. Review the displayed text before selecting **Open tab**.

The new tab starts in the source session’s launch directory and workspace. ClydeVibe saves the reviewed text as local **Needs review** metadata. The original session stays open. You decide what to send to the new CLI. Automatic quota switching and retry are still under development.

Open **Agent Operations Center → Recent handoffs** to review locally recorded approval, tab creation, tab launch failure, linked review and quota-cooldown outcomes from the private activity journal. A created tab does not establish CLI authentication, task execution or successful recovery. The journal holds bounded metadata only: no prompts, commands, terminal output, paths or task text.

Use **Agent Operations Center → Provider status** to refresh local command presence, package metadata version where known, and ELF-header compatibility. The panel does not execute the CLI, access credentials, or test sign-in, live connectivity or quota. Native provider sign-in is always explicit.

Grok and FreeBuff require their CLIs inside ClydeVibe’s Ubuntu environment. They are optional and skipped by default. Choose the model inside each CLI. First-run setup and the profile editor reject model text for agent types that do not accept a `--model` flag (Grok, FreeBuff and Shell) rather than silently dropping it. Installation, sign-in and end-to-end operation on Galaxy and DeX still need verification.

## Workflow recipes and review reminders

Open **IDE → ⋮ → Workflow recipes** to build a named, manually started sequence of `build`, `test` and Android bundle tasks. Steps stop on a nonzero or unknown exit, cancellation, or unsaved editor changes. Enable approval gates to confirm each later step in the foreground.

A recipe can also carry a review-only reminder: a one-shot time (1 minute to 7 days) or a definitive standalone build-success, test-failure or task-failure event. Scheduled reminders post a private Android notification at the due time, including when the project is closed, and restore after reboot, package replacement, clock, timezone or exact-alarm permission changes. Delivery is inexact by default, needs notification permission, and can be delayed by Doze and battery optimization. Open **Workflow recipes → Review reminder → About → Timing → Use exact** to request exact timing when Android allows it; Android 12 and newer can require special exact-alarm access, and reminders fall back to inexact delivery when access is denied or unavailable. Android force-stop clears pending alarms until ClydeVibe starts again. Event reminders are highlighted while the project is open. **Dismiss reminder** in the notification clears that one-shot schedule. Reminders never start a build, test, workflow step, repair or reproduction automatically.

## Reviewed Gradle release signing for your Android project

Open **IDE → ⋮ → Release signing config** (or the command palette entry **Configure reviewed Android release signing**) to prepare release signing for an `app` module with `app/build.gradle` or `app/build.gradle.kts`. ClydeVibe validates the key alias and absolute keystore path, then shows the exact new shared `app/clydevibe-signing.gradle` script (applied by either Gradle DSL) and the one apply line to append to the build file. After confirmation it creates the script without overwrite and appends the line only if the build file is unchanged since inspection. Existing `signingConfig`/`signingConfigs`, an existing script file, symbolic links, ambiguous Groovy + Kotlin build files, missing `android { }` blocks and changed files are refused. Both passwords are read only from `CLYDEVIBE_SIGNING_STORE_PASSWORD` and `CLYDEVIBE_SIGNING_KEY_PASSWORD` environment variables in the Linux environment; the keystore path and alias can also be overridden with `CLYDEVIBE_SIGNING_STORE_FILE` and `CLYDEVIBE_SIGNING_KEY_ALIAS`. Release tasks fail early when signing is not ready. No password is written to project files, no release build is run, and ClydeVibe's own release signing is not changed.

## Release Lab and signing-key rotation proof

Open **IDE → ⋮ → Release Lab** to inspect or compare discovered APKs, record user-reported test outcomes, run installed-SDK `apksigner` verification on a digest-matched temporary copy, or open **Signing lineage report → Verify rotation proof**.

Proof-of-rotation verification reads the APK Signing Block v2/v3/v3.1 signers and the v3/v3.1 proof-of-rotation attribute, then checks each child certificate against the parent certificate's public key. It verifies SDK-targeted rotation across blocks: the v3 signer's rotation-min-sdk-version must match the v3.1 signer's minimum SDK without overlap, every v3/v3.1 signer must match the lineage, and the legacy v2/v3 signer must belong to the same lineage. The Android-reported signer fingerprints bind to the matching verified v2, v3 or v3.1 block signer, so older platforms that select an ancestor key are covered. It rejects conflicting block lineages, malformed rotation attributes, a legacy signer outside the lineage, and malformed, duplicate, changed or tampered lineage evidence. The result is bound to the reviewed SHA-256 before and after reading. v2-only, single-key and absent-attribute APKs report no lineage without claiming the signing key was never rotated; more than one signer inside a single v2/v3/v3.1 block reports unsupported. Verification does not run the APK content signature check, prove signer trust or establish update eligibility.

The lineage check does not by itself verify the APK content signature, `apksigner` validity, signing-key trust, installation eligibility or release approval. Run **Verify APK signature** separately, or open **APK actions → Combined signature + lineage report** to run both checks for the same reviewed SHA-256 and show one assessment with observed reference comparisons. The combined report separates signature-and-lineage success, signature-only success with no lineage, lineage-only success when `apksigner` failed, signer mismatch, invalid or changed lineage, and unverified evidence. Passing both checks still does not prove signer trust, guarantee Android update acceptance, or authorize publication; treat all results as reviewed evidence, not hardware acceptance.

The Android panel's **Install APK** action also inspects the exact in-project APK and asks for confirmation of the path, package, SHA-256 and selected serial before running `clydevibe-android device install-reviewed` on a private digest-matched temporary copy. Its exit status is recorded in Release Lab history as automated install-command evidence, separate from user reports and smoke-command evidence. It does not launch the app, capture a screenshot or logcat, or prove runtime or hardware acceptance.

## Safe Git checkpoints for AI coding

ClydeVibe includes a small Git safety helper for preserving work before an AI agent makes changes:

```sh
clydevibe-git status
clydevibe-git checkpoint "Before implementing settings"
clydevibe-git diff
clydevibe-git history
clydevibe-git restore
```

A checkpoint stores tracked and untracked changes in Git stash and leaves the working tree clean for the agent. Restore asks for confirmation and reapplies the latest ClydeVibe checkpoint without deleting the saved snapshot. It can produce normal Git merge conflicts if the project has changed since the checkpoint; resolve those with Git as usual. The helper never commits, resets, or force-overwrites project history.

## Agent context compaction

Open **Settings → AI context → Compact active agent chat** while an OpenCode, Codex, Claude Code, Grok, or Freebuff session is active. ClydeVibe sends the agent's native `/compact` command, asking it to summarize older conversation history and continue with a smaller context. You can also type `/compact` directly in those agents. Compaction is handled by the agent itself; it does not change the model's context-window size or guarantee a fixed token reduction. Agent-native automatic compaction remains responsible for handling context limits during long sessions.

## MCP servers and agent skills

```sh
clydevibe-tools install mcp
clydevibe-mcp init
clydevibe-mcp list
codex mcp add my-server -- npx -y @modelcontextprotocol/server-filesystem /path/to/workspace
grok mcp add my-server -- npx -y @modelcontextprotocol/server-filesystem /path/to/workspace

clydevibe-skill create release-checklist
clydevibe-skill list
```

MCP servers are user-selected processes, not blindly enabled by ClydeVibe. Review server source and requested filesystem/network permissions before connecting them. Keep secrets in environment variables and out of Git. Codex uses `codex mcp` or `~/.codex/config.toml`. Grok uses `grok mcp` and stores user MCP configuration in `/root/.grok/config.toml`. OpenCode uses `opencode.json`. Freebuff can load repository `mcp.json` and `.agents` files; review repository instructions and MCP permissions before granting trust. ClydeVibe does not enable any MCP server automatically. Skills are scaffolded into both project-local `.agents/skills/NAME/SKILL.md` and `.opencode/skills/NAME/SKILL.md` directories. The `.agents` copy is the shared skill location; the `.opencode` copy is for OpenCode.

App updates refresh the Android PRoot runtime while preserving the Ubuntu userland, projects, home files, agent credentials, and workspace settings. Required developer workspace upgrades run inside the existing Ubuntu environment; project-built binaries may need to be rebuilt. If a workspace upgrade is interrupted, run `clydevibe-migrate` again.

## Authentication

- Codex: `codex login` prints a URL; tap it (or use the built-in URL confirmation). Or configure an API key.
- OpenCode: `opencode auth login`, or use `/connect` inside the TUI.
- Claude Code: complete sign-in inside the Claude Code session.
- Grok: the first launch opens a browser sign-in. On a headless or remote display, run `grok login --device-auth`. An `XAI_API_KEY` from the xAI console can also be exported for non-interactive use. Grok stores its home under `/root/.grok`.
- Freebuff: run `freebuff login`. Choose a model inside Freebuff with `/model`. Freebuff is a third-party service; review its current documentation and privacy policy before signing in.
- Credentials live inside the Linux environment. "Reset Linux environment" deletes them.

Update the agents later with `clydevibe-update`.

Voice commands that open a new session include `new grok`, `new grok session`, `open grok`, `new freebuff`, `new freebuff session`, and `open freebuff`, alongside the existing OpenCode, Codex, Claude, and shell phrases. Navigation-only phrases include `open task board`, `open task inbox`, `show provider status`, and `open failover rehearsal`. They open the corresponding review panels without launching providers, submitting tasks, or running checks; refresh and preparation require user interaction.

## Using it

| Action | How |
|---|---|
| Scroll history | Drag. In full-screen apps with mouse reporting the drag sends wheel events; otherwise it sends arrow keys |
| Select + copy | Long-press (selects a word), drag to extend, tap **Copy** |
| Paste | Selection menu, the **PASTE** key, the ⋮ menu, or Ctrl+Shift+V on a hardware keyboard |
| Font size | Pinch, or Settings → Appearance |
| Newline without sending | **⏎ nl** key (Ctrl+J), or Shift+Enter on a hardware keyboard. Agent CLIs that support it treat this as "insert newline" |
| Open a link | Tap it, confirm the dialog |
| Close a tab | Long-press the tab, or `exit` |
| Settings | Tap **⋮ → Settings** for appearance, terminal, Linux, agent, device and app preferences. |
| Quit everything | Notification -> **Exit** |

## Cloud connections and storage

ClydeVibe provides **rclone** for cloud storage from the Android ARM64 Linux environment. It is installed on demand the first time you open Cloud connections, keeping the default Linux install smaller.
Open **⋮ → Settings → Developer workspace → Cloud connections & storage**, or run
`clydevibe-cloud help` in a terminal.

You can also install it manually with `clydevibe-cloud setup` or `clydevibe-tools install cloud`.

Connect a provider with `clydevibe-cloud connect` (the full interactive `rclone config`
wizard). Rclone supports Google Drive, Microsoft OneDrive, Dropbox, S3-compatible storage,
Backblaze B2, WebDAV, SFTP, and many other providers. The provider's own sign-in or
credential flow is used; ClydeVibe does not proxy cloud credentials.

Common operations:

```sh
clydevibe-cloud remotes
clydevibe-cloud ls gdrive:
clydevibe-cloud copy /root/projects/app gdrive:Backups/app
clydevibe-cloud copy gdrive:Shared /sdcard/Shared
clydevibe-cloud about gdrive:
clydevibe-cloud check /root/projects/app gdrive:Backups/app
clydevibe-cloud sync /root/projects/app gdrive:Backups/app
```

Run `clydevibe-cloud encrypt-config` to protect the saved rclone connection file with a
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
* `clydevibe-device` is a raw serial stream on localhost port 35001. USB drivers cover common FTDI, CP210x, CH34x,
  PL2303, CDC-ACM, and related chipsets. Bluetooth supports SPP and BLE UART-style adapters using Nordic UART,
  HM-10/FFE0, or compatible write/notify characteristics.
  Proprietary BLE adapters without a UART-like GATT service are not supported. The bridge does not interpret OBD-II
  protocols; use your own client and take care not to send commands that could affect vehicle operation.
* `clydevibe-obd` sends the standard adapter setup commands and queries supported OBD-II PIDs (`0100`); it does not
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
2. `applicationId` and `namespace` in `app/build.gradle.kts`. If you change the application ID, also change
   `targetPackage` and `targetClass` in `res/xml/shortcuts.xml`.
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
