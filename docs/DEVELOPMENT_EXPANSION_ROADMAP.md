# ClydeVibe development expansion roadmap

This roadmap defines the capability program for ClydeVibe, a mobile-first AI development workstation with Samsung DeX as its primary desktop operating mode.

## Non-negotiable product constraints

- Keep the interactive Linux CLI terminal first-class and persistent.
- Keep OpenCode, Codex, Claude Code CLI, and ordinary shell sessions available as native sessions.
- Native project tools complement the CLI; they must not silently replace, terminate, or hide an agent's terminal.
- Keep the phone experience usable while exposing richer resizable, keyboard-and-mouse workflows in DeX.
- Use compact, low-profile controls, a slim activity rail, and collapsible panels. Avoid oversized tile/button interfaces.
- Destructive actions require confirmation. Agent work should be isolated where practical and reviewable before merge.
- A green CI build is not hardware release approval. The user must test on actual Galaxy hardware in DeX with keyboard and mouse before stable publication.

## Delivery phases and status

### Phase 1 — Agent Operations Center
**Implemented baseline**
- Live list of persistent OpenCode, Codex, and Claude Code sessions owned by TerminalService.
- Start additional agents without replacing the active terminal; switch to a selected session; close an individual session with confirmation.
- Multi-agent dispatch remains available.
- Named workspace groups, custom workspace catalog persistence, and per-project panel/split layout restoration.
- Command palette entry points for common project and agent actions.

**Remaining:** richer per-agent activity events, task state, elapsed time, and independent review.

### Phase 2 — Persistent terminal workspaces
**Partially implemented**
- Named terminal workspace groups and a persisted workspace-name catalog.
- Session metadata includes workspace assignment and working directory.
- The terminal remains a first-class interactive surface.

**Remaining:** durable per-session assignment restoration, split terminal panes with independent PTYs, background process inventory, reconnect/stop controls, output search, bookmarks, and export. Running PTY processes are not claimed to survive app-process death.

### Phase 3 — DeX workspace system
**Foundation implemented**
- Compact activity rail/collapsible panels, editor workspace, terminal dock, split workspace, command palette, and keyboard shortcuts.
- Per-project panel selection, split state, and split ratio persistence.
- Narrow phone and wide-layout policies.

**Remaining:** fully resizable persisted panels, configurable keybindings, richer mouse context menus, and systematic Galaxy DeX acceptance testing.

### Phase 4 — Project intelligence and autonomous debugging
**Project intelligence baseline implemented**
- Project stack/build-system and language detection with bounded read-only scanning.
- Supported manifest discovery and declared dependency parsing for npm, Python, Rust, Go, and Gradle projects.
- Conventional entry-point detection and a Project Intelligence panel.
- Manifest reads are capped; project code is not executed during analysis.

**Remaining:** searchable project map and execution paths, refreshable dated agent context, bug triage from logs and test failures, reproduction/regression workflows, approval-before-apply repair loops, and independent review.

### Phase 5 — Android device bridge and visual debugging
**Not implemented**
- ADB device discovery and explicit device selection.
- Install/launch test APKs, collect logcat, capture screenshots, and retain per-device test history.
- Clear capability/permission checks; no silent device-side changes.

### Phase 6 — Development workbenches
**Partially implemented**
- Existing project build/test task runner, Git changes/diff view, preview, and artifact history.
- Project dependency declarations are visible through Project Intelligence.

**Remaining:** HTTP/API collections and environments, SQLite/database browsing with read-only defaults, dependency/toolchain manager, Linux environment doctor, and richer preview-to-editor workflow.

### Phase 7 — Checkpoints and isolated agent work
**Partially implemented**
- Existing Git checkpoints and restore entry points.
- Isolated Git worktree creation, listing, agent launch in a selected worktree, and safe removal.
- Worktree removal refuses active sessions and relies on Git's dirty-worktree protection; it does not force-delete user changes.
- Agent launch validates canonical working directories remain inside the Ubuntu rootfs.

**Remaining:** diff review and guided branch integration/merge, conflict workflow, richer snapshot metadata, and restore previews.

### Phase 8 — Workflow automation and release laboratory
**Partially implemented**
- Existing build/test task history and APK artifact handling.
- CI creates test-signed debug/release-variant APK artifacts and verifies ARM64 runtime packaging.

**Remaining:** visual workflow recipes and triggers, manual approval gates, APK metadata/signature/version comparison, artifact history improvements, install/test result capture, and release-channel controls. Stable signing and publication remain disabled until configured and explicitly approved.

### Phase 9 — Remote development
**Not implemented**
- Optional remote Linux environments over SSH with secure credential handling.
- Explicit local/remote session distinction and continued local PRoot operation when offline.

