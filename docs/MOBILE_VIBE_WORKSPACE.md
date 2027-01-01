# ClydeVibe Mobile Vibe-Coding Workspace

## Product direction

ClydeVibe is a mobile-first, DeX-primary vibe-coding environment. It is not a conventional IDE adapted to a phone. The product should make directing AI coding agents, iterating on a project, and validating the result the shortest path through the interface.

The interactive Linux CLI remains a first-class surface. OpenCode, Codex, Claude Code, Grok, Freebuff, and a plain shell must remain directly accessible. The native workspace complements the CLI; it must never replace, sandbox away, or silently hide the terminal.

## Primary DeX workspace

Design for a Galaxy phone connected to an external display, keyboard, and mouse first:

- A slim far-left activity rail for Workspace, Explorer, Search, Git, Agents, Sessions, Builds, and Extensions.
- One collapsible contextual sidebar. Explorer and Git are separate views, not simultaneous bulky panels.
- A central workspace that can show an agent conversation/task, editor, preview, diff, or task output.
- A persistent, dockable bottom terminal with multiple persistent shell/agent sessions. Terminal can expand, collapse, or split; it is never removed.
- Resizable split panes and remembered panel sizes. Mouse drag handles must have usable hit targets.
- A compact command palette (Ctrl+Shift+P) for navigation and actions. Keyboard shortcuts and context menus complement visible controls.
- Compact flat action rows and subtle selected states. Avoid raised tile grids, oversized buttons, and phone-style cards on DeX.
- A status strip for project, branch, running agent/task, changed-file count, and build/test state.

Phone layout is an adaptive presentation of the same capabilities: bottom navigation or a compact rail, full-screen panels, touch-sized controls, and a quick way back to the live terminal. It must not become a separate reduced product.

## Vibe-coding capabilities to preserve and grow

### Agent workspace
- Keep OpenCode, Codex CLI, Claude Code CLI, Grok, Freebuff, and shell as selectable agent/session types.
- Keep agent conversations and terminal sessions persistent across navigation and app backgrounding.
- Add task briefs with project context, scoped instructions, and explicit approval points.
- Support multiple concurrent sessions, agent handoff/delegation, and side-by-side result comparison where supported by the underlying CLIs.
- Show agent activity, tool/command output, changed files, and completion state without pretending the native UI can introspect capabilities the CLI does not expose.
- The agent activity timeline records local PTY process ids and whether that child was observed running. Those observations are not agent progress, command history, or completion.
- Add project-level instructions/context, reusable prompts, context compaction, and session history.
- Add checkpoints before risky agent changes and one-step restore/rollback.

### Project workspace
- Explorer, quick open, project-wide search, editor tabs, save, preview, and syntax-aware editing.
- Git status, stage/unstage, diffs, commit, branch operations, pull/push, and repository selection.
- Build/test task manager with live output, cancellation, history, and actionable failure summaries.
- Project preview with start/stop/reload and a clear route back to the terminal.
- Workspace dashboard for recent projects, recent sessions, outstanding tasks, Git state, and recent builds.

### Linux environment
- Preserve Ubuntu PRoot and existing toolchain setup.
- Add environment health checks, installed toolchain visibility, storage usage, and repair guidance.
- Add optional environment snapshots and project templates without making first-run setup heavy.
- Keep long-running CLI jobs alive through the foreground service and make their status discoverable.

### Release and safety
- Distinguish local build, CI build, test APK, and stable release.
- Show build progress, logs, artifacts, package/version metadata, and install/update progress.
- Never publish a stable release merely because main received a commit. Stable release requires explicit approval after the owner tests on real Galaxy hardware in Samsung DeX.
- CI is necessary but is not a substitute for keyboard/mouse and real-device validation.

## Merged foundation (PR #38; PR CI #422 and post-merge CI #423 passed)

