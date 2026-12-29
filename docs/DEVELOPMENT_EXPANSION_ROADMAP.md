# ClydeVibe development expansion roadmap

This roadmap defines the next capability program for ClydeVibe. The product remains a mobile-first AI development workstation with Samsung DeX as its primary desktop operating mode.

## Non-negotiable product constraints

- Keep the interactive Linux CLI terminal first-class and persistent.
- Keep OpenCode, Codex, Claude Code CLI, and ordinary shell sessions available as native sessions.
- Native project tools complement the CLI; they must not silently replace, terminate, or hide an agent's terminal.
- Keep the phone experience usable while exposing richer resizable, keyboard-and-mouse workflows in DeX.
- Use compact, low-profile controls, a slim activity rail, and collapsible panels. Avoid oversized tile/button interfaces.
- Destructive actions require confirmation. Agent work should be isolated where practical and reviewable before merge.
- A green CI build is not hardware release approval. The user must test on actual Galaxy hardware in DeX with keyboard and mouse before stable publication.

## Delivery phases

### Phase 1 — Agent Operations Center
- Live list of persistent OpenCode, Codex, and Claude Code sessions.
- Start additional agents without replacing the active terminal.
- Switch to a selected session and explicitly close an individual session.
- Multi-agent task dispatch remains available and is surfaced from the operations view.
- Follow-up: per-agent activity events, task state, elapsed time, and independent review.

### Phase 2 — Persistent terminal workspaces
- Named terminal groups and saved workspace layouts.
- Split terminal panes while retaining independent PTY sessions.
- Restore session selection and panel arrangement after Activity recreation.
- Background process inventory and safe stop/reconnect controls.
- Terminal output search, bookmarks, and export.

### Phase 3 — DeX workspace system
- Save and restore editor, Git, terminal, preview, and agent panel arrangements.
- Resizable panels with sensible minimum sizes and persisted split ratios.
- Global command palette and configurable keybindings.
- Mouse context menus, keyboard navigation, and accessible focus states.
- Keep compact phone navigation and touch affordances.

### Phase 4 — Project intelligence and autonomous debugging
- Searchable project map with dependencies, entry points, and key execution paths.
- Agent-generated project context that is refreshable and visibly dated.
- Bug triage from logs, stack traces, and test failures.
- Reproduction plans, regression tests, and review-before-apply behavior.
- Independent review agent for correctness, security, and missing tests.

### Phase 5 — Android device bridge and visual debugging
- ADB device discovery and explicit device selection.
- Install/uninstall test APKs, launch activities, collect logcat, and capture screenshots.
- Test execution and result history per device.
- Visual issue reports linked to logs and build artifacts.
- Clear permission and capability checks; no silent device-side changes.

### Phase 6 — Development workbenches
- HTTP/API request collections, environments, and response inspection.
- SQLite/database browsing with read-only defaults and explicit write confirmation.
- Dependency and toolchain manager with version visibility and rollback guidance.
- Environment doctor for Linux packages, PATH, storage, permissions, and CLI health.
- Live web preview and preview-to-editor workflow.

### Phase 7 — Checkpoints and isolated agent work
- Project snapshots including Git state and selected workspace metadata.
- Safe restore previews showing exactly what will change.
- Per-agent isolated Git worktrees/branches where supported.
- Conflict detection and guided integration.
- Never overwrite uncommitted user work without explicit approval.

### Phase 8 — Workflow automation and release laboratory
- Visual workflow builder for build, test, review, package, and notification steps.
- Manual approval gates for destructive, publishing, and release actions.
- APK metadata/signature/version comparison and artifact history.
- Install test builds and record device test results.
- Stable release remains gated on signing configuration, explicit user approval, and real DeX validation.

### Phase 9 — Remote development
- Optional remote Linux environments over SSH.
- Secure credential handling and explicit connection status.
- Keep local PRoot usable when remote connectivity is unavailable.
- Remote sessions must remain visibly distinct from local sessions.

## Current implementation slice

- The Agent Operations Center is merged into main. It observes sessions owned by TerminalService, starts additional native CLI sessions, switches back to a selected session, and closes only the explicitly selected session after confirmation.
- Persistent named workspace catalog and a bounded, read-only project intelligence baseline are under Android CI validation in PR #51.
- Isolated agent worktree creation and launch are under validation in PR #52. The IDE creates a new Git branch/worktree and launches OpenCode, Codex, or Claude Code in that directory using the existing PRoot terminal runtime. Cleanup and conflict-resolution workflows remain follow-up work.
- The project intelligence baseline detects common build systems, dependency manifests, and source languages. It does not yet build a dependency graph or execute project analysis.
- No PR is considered DeX-accepted until the user tests it on actual Galaxy hardware with keyboard and mouse.

## Validation gates

For every phase:
1. Kotlin/unit tests and Android build pass.
2. Shell helpers and embedded provisioning scripts pass their existing checks.
3. ARM64 runtime packaging verification passes.
4. UI is checked in both narrow phone layout and wide DeX layout.
5. Actual Galaxy + DeX keyboard/mouse testing is performed by the user before release acceptance.

A phase is not considered complete merely because its documentation or UI entry point exists. Each feature must have working behavior, regression coverage where practical, and clear failure states.