### Phase 10 — Voice coding and “Hey Clyde”
**Implemented foundation**
- Push-to-talk dictation in terminal and source editor using Android's selected recognition provider.
- Opt-in foreground wake listener for “Hey Clyde”, with visible ongoing microphone notification and stop action.
- Uses Android on-device speech recognition when available, otherwise the configured speech-recognition provider with offline preference; this is an app-local listener, not a replacement for Google Assistant's system hotword.
- Allow-listed voice routing for IDE navigation, OBD workbench, external devices, settings, shortcuts, and new OpenCode/Codex/Claude/Shell sessions.
- Build/test speech routes open the reviewable project workbench; they do not execute a build without user interaction.
- Unrecognized speech remains editable dictation; it is never silently executed as a shell command.
- Wake listener can pause while the user dictates a full command and resume afterward.

**Remaining:** richer command coverage across every IDE panel and Git operation, streaming partial command UX, spoken agent responses, language/provider settings, robust wake-word model with offline guarantee, wake receiver coverage in every screen, and Galaxy battery/DeX acceptance testing.

### Phase 12 — OBD / OBD-II vehicle workbench
**Implemented foundation**
- Reuses the existing USB serial, Bluetooth SPP, and supported BLE UART adapter transports.
- Exclusive OBD command channel prevents a terminal bridge client from consuming diagnostic responses at the same time.
- ELM327 initialization and protocol auto-detection.
- Standard Mode 01 live-data reads for load, coolant temperature, intake pressure, RPM, speed, intake temperature, and throttle position.
- Mode 09 VIN identification, Mode 01 MIL/readiness status, Mode 03 stored, Mode 07 pending, and Mode 0A permanent trouble-code reads.
- Mode 04 clear request behind explicit confirmation.
- Periodic live-data recording with CSV export and voice actions for common diagnostics.
- Parser regression tests for PID values, VIN, readiness, and P/C/B/U trouble-code families.

**Implemented next slice**
- VIN identification, MIL/readiness status, stored/pending/permanent DTC reads.
- CSV live-data logging with Android share export and voice start/stop controls.
- Read-only calibration image import, SHA-256/header inspection, byte-level comparison, and report export.

**Remaining:** supported PID discovery, freeze-frame, richer readiness monitor decoding, live graphing, service/actuator tests, manufacturer-specific profiles, trusted map definitions and visualization/editing, ECU/TCU programming adapters, verified checksums, backup/restore/recovery and stable-power interlocks. ECU flashing is not a generic ELM327 feature; it requires validated vehicle-specific protocols and compatible hardware. No emissions or safety-system defeat workflows.

### Phase 11 — Native Android app development
**Foundation implemented**
- Kotlin Android starter project from the New Project picker, including Gradle Kotlin DSL, Android Gradle Plugin, manifest, launcher Activity, AndroidX and SDK configuration.
- Android toolchain doctor/install helper and IDE build-task integration.
- Local Gradle APK assembly where host-compatible SDK binaries exist.
- GitHub Actions Android build workflow and remote-build helper for ARM64 devices where x86_64-only Android SDK binaries cannot run inside PRoot.
- APKs downloaded into project artifacts and installed through Android's package installer.

**Remaining:** dedicated ADB/device discovery, one-click install/launch, logcat, screenshots, device test history, AAB/signing configuration, and app-run/debug feedback loop.

## Next implementation priorities

1. Worktree review and integration: inspect branch diff/stat, verify the current checkout is clean, confirm target branch, require explicit merge confirmation, and surface conflicts without automatic resolution.
2. Autonomous debugging: connect build/test failures and logs to an agent-assisted diagnose → propose fix → review → apply → rerun loop. No silent destructive edits.
3. Persistent terminal layout: independent split PTYs, durable session metadata, and safe reconnect/stop behavior.
4. Environment and dependency workbench, then API/database tools.
5. Voice command expansion and wake listener validation across every screen.
6. OBD-II workbench expansion: vehicle discovery, data logging, freeze-frame, calibration files, and safe vendor-specific programming adapters.
7. Device bridge, automation, Release Lab, and remote development.

## Validation gates

For every implementation slice:
1. Kotlin/unit tests and Android build pass.
2. Shell helpers and embedded provisioning scripts pass their existing checks.
3. ARM64 runtime packaging verification passes.
4. UI is checked in narrow phone layout and wide DeX layout.
5. Actual Galaxy + DeX keyboard/mouse testing is performed by the user before release acceptance.

A phase is not complete merely because its documentation or UI entry point exists. Each feature must have working behavior, regression coverage where practical, and clear failure states. CI success is not a substitute for physical-device acceptance.
