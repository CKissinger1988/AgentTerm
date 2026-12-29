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

### Phase 10 — Voice coding
**Implemented baseline**
- Microphone action in the terminal and native source-editor toolbars.
- Android's configured speech-recognition service, including Google Speech Services when selected by the device.
- Dictation inserts at the terminal/editor cursor; terminal text is never auto-executed and editor text is not auto-saved.
- Compact DeX-friendly access and keyboard shortcut.

**Remaining:** streaming dictation, voice command routing (navigate/build/test/explain), optional spoken agent responses, and user-configurable recognition/language preferences.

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
5. Device bridge, automation, Release Lab, and remote development.

## Validation gates

For every implementation slice:
1. Kotlin/unit tests and Android build pass.
2. Shell helpers and embedded provisioning scripts pass their existing checks.
3. ARM64 runtime packaging verification passes.
4. UI is checked in narrow phone layout and wide DeX layout.
5. Actual Galaxy + DeX keyboard/mouse testing is performed by the user before release acceptance.

A phase is not complete merely because its documentation or UI entry point exists. Each feature must have working behavior, regression coverage where practical, and clear failure states. CI success is not a substitute for physical-device acceptance.