- Compact, flat project actions and a collapsible activity rail with Explorer, Search, Git, Builds, Preview, Agents, and Terminal sections.
- Workspace search in the activity rail opens the project content search with the query carried into the editor.
- The bottom terminal dock attaches to the existing foreground terminal service and its live sessions. It can switch between active CLI sessions, create a shell rooted in the current project, hide without killing sessions, and resize by dragging its grip.
- Git panel actions include per-file stage/unstage, stage all, unstage all, commit, local branch switching/creation, pull, push, diffs, and checkpoints.
- DeX keyboard shortcuts include Ctrl+Shift+P (agent command center), Ctrl+P (quick open), Ctrl+S (save), Ctrl+F (find), Ctrl+B (build), Ctrl+` (terminal), and F5 (preview).
- Stable release asset preparation and publication now require a manual workflow dispatch with the explicit `publish_stable` approval input; a normal push to `main` no longer publishes a stable release.

PR #38 is merged. Post-merge CI #423 built ClydeVibe 1.0.3 debug and release APK artifacts. Real Galaxy DeX validation remains a separate owner test.

## Workspace dashboard and environment health (PR #39; merged, CI #426 passed)

- The DeX workspace opens on a dashboard showing the active project, agent profile, live session counts, Git branch/change counts, Linux environment status, and saved workspaces.
- Saved profiles can be selected directly from the dashboard to switch projects and open the native workspace.
- The Linux health check runs inside the Ubuntu PRoot environment and reports Ubuntu version, Git/GitHub CLI, Node/npm, Python, OpenCode, Codex, Claude Code, Grok, Freebuff, ClydeVibe test tooling, and available storage.
- The dashboard provides direct actions for the project IDE, agent command center, new agent session, Git refresh, Linux diagnostics, and environment settings.
- Health checks use the existing project command runner and do not replace or terminate persistent CLI sessions.

## Implementation status

1. **DeX interaction foundation and workspace shell — implemented:** compact flat actions, collapsible activity rail, command palette, keyboard shortcuts, resizable terminal dock, and adaptive phone layout.
2. **Agent workspace — implemented foundation:** persistent OpenCode, Codex, Claude, Grok, Freebuff, and shell sessions remain first-class; multi-agent dispatch sends a shared task to selected running sessions without replacing their CLI processes.
3. **Build and test manager — implemented foundation:** live output, stop/cancel, persisted run history, artifact discovery, APK package metadata, and Android installer handoff.
4. **Full Git workflow — implemented:** stage/unstage, commit, branch switching/creation, pull/push, diffs, checkpoints, GitHub PR list/create/checkout, and unresolved conflict inspection.
5. **Workspace dashboard and Linux environment — implemented foundation:** saved workspaces, live session/Git status, Ubuntu/toolchain health checks, storage visibility, offline project templates, and per-project snapshot/restore.
6. **Release safety — implemented:** stable publication requires manual workflow dispatch and explicit approval; main CI version codes increase on every build. The updater validates package identity, version code, and signing certificate and displays download/install progress.

**Remaining acceptance work:** real Samsung Galaxy hardware testing in DeX with a physical keyboard and mouse. CI is not a substitute for that test. Full Ubuntu rootfs imaging is not included; snapshots cover project files and restore into a new folder.

## Build and test history (PR #40; merged, CI #432 passed)

- The project task panel keeps the eight most recent build/test runs per project.
- Each run records its task type, start time, duration, exit code, completion status, and bounded console output.
- Run history is persisted locally and can be selected to review its output without rerunning the command.
- Stop and replacement actions are recorded as stopped/cancelled runs rather than silently disappearing.
- Existing build/test command detection and the persistent interactive terminal remain unchanged.

## GitHub pull request and conflict workflows (PR #42; merged, CI #443 passed)

- List open pull requests for the current repository and open them in GitHub.
- Check out a selected PR branch with a branch-switch confirmation.
- Create a pull request from the current branch with a title, description, and base branch.
- Detect unresolved merge-conflict files and inspect their combined diff.
- GitHub CLI operations run inside the current Ubuntu PRoot project.

## Offline project templates (PR #43; merged, CI #435 passed)

- Create empty, Node.js CLI, Python CLI, and Vite web starter projects.
- Choose the Ubuntu parent folder and project name.
- Validate the destination remains inside the Ubuntu root filesystem and refuse to overwrite existing folders.
- Save a workspace profile and open the new project in the native IDE.

## Monotonic Android version codes (PR #44; merged, CI #440 passed)

- Every merged-main CI build uses a version code derived from its GitHub Actions run number, so successive main builds are not rejected as equal-version installs.
- Test-branch builds use a separate lower version-code range.
- This does not bypass Android signing-certificate checks.

## Build artifact browser and APK install handoff (PR #45; merged, CI #448 passed)

- Discover recent APK/AAB outputs from common Gradle and distribution folders.
- Show artifact size and APK package/version metadata, copy the Ubuntu path, and hand APKs to Android's package installer.
- The installer permission is requested when needed. Android still enforces package identity and signing compatibility.

## Project snapshots and safe restore (PR #46; merged, CI #447 passed)

- Create compressed per-project snapshots that include untracked files while excluding Git metadata and common build caches.
- Browse snapshots and restore one into a new sibling folder.
- The original project is not overwritten; the restored copy can be opened directly in the IDE.
- These are project snapshots, not full Ubuntu rootfs images.

## Signing and update limitation

Persistent test and stable signing secrets remain intentionally unconfigured. CI therefore uses an ephemeral debug signing key for APK artifacts. Android requires the installed and incoming APKs to have compatible signing certificates; a new CI APK signed with a different ephemeral key cannot update an existing installation in place. The app updater rejects a mismatched signer rather than bypassing Android's check. Do not uninstall an existing installation unless its Ubuntu projects and data have been backed up.

## Acceptance criteria

- On a Galaxy device in DeX, all core navigation and actions work with a physical keyboard and mouse.
- The terminal can remain visible while browsing files, reviewing agent changes, or checking build output.
- Opening the native editor never terminates or replaces a running CLI/agent session.
- Users can return to an active CLI session in one action from every major workspace.
- No essential vibe-coding feature is removed merely to make the UI look like a conventional IDE.
- Layouts are compact and information-dense on DeX, while phone mode remains usable without horizontal overflow.
- CI builds and unit tests pass; final acceptance still requires owner testing on actual Galaxy hardware.

## Multi-agent dispatch (PR #41; merged, CI #431 passed)

- The AI command center can open a multi-agent dispatch panel.
- Select one or more currently running OpenCode, Codex, Claude, Grok, or Freebuff sessions and send them the same task prompt.
- Start additional persistent agent sessions directly from the dispatch panel.
- Dispatch uses each existing terminal session; it does not replace, close, or merge their independent contexts.
- Session tabs remain the place to inspect and compare each agent's output.



## Editor tab navigation and safe close (PR #81; merged, CI #602 passed)

- Ctrl+Tab and Ctrl+Shift+Tab cycle through open editor tabs without closing or replacing terminal/agent sessions.
- Ctrl+W closes the active editor tab; Ctrl+Shift+W returns from the IDE to the terminal workspace.
- Closing a modified active tab offers Save and close, Discard, or Cancel.
- Closing other tabs preserves the selected tab and prompts before discarding unsaved edits in the active tab.
- The command palette exposes close-tab and next/previous-tab actions for touch and keyboard users.

- Create new text/source files from the IDE toolbar, command palette, or menu using project-relative paths. Creation rejects absolute paths, traversal, unsupported file types, missing parent folders, and existing files.


## Android device test bridge (PR #82; implementation in review)

- The `clydevibe-android device` CLI exposes explicit ADB pairing/connection, device listing and target selection.
- APK install and app launch require one selected, authorized, online device; the bridge does not silently choose a target.
- Device capture stores a bounded logcat snapshot and screenshot in `.clydevibe/device-tests/`, with per-project history. Capture files are ignored by Git by default because logs may contain sensitive app data.
- This is a CLI foundation. A native in-IDE device panel, live logcat and screenshot/history viewer remain follow-on work.
