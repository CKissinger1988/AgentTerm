# ClydeVibe Mobile Vibe-Coding Workspace

## Product direction

ClydeVibe is a mobile-first, DeX-primary vibe-coding environment. It is not a conventional IDE adapted to a phone. The product should make directing AI coding agents, iterating on a project, and validating the result the shortest path through the interface.

The interactive Linux CLI remains a first-class surface. OpenCode, Codex, Claude Code, and a plain shell must remain directly accessible. The native workspace complements the CLI; it must never replace, sandbox away, or silently hide the terminal.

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
- Keep OpenCode, Codex CLI, Claude Code CLI, and shell as selectable agent/session types.
- Keep agent conversations and terminal sessions persistent across navigation and app backgrounding.
- Add task briefs with project context, scoped instructions, and explicit approval points.
- Support multiple concurrent sessions, agent handoff/delegation, and side-by-side result comparison where supported by the underlying CLIs.
- Show agent activity, tool/command output, changed files, and completion state without pretending the native UI can introspect capabilities the CLI does not expose.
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

## Workspace dashboard and environment health (PR #39; validation pending)

- The DeX workspace opens on a dashboard showing the active project, agent profile, live session counts, Git branch/change counts, Linux environment status, and saved workspaces.
- Saved profiles can be selected directly from the dashboard to switch projects and open the native workspace.
- The Linux health check runs inside the Ubuntu PRoot environment and reports Ubuntu version, Git/GitHub CLI, Node/npm, Python, OpenCode, Codex, Claude Code, ClydeVibe test tooling, and available storage.
- The dashboard provides direct actions for the project IDE, agent command center, new agent session, Git refresh, Linux diagnostics, and environment settings.
- Health checks use the existing project command runner and do not replace or terminate persistent CLI sessions.

## Implementation sequence

1. **DeX interaction foundation:** compact action surfaces, command palette, consistent navigation/back behavior, keyboard shortcuts, resizable panels, and a persistent terminal dock.
2. **Workspace shell:** unify the activity rail, collapsible sidebar, central workspace, bottom terminal, and status strip without removing existing agent/session entry points.
3. **Agent workspace:** session/task overview, project context, handoff, checkpoints, and activity visibility while preserving native CLI behavior.
4. **Build and test manager:** live task output, history, cancellation, and artifacts.
5. **Full Git workflow:** staging, diffs, commits, branches, sync, and repository picker.
6. **Workspace dashboard and Linux health:** recent work, toolchains, storage, diagnostics, templates, and snapshots.
7. **Release manager:** explicit test/stable channels and an owner-controlled hardware approval gate.

## Build and test history (PR #40; validation pending)

- The project task panel keeps the eight most recent build/test runs per project.
- Each run records its task type, start time, duration, exit code, completion status, and bounded console output.
- Run history is persisted locally and can be selected to review its output without rerunning the command.
- Stop and replacement actions are recorded as stopped/cancelled runs rather than silently disappearing.
- Existing build/test command detection and the persistent interactive terminal remain unchanged.

## Acceptance criteria

- On a Galaxy device in DeX, all core navigation and actions work with a physical keyboard and mouse.
- The terminal can remain visible while browsing files, reviewing agent changes, or checking build output.
- Opening the native editor never terminates or replaces a running CLI/agent session.
- Users can return to an active CLI session in one action from every major workspace.
- No essential vibe-coding feature is removed merely to make the UI look like a conventional IDE.
- Layouts are compact and information-dense on DeX, while phone mode remains usable without horizontal overflow.
- CI builds and unit tests pass; final acceptance still requires owner testing on actual Galaxy hardware.

## Multi-agent dispatch (PR #41; validation pending)

- The AI command center can open a multi-agent dispatch panel.
- Select one or more currently running OpenCode, Codex, or Claude sessions and send them the same task prompt.
- Start additional persistent agent sessions directly from the dispatch panel.
- Dispatch uses each existing terminal session; it does not replace, close, or merge their independent contexts.
- Session tabs remain the place to inspect and compare each agent's output.

