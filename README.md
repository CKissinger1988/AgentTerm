# AgentTerm

A native Android terminal app, built around **OpenCode**, with **OpenAI Codex CLI** available as an alternative.
You own the source: branding, signing and distribution are yours.

* Own terminal emulator (xterm-compatible, truecolor, alt screen, mouse, bracketed paste, OSC 52 clipboard, ...) and
  own PTY layer (under 200 lines of C). No third-party terminal library.
* Runs an unprivileged **Alpine Linux** inside the app using **proot** (no root needed). First launch downloads
  Alpine (about 3.5 MB, SHA-256 verified), installs Node.js, git, ripgrep, bash and the two agents.
* Tabs, a foreground service so agents keep working with the screen off, an extra-keys row (Esc/Ctrl/Alt/arrows/Fn/...),
  pinch-to-zoom, text selection, tap-to-open links with confirmation, launcher shortcuts for Codex and OpenCode.
* OpenCode is the default first agent; Codex remains available as a secondary tab.
* USB CDC-ACM and paired Bluetooth SPP serial devices can be exposed to the Linux environment through `agentterm-device`.

## Build

Requirements: Android Studio (Ladybug or newer), and via *SDK Manager*: Android SDK Platform 35,
**NDK (Side by side)** and **CMake 3.22.1**.

```
Open the AgentTerm folder in Android Studio -> let Gradle sync -> Run.
```

Command line: `./gradlew assembleRelease` (needs `ANDROID_HOME` set) -> `app/build/outputs/apk/release/`.

### Sign it with your key

```
keytool -genkeypair -v -keystore agentterm.jks -alias agentterm -keyalg RSA -keysize 4096 -validity 36500
cp keystore.properties.example keystore.properties     # then edit the 4 values
./gradlew assembleRelease
```

Without `keystore.properties`, release builds are signed with the debug key (fine for personal use).
Install with `adb install -r app/build/outputs/apk/release/app-release.apk` or copy the APK to the phone.

## First run

1. Launch. An overlay shows proot unpacking and Alpine downloading (needs internet).
2. The first terminal runs `agentterm-setup` automatically: `apk add ...`, then `npm install -g @openai/codex opencode-ai`.
   This is the slow part (a few minutes, a few hundred MB). If it fails, run `agentterm-setup` again; it is idempotent.
3. OpenCode starts by default. Use **+** to open additional OpenCode tabs, Codex, or a shell.

Authentication
* Codex: `codex login` prints a URL; tap it (or it opens through the built-in `xdg-open` after you confirm). Or export `OPENAI_API_KEY`.
* OpenCode: `opencode auth login`, or use `/connect` inside the TUI.
* Credentials live inside the Linux environment (`/root/.codex`, `/root/.local/share/opencode`). "Reset Linux environment" deletes them.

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

### What was and was not verified when this was generated

Verified in a Linux sandbox: all Kotlin compiles against the Android API 34 `android.jar`; 46 unit tests; the PTY layer
end to end (env, window size, controlling tty, SIGWINCH, exit codes); the emulator against live programs; the tar extractor against the
real Alpine 3.23 tarball (515 entries, compared with the archive's metadata) and against traversal/symlink-escape archives; the
login hooks, first-run setup script, retry logic and `xdg-open` bridge inside the real Alpine rootfs; npm package names and
Codex's config keys against upstream.

**Not verified** (no Android SDK or device was available): the Gradle/NDK build itself, and anything that needs a real phone:
proot running on your Android version, the live Alpine release-index download (the parser is tested on a sample and has a pinned
fallback), `apk`/`npm` installs inside proot, Codex/OpenCode running there, rendering fidelity and touch feel, and performance.
Expect to fix small things on first contact with a device; `adb logcat` plus the terminal output are the places to look.

## Known limitations

Kitty keyboard protocol is supported for applications that negotiate it; combining characters and emoji ZWJ sequences are
composed; no text reflow on rotation (full-screen apps redraw themselves); IME composition text is
shown only after it commits; box-drawing double lines use the font; only arm64-v8a and x86_64.
