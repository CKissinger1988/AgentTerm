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

**Implemented next slice:** persistent per-agent task title, queued/in-progress/blocked/needs-review/complete state, notes, update time, and multi-agent dispatch tracking. Task metadata survives app-process recreation without touching the agent PTY.

**Implemented next slice:** durable metadata-only agent activity timeline, capped at 120 events, recording fresh starts/restores, task updates, workspace changes, recovery failures, and exits with elapsed time and exit code. User-controlled history clearing does not stop agents or remove task profiles. The journal does not store terminal output, commands, task titles/notes or workspace names.

**Implemented next slice:** the metadata-only journal refreshes live while visible, supports agent-kind and event-type filters plus session number/profile ID prefix, and clearly confirms that clearing removes all stored records. No terminal contents or task text are captured.

- Explicit peer review handoff for checked repair patches to a separate running agent selected by the user, with review receipt bound to HEAD and patch digest; advisory user-reported outcomes, no automatic submission or approval.

- Advisory peer-review handoff for a checked remote text replacement from the remote workbench: binds remote path segments and before/after SHA-256 digests, requires two distinct running OpenCode, Codex, or Claude Code sessions, inserts a single-line read-only review prompt without Enter, records local PTY transport metadata only, and does not save the remote file, start SSH, or claim reviewer origin.

- Agent Operations Center refreshes visible session rows every two seconds while open, showing recent PTY output, successful PTY write age and output byte volume. These in-memory transport observations do not establish agent processing, token usage or completion. Lists that change while open show a refresh action; polling stops on dismissal.

- Peer-review handoff records whether the exact paste reached the local PTY write stream, with queued/confirmed/unconfirmed/legacy states. Transport evidence is independent of the user-reported review outcome, and stale callbacks cannot overwrite newer requests or outcomes. A successful local write does not demonstrate agent submission, response, or independent approval.

**Remaining:** richer process-level activity evidence, review evidence that proves reviewer origin rather than only captured terminal text, and independent advisory review across other agent workflows beyond checked repair patches and checked remote text replacement.

### Phase 2 — Persistent terminal workspaces
**Partially implemented**
- Named terminal workspace groups and a persisted workspace-name catalog.
- Session metadata includes workspace assignment and working directory.
- The terminal remains a first-class interactive surface.

**Implemented next slice:** independent split terminal panes and PTYs, durable session/task metadata, output search, named scrollback bookmarks with stable ring-buffer line identity, and user-directed bounded transcript export. Bookmarks are marked unavailable when their original PTY session or scrollback line no longer exists. Running PTY processes are not claimed to survive app-process death.

**Implemented next slice:** bounded Linux process inventory and explicit, user-confirmed graceful SIGTERM with PID, command-line, and process start-time revalidation; Android host and PRoot processes are protected. Running processes are not claimed to survive app-process death.

**Implemented next slice:** explicit retry/forget for unattached saved launch profiles, fresh-process indicators, interrupted task review state, and explicit remote reconnection without replaying prior remote commands or sync transfers.

**Implemented next slice:** workspace manager lists attached shell and agent terminals and pending saved profiles. Create/rename custom groups, switch terminals, move selected attached sessions, or remove empty custom groups without restarting PTYs or deleting project files. Renaming updates pending metadata and retains tasks/bookmarks; reserved Default and Remote groups cannot be removed or renamed. Moving a legacy remote session preserves its explicit-reconnect requirement.

- Pending recovery profiles can be batch-transferred between existing workspace groups after explicit destination review. The transfer is all-or-nothing if a selected profile becomes attached, moves, disappears or has ambiguous identity; task notes, bookmarks, unknown future metadata and remote reconnect requirements remain intact. No processes or commands are started.

- Both primary terminal and project IDE transcript exports retain an app-private bounded snapshot through activity recreation, clean up after completion/cancellation, and report missing snapshots rather than silently failing. When retained scrollback exceeds 1,000,000 characters, the export keeps the newest characters.

- New remote terminal launches save the original local project binding separately from the remote endpoint and shell cwd. Explicit recovery opens that validated local project’s SSH controls; unavailable or legacy bindings require confirmation of the replacement local project, never replaying commands/transfers.

- Workspace launch profiles can be exported as a bounded data-only document containing agent/shell types and remote reconnect markers, including attached and pending sessions. Import explicitly selects an existing workspace and available local project; fresh IDs and a manual-launch flag prevent overwrites or automatic startup. The portable format excludes names, paths, task metadata, credentials, commands, output and bookmarks; existing on-device profiles retain all detailed metadata. Remote profiles still require explicit reconnection.

- Remote recovery highlights an exact saved SSH endpoint and folder match using a local profile digest. The owner can review any valid saved profile, load its fields, connect explicitly, or enter details manually. Legacy and imported records have no endpoint binding. Recovery never submits a previous command.
- Optional v2 portable exports include local terminal columns and rows. Import shows dimensions before confirmation and restores them only at manual launch. The default v1 export remains compatible with older readers. Neither format includes SSH endpoint bindings.

**Remaining:** physical cross-device acceptance of profile selection and portable metadata, including Galaxy DeX resize and recovery checks.

### Phase 3 — DeX workspace system
**Foundation implemented**
- Compact activity rail/collapsible panels, editor workspace, terminal dock, split workspace, command palette, and keyboard shortcuts.
- Per-project panel selection, split state, and split ratio persistence.
- Narrow phone and wide-layout policies.

**Implemented next slice:** configurable Ctrl-based hardware shortcuts with collision checks, reset-to-defaults, and persistent bindings.

- Project sidebar resizing in wide layouts, persisted terminal dock height, draggable split-terminal divider and immediate persistence of editor divider changes. Phone/wide terminal ratios are stored separately and clamped to the available window.

- Terminal secondary-click dispatch deduplicates Android touch and generic mouse events, preserves the press-time clipboard/terminal routing, and releases forwarded buttons exactly once on release, cancellation or session change.

- Rich pointer context menus offer clipboard, URL opening, output search, bookmarks, transcript export, split and confirmed close. Capability-driven actions are wired in the terminal and project IDE, with a scrollable popup bounded to the visible window. Phone and desktop extra-key settings are independent; desktop keys default to hidden.
- IDE keyboard chords now resolve to one-shot actions on initial key-down. Held Ctrl+B, Ctrl+Grave, Ctrl+W, tab cycling and F5 cannot repeatedly launch builds/shells or close/switch tabs; repeat downs of recognized chords are consumed without action. Unrelated text, AltGr and system chords retain normal dispatch. Regression tests cover all existing chords; Galaxy/DeX focus and key timing remain device acceptance checks.
- Exported `OPEN_SESSION` requests now require an Android Keystore authenticated handoff to launch directly. Ordinary internal handoffs expire after five minutes; notification handoffs have a separate token scope restricted to Shell/OpenCode at `/root` so they remain usable for the lifetime of the notification. Unauthenticated requests (including static launcher shortcuts) queue the exact requested kind and working directory for foreground confirmation after service, install and first-run readiness; malformed extras fail closed.

**Remaining:** systematic Galaxy DeX acceptance testing of panel resizing, pointer input, context actions and persistence.

### Phase 4 — Project intelligence and autonomous debugging
**Project intelligence baseline implemented**
- Project stack/build-system and language detection with bounded read-only scanning.
- Supported manifest discovery and declared dependency parsing for npm, Python, Rust, Go, and Gradle projects.
- Conventional entry-point detection and a Project Intelligence panel.
- Manifest reads are capped; project code is not executed during analysis.

**Implemented next slice:** bounded redacted build/test failure handoff, explicit reproduction with persistent original/rerun linkage and comparison, and review-before-apply text patches for existing tracked regular files in a clean Git repository. The exact patch and HEAD are checked before review and checked again before application; repairs remain unstaged and uncommitted. Users explicitly choose build/test verification afterward.

**Implemented next slice:** searchable, bounded project map of source files, likely entry points, manifests and declared targets; selected files open through the normal guarded editor and targets remain read-only. Directory entries and file counts are bounded, symlink aliases and hidden paths are skipped, and manifest reads reject aliases. Scans run off the UI thread and report partial results.

**Implemented next slice:** select Repair from a failed build/test history entry, review and apply the exact checked text patch, then explicitly confirm verification of the original configured task. A HEAD and reverse-apply preflight blocks execution if the reviewed patch is no longer present. The retained run history links the failure and verification and records the reviewed HEAD and patch SHA-256, not the patch contents. Comparison reports the observed outcome without claiming the cause was fixed. Unsupported fallback tasks return failure rather than false success.

**Implemented next slice:** compact dated project-context inventory from Project Intelligence with review, refresh, copy and explicit insert into a selected running agent without submitting it. Context excludes absolute root, file contents, raw script bodies and dependency versions, and limits metadata length. The timestamp and partial-scan warning remain visible.

- Bounded first/tail task output capture and deterministic, redacted compiler/test/dependency/environment/exception triage with explicit agent diagnosis handoff. Pattern matches are clues, not verified root causes.

- Reviewed text repair additionally supports bounded new text file creation (nonexecutable and executable), text deletion and pure 100%-similarity renames, with explicit operation listing, destination collision and symlink checks, and additional approval for executable creation, deletion and rename.

- Reviewed repair now also accepts bounded rename-and-text-edit diffs with explicit destructive-operation confirmation, matching rename headers, validated text hunks, unchanged mode, collision checks and real Git check/apply/reverse-check regression coverage. Binary patches remain rejected.

- Reviewed repair also accepts pure 100%-similarity copies with matching copy headers, source-file retention, destination collision and symlink checks, extra confirmation, and real Git check/apply coverage. A copied file keeps the source mode. Git cannot reverse-check this copy patch form, so later verification confirms that each copied destination is a regular file with the same bytes and mode as its source. Copy verification refuses a patch that mixes copies with other file operations. Before `git apply --check --index`, apply refreshes the index stat cache without staging, so a clean file whose ctime second changed can still apply. Binary patches remain rejected.

- Reviewed repair also accepts copy-and-edit diffs below 100% similarity with matching copy headers, validated text hunks, source-file retention, unchanged mode, destination collision checks, and extra confirmation. Git cannot reverse-check this copy form, so later verification reapplies the reviewed hunks to the current source and requires the destination bytes and mode to match. A 100% copy that also contains text edits is rejected.

- Reviewed repair also accepts existing-file mode changes between `100644` and `100755`, including a mode change combined with validated text hunks. Apply requires the current tracked mode and working-tree executable bit to match the reviewed old mode, and extra confirmation is required. Later verification checks the reviewed new mode because Git reverse-check can succeed after the executable bit is reverted; mode-only verification also requires the file bytes to match `HEAD`. Other modes remain rejected.

- Reviewed repair also accepts a rename or copy that also changes mode between `100644` and `100755`, including rename-and-edit and copy-and-edit. Git places the old and new mode lines before the similarity index. Apply requires the source mode to match the reviewed old mode, and extra confirmation is required. Later verification checks the destination mode because Git reverse-check can succeed after the executable bit is reverted. Copy verification with a mode change checks the destination mode rather than requiring the source and destination modes to stay equal.
- Reviewed repair also accepts Git paths with spaces, quotes, and UTF-8 names. Unquoted headers may end `---` and `+++` lines with a tab, quoted headers use Git C-style escapes, and an unquoted header with more than one safe ` b/` split is accepted only when the later rename, copy, or file headers identify one path pair. Ambiguous headers still fail closed. Apply and copy-edit verification use the decoded path. Traversal, `.git`, and control characters remain rejected.
- Reviewed repair also accepts Git symlink diffs with mode `120000` for create, retarget, and delete. The target must be a bounded relative path without `.`, `..`, absolute form, or `.git`. Apply requires a tracked symlink for retarget and delete, and extra confirmation is required. Later verification checks that the path is a symlink with the reviewed target, or that a deleted symlink is gone. A file and symlink type change is emitted by Git as a delete plus a create of the same path. Reviewed repair accepts that pair when the old and new types differ, requires extra confirmation, checks the reviewed old type before apply, and later verifies the resulting file or symlink. `Binary files differ` summaries remain rejected. An exact symlink rename is recorded by Git without a mode line; apply requires a tracked symlink whose target is a bounded relative path, and later verification checks the destination link because Git reverse-check can succeed after the target is changed or the link is replaced with a file. An exact symlink copy uses the copy headers emitted by `git diff -C -C`; later verification compares the source and destination link targets. Git emits a symlink rename with a changed target as a delete plus a create, and a symlink copy with a changed target as a create; those forms stay on the existing create and delete path.

- Reviewed repair also accepts Git `GIT binary patch` sections for tracked binary create, modify, and delete, including executable binary creation. The patch must include a Git index line and both literal or delta blocks, stay within the existing 24,000 character limit, and use only printable payload characters. Binary operations require extra confirmation. Later verification uses Git reverse-check. Binary rename, binary copy, mode-and-binary diffs, and `Binary files differ` summaries remain rejected.

- Reviewed repair also accepts a mode change combined with a Git binary patch. Apply still requires the reviewed old mode, and later verification checks the reviewed new mode because Git reverse-check can succeed after the executable bit is reverted. Exact 100% binary renames use the existing rename form and reverse-check. With Git rename and copy detection, a binary rename-and-edit is emitted as a binary delete plus a binary create, and a binary copy is emitted as a binary create; both forms are accepted. An explicit rename-and-edit or copy-and-edit section with a Git binary patch is also accepted. Binary rename-and-edit verification uses Git reverse-check. Git cannot reverse-check the copy form, so binary copy-and-edit verification applies the first literal or delta block to the current source and requires the destination bytes to match. `Binary files differ` summaries remain rejected.

- Bounded execution-path analysis for retained redacted task logs: extracts failing Gradle tasks, the last 12 task steps, up to 40 relative source locations (Kotlin/Java, Maven compiler, TypeScript, C/C++/Go-style colon diagnostics, Rust arrows, Python tracebacks), up to 20 failed test identities (Gradle and pytest short summaries) and a small exception chain. Unsafe, absolute, hidden or traversal paths are refused; pytest parameter values are masked. Task triage and diagnosis prompts include the clues; source locations open only through the guarded project file check and select the reported line only after the file opens. Clues are not a verified root cause.

- Failed task triage links directly to retained reruns and repair verifications in newest-first order. Each comparison requires a unique, older failed run of the same task. Multi-step comparisons show the retained failure chain and the immediate parent output without executing commands.

- Triage and diagnosis prompts show up to 20 explicit task dependency edges from Gradle circular dependency reports. The parser stops at malformed branches and keeps execution order separate from dependency evidence.

- Retained workflow execution evidence now stores full workflow run and recipe UUIDs, one-based step and total alongside each task result. The read-only workflow view and failure diagnosis link only adjacent retained steps from the same unambiguous run after a verified successful preceding exit, and still render retained later steps when an earlier step failed, stopped, or was cancelled—without drawing successful-progression edges across that non-success step and with explicit observed-sequencing (not causality) wording. Legacy display-only records, duplicates, malformed numeric metadata, out-of-order steps and missing history never create inferred edges. Missing steps remain explicitly unknown; sequence progression is not proof of causality or repair success.

- User-requested peer-review capture records a bounded redacted reviewer transcript excerpt only when reviewer text after the current handoff prompt cites the checked HEAD and patch SHA-256. A single verdict line is stored as terminal-text evidence. The capture does not change the user-reported outcome, prove reviewer independence, or authorize applying the patch.

**Remaining:** deeper execution-path analysis (structured task/source clues and exact observed workflow progression implemented above; broader cross-task causal graphs remain), broader repair formats (pure 100% copies, copy-and-edit diffs, existing-file 100644/100755 mode changes, rename or copy mode changes, Git paths with spaces, quotes, and UTF-8 names, symlink create/retarget/delete, exact symlink rename and copy, Git binary create/modify/delete, mode-and-binary diffs, the Git forms used for exact binary renames and binary copies, and file and symlink type changes emitted as a delete plus a create of the same path implemented above; `Binary files differ` summaries remain rejected), and independently verified review evidence beyond captured reviewer terminal text and the user-reported patch review.


### Phase 5 — Android device bridge and visual debugging
**Implemented foundation — CLI and native IDE ADB bridge**
- ADB device listing, explicit wireless pairing/connection, and persisted explicit target selection through `clydevibe-android device`.
- Guarded APK install and launcher-intent app launch against one authorized, online selected device.
- Bounded logcat snapshots, optional validated tag/priority filters, screenshots, and per-project capture history; captured logs/screenshots are ignored by Git by default.
- Native IDE panel exposes device selection, install/launch, logcat, filtered logcat, screenshot, capture, and history actions through a dedicated command runner without replacing terminal or agent sessions.
- Fake-ADB shell tests cover target selection, authorization failures, install/launch, filtered and unfiltered logcat, capture, history, malformed endpoints, and disconnect.

**Implemented next slice:** screenshot annotation, redacted labeling, bounded PNG export, and per-project capture review.

**Implemented next slice:** detailed Android device metadata, continuous bounded logcat streaming with explicit stop, screenshot viewing/annotation/export, and per-project capture history.

**Implemented next slice:** searchable device capture history by timestamp and serial, read-only two-capture screenshot comparison with side-by-side layout on DeX/tablets and stacked mobile previews, with a warning for different device serials.

**Implemented next slice:** after a successful reviewed Android smoke command, require one emitted reviewed-APK SHA-256, screenshot SHA-256 and capture path; verify the digest against the safely resolved exact capture off the UI thread and record bounded PNG-content evidence separately from command-exit evidence. Uniform or unsupported/invalid captures are blocked sampled-content checks. Pixel variation does not establish expected UI, hardware acceptance or release approval. Manual screenshot verification and user-reported checks remain available.

- Localhost-only USB permission control bridge for Linux sessions (`clydevibe-usb` / localhost control port) can list attached USB serial devices, report permission state, and trigger the normal Android USB permission dialog; no Android permission is bypassed and raw `/dev/bus/usb` is not exposed into PRoot. Serial data remains on the existing localhost bridge after approval. On-device USB permission flow still requires physical-device validation.

**Remaining:** physical-device validation of the USB permission bridge and broader device workflows. Wireless debugging still requires the device owner's pairing approval; no Android authorization is bypassed.

### Phase 6 — Development workbenches
**Partially implemented**
- Existing project build/test task runner, Git changes/diff view, preview, and artifact history.
- Project dependency declarations are visible through Project Intelligence.

**Implemented next slice:** native HTTP/API request workbench with saved project collections and secret-header redaction; SQLite database browser with bounded read-only query defaults; Linux environment/toolchain doctor.

- Preview source navigation offers explicit existing local file and directory index candidates, opening selected files through the guarded editor. Remote URLs, hidden paths, symlink aliases, traversal and unresolvable dynamic routes are excluded; users can open Project Intelligence to locate other sources. No JavaScript injection or source-map claims.

- Preview source navigation also offers existing extensionless route files (`about.html`, `pages/about.tsx`, `app/about/page.tsx`, and the same paths under `src/` or `public/`). A single numeric or UUID path segment may match one existing `[param]` file or directory. Two parameter names, a nonnumeric segment, symlinks, missing files, and a route directory with more than 400 entries fail closed. The dialog does not claim rendered preview pixels or that a running framework served that file.

**Implemented next slice:** named API environments are encrypted with an Android Keystore AES-GCM key and can be saved, loaded, and deleted independently of request collections.

**Implemented next slice:** named encrypted API environments with AES-GCM profile-name authentication; request URL, header, and body templates can reference the loaded environment values.

- Compact toolchain catalog with fixed supported packs, explicit install confirmation, and dedicated persistent shell terminals for installation progress. SSH controls collapse into a separately scrollable pane so diagnostic output stays available on phones and resized DeX windows.

- Native npm root dependency audit compares package.json with npm package-lock or shrinkwrap (formats 2/3), listing matching, changed, missing and lock-only declarations without displaying raw dependency specifications. Bounded reads reject symlinked or malformed files; comparisons do not claim resolved version, installed state, workspace, integrity or security verification. Open the manifest in the guarded editor for manual changes.

- Go checksum inventory compares canonical root require entries to exact-version module and go.mod h1 records in bounded regular files. It lists only record presence, not hash values or integrity claims; missing records may be normal. Replacement/exclusion and unsupported directive syntax fail closed. No Go commands, network or mutations are performed.

- Reviewed npm manifest mutation: choose a dependency section and registry package name, add/change an exact version or remove a declaration. Strict bounded JSON is edited only in a private snapshot; malformed, duplicate-key, unsupported and unchanged manifests are rejected. The existing clean Git worktree/HEAD check and explicit patch review gate actual application. No npm, lifecycle scripts, network, package installation or lockfile mutation occurs; reconcile lockfiles separately.

- Reviewed Go root declaration mutation: add/change one exact v-prefixed module version or remove a requirement. A bounded, no-follow snapshot is parsed and edited with local `go mod edit` under disabled toolchain switching, workspace mode, module proxy and checksum database; requirement duplicates and unsupported/missing declarations fail closed. Only the private `go.mod` copy is changed, and only a checked Git patch can apply it. No package download, network access, source or `go.sum` mutation occurs.

- Reviewed Python root requirements pin changes: exact add/change/remove through a private bounded UTF-8 snapshot; PEP 503 name matching, a bounded PEP 440 exact-version subset, preserved unrelated named requirements and comments, and fail-closed matching complex syntax, duplicates, ambiguous paths/options and continuations. Only the reviewed single-file Git patch can update `requirements.txt`; no pip, install, network or resolution.

- Reviewed Rust root Cargo.toml dependency edits: add/change an exact full-semver version as a `=version` requirement or remove one entry in root `[dependencies]`, `[dev-dependencies]` or `[build-dependencies]` on a bounded private snapshot. Preserves unrelated lines, comments and other tables; rejects duplicate keys, complex inline tables or dependency subtables, workspace/patch/replace manifests, multi-line entries and strings, non-semver existing requirements, symlinks and malformed input. Only the reviewed single-file Git patch can update `Cargo.toml`; no Cargo command, network access or `Cargo.lock` mutation occurs.

- Reviewed Gradle version catalog version edits: add/change an exact full-semver version or remove one alias in `gradle/libs.versions.toml` `[versions]` on a bounded private snapshot. Preserves comments, unrelated lines and other tables; rejects duplicate aliases (case-insensitive), quoted/subtable/complex entries, multi-line strings, dynamic/range version values, symlinked directories or files, removing a version referenced by `version.ref`/`ref`, and unchanged input. Only the reviewed single-file Git patch can update the catalog; no Gradle command, dependency resolution or lockfile change occurs.

- Reviewed Maven root `pom.xml` dependency edits: add/change an exact plain version or remove one direct dependency under the root `<dependencies>` section on a bounded private snapshot. Preserves comments, formatting and other sections such as `dependencyManagement`; rejects properties/ranges/complex versions, duplicate coordinates, malformed XML, DOCTYPE/entity/CDATA content, inline blocks that cannot be removed safely, self-closing root dependencies for additions, symlinks and unchanged input. Rendered XML is parsed for well-formedness before emitting only a single-file Git patch. No Maven command, download or dependency resolution runs.

- Reviewed Composer root `composer.json` dependency edits: add/change an exact plain version or remove one declaration in `require` or `require-dev` through a private bounded strict-JSON snapshot. Preserves unrelated sections/JSON values; rejects duplicate keys, non-string dependency sections, complex constraints, non-exact versions, malformed/oversized input, symlinks and unchanged manifests. Only the reviewed single-file Git patch can update `composer.json`; no Composer command, scripts, network access or `composer.lock` mutation occurs.

- Reviewed Ruby root `Gemfile` gem edits: add/change an exact plain version or remove one simple `gem` declaration on a bounded private snapshot. Preserves comments, quoting, unrelated lines and groups; rejects complex matching declarations/options, version ranges or multiple constraints, duplicate target gems, malformed input, symlinks and unchanged files. Only the reviewed single-file Git patch can update `Gemfile`; no Bundler command, network or `Gemfile.lock` change occurs. New gems append at top level.

- Reviewed Python root `Pipfile` dependency edits: add/change an exact `==version` or remove one dependency in `[packages]` or `[dev-packages]` on a bounded private TOML snapshot. Preserves comments, unrelated tables and formatting; rejects wildcards/ranges/inline tables, normalized duplicate names, subtables, multi-line strings, symlinks and unchanged files. Only the reviewed single-file Git patch can update `Pipfile`; no pipenv/pip command, network or `Pipfile.lock` change occurs.

- Preview source navigation also lists deterministic existing local text assets referenced by a resolved HTML source (`script src`, `link href`, `img src`, `source src`). Paths are bounded to 40 candidates from at most 200 references, confined to the project with no hidden/traversal/remote/scheme/percent-slash entries, resolved only through the guarded editor file check, and presented as a separate linked-assets list. No scripts are executed and no source maps or dynamic route mapping are claimed.

- Reviewed Python root `pyproject.toml` `[project] dependencies` exact edits: add/change one `name==version` string or remove one dependency on a bounded private TOML snapshot. Preserves comments, quoting, indentation, `[build-system]` and other tables; rejects ranges/markers/extras/wildcards, inline non-empty arrays, nested arrays/tables, duplicate normalized names, missing/duplicate `[project]`, multi-line strings, symlinks and unchanged files. Only the reviewed single-file Git patch can update `pyproject.toml`; no pip/uv/poetry command, network or lockfile change occurs.

- Preview source navigation also lists deterministic existing local text assets referenced by a resolved CSS source (`url(...)` and quoted `@import`). CSS comments are removed first with bounded parsing; remote, `data:` and unsafe paths are refused, and at most 40 candidates from 200 references are returned through the same guarded editor check. No scripts run and no source maps are claimed.

- Read-only lockfile consistency report for root Composer (`composer.json`/`composer.lock`), Cargo (`Cargo.toml`/`Cargo.lock`), Python (`Pipfile`/`Pipfile.lock` and `pyproject.toml`/`poetry.lock`) and Bundler (`Gemfile`/`Gemfile.lock`) pairs, alongside the existing npm and Go checks. Bounded no-follow reads compare declared package names and supported exact or stable caret versions with lock entries and report matching, different, missing and unchecked constraints without showing raw dependency specifications or transitive lock-only packages. Poetry ranges, markers, extras, source/path/git declarations, ambiguous records and unsupported version forms remain unchecked. No package manager, resolving or network command runs and no file is changed; checks do not prove installed state, integrity or security.

- Read-only pnpm root lockfile consistency compares `package.json` declaration sections with root `pnpm-lock.yaml` entries for lockfile versions 5.4, 6.0, and 9.0. Version 6 and 9 use the root `.` importer; version 5.4 uses top-level dependency sections and does not compare caret specifiers. The check uses bounded no-follow reads and a subset parser. Duplicate keys, multi-document locks, symlinks, a missing root importer, and unsupported syntax fail closed. Other workspace importers, lock-only packages, transitive packages, and full resolution are not compared. No pnpm command runs and no file is changed.

- Read-only Yarn Classic root lockfile consistency compares `package.json` declaration sections with root `yarn.lock` keys (`name@specifier`) on bounded no-follow reads. Yarn Berry (`__metadata`) locks are reported honestly and not compared. Duplicate keys, symlinks, indented content before the first entry, and unsupported syntax fail closed. Lock-only packages, resolved versions, transitive dependencies, and full resolution are not compared. No yarn command runs and no file is changed.

- Read-only Bun text lockfile consistency compares `package.json` declaration sections with root workspace (`""`) specifier strings in `bun.lock` on bounded no-follow reads. Supported `lockfileVersion` integers when present are 0, 1, and 2; the `packages` map, binary `bun.lockb`, lock-only packages, resolved versions, transitive dependencies, and full resolution are not compared. JSONC comments and trailing commas are accepted. Duplicate keys, malformed JSON, symlinks, and unsupported syntax fail closed. No bun command runs and no file is changed.

- Read-only uv root lockfile consistency compares `pyproject.toml` `[project] dependencies` with the root `[[package]]` (`source = { virtual = "." }` or `{ editable = "." }`) `[package.metadata] requires-dist` specifier strings when that metadata is present on bounded no-follow reads. Specifier comparison ignores whitespace and clause order. Direct references, markers, and marker-only lock records stay unchecked. Lockfile `version` must be 1; duplicate root packages, repeated root dependency fields, symlinks, and unsupported syntax fail closed. A repeated unconditional requires-dist name with the same specifier is kept, and conflicting unconditional specifiers for one name stay unchecked. Without requires-dist, only root `dependencies` name presence is checked and present names are unchecked. `tool.poetry`, extras, lock-only packages, resolved versions, transitive dependencies, and full resolution are not compared. No uv command runs and no file is changed.

- Generated-file source mapping accepts a 1-based line and column in a saved local generated text file and resolves that position through a trailing local version-3 source map, including bounded index maps with local section maps. The original file and line open in the editor only when the resolved path stays inside the project and the file is an existing guarded text file. Malformed mappings, negative original lines, missing or fractional index offsets, duplicate section offsets, remote or unsafe sources, unsaved editor text, and positions that do not map fail closed. The dialog states that this does not map rendered preview pixels, WebView touch points, or dynamic routes.

**Remaining:** broader dependency management across package managers, reviewed dependency mutations (root npm, Go, Python requirements, Pipfile, pyproject.toml, Rust/Cargo, Gradle version catalog, Maven pom.xml, Composer and Ruby Gemfile slices implemented above; lockfile/dependency resolution and other managers remain — static consistency reporting implemented above for npm, Go, Composer, Cargo, Pipfile, Poetry, Bundler, static pnpm root-importer consistency, static Yarn Classic key consistency, static Bun text workspace specifier consistency, and static uv root requires-dist specifier consistency; Yarn Berry comparison and full resolution remain), and richer preview-to-editor workflow (linked local HTML and CSS assets implemented above; local trailing source maps and bounded local index source maps now list existing original text files; generated-file line/column mapping is implemented above, and bounded existing route-file candidates are implemented above, while rendered preview pixel coordinates remain unmapped). SQLite editing is now explicit, validated, and transactional.

### Phase 7 — Checkpoints and isolated agent work
**Partially implemented**
- Existing Git checkpoints and restore entry points.
- Isolated Git worktree creation, listing, agent launch in a selected worktree, and safe removal.
- Worktree removal refuses active sessions and relies on Git's dirty-worktree protection; it does not force-delete user changes.
- Agent launch validates canonical working directories remain inside the Ubuntu rootfs.

**Implemented next slice:** timestamp and size metadata for the latest 100 snapshots, bounded read-only archive listing (first 100 entries), SHA-256 verification before and after the preview and before restoring, and explicit extraction into a newly created folder without overwriting an existing destination.

**Implemented next slice:** bounded structural validation during snapshot preview and restore using Python tarfile's data filter, with a single opened archive and repeated SHA-256 checks. Rejects traversal and absolute paths, duplicate paths, special files, file/link ancestors, external or chained links, and oversized archives (100,000 entries, 4 GiB expanded data). Regular files and directories extract before simple internal links into a private staging directory beside the destination; complex or dangling links are rejected rather than silently omitted. The destination appears only after a successful extraction and a no-replace rename. A failed restore removes the staging directory and does not create the destination.

- New snapshots record advisory branch, commit, creation date and current/latest task metadata separately, matched to the reviewed archive digest. Older snapshots remain supported.

**Remaining:** hardware restore acceptance, including a failed-restore check that leaves no destination folder. Existing worktree diff review, clean-checkout checks, explicit merge confirmation, branch integration, and conflict surfacing are implemented; no automatic conflict resolution is performed.

### Phase 8 — Workflow automation and release laboratory
**Partially implemented**
- Existing build/test task history and APK artifact handling.
- CI creates test-signed debug/release-variant APK artifacts and verifies ARM64 runtime packaging.

**Implemented next slice:** native Release Lab inspection and comparison of discovered APKs, including bounded SHA-256, package ID, version code/name, SDK metadata, and Android-reported current signer certificate fingerprints. Inspection runs off the UI thread and makes no changes; unavailable signer metadata is not treated as unsigned or as verified. Existing single-APK CI remains unchanged.

**Implemented next slice:** all development APKs are Alpha, including merged-main and local builds; signed Alpha publication is prerelease-only, upgrade selection uses the Android version code encoded in Alpha versions, and a stable build requires explicit stable-signing configuration. CI verifies APK signatures before any publication. Stable publication still requires explicit owner approval and hardware acceptance.

**Implemented next slice:** bounded per-project Release Lab inspection history plus explicitly user-reported install, phone, Samsung DeX and external-display outcomes, each linked to the inspected APK SHA-256, package/version and time. History remains viewable when artifacts disappear; clearing it does not delete APKs. Reports are not automated test evidence or stable release approval.

- Per-project manually triggered named workflow recipes with editable ordered build/test/App Bundle steps, explicit plan review, stop-on-failure and per-step history correlation. No auto-resume or background triggers.

- Explicit Release Lab APK signature verification with the installed SDK apksigner on a bounded temporary copy that must match the reviewed SHA-256. Reports verification output without claiming signing trust, lineage, update compatibility, or release approval.

- Release Lab compares complete current signer fingerprint sets from distinct APKs with the same known package ID; installed-app comparison is scoped to ClydeVibe. Reports distinguish matches, differences and unavailable evidence, without asserting signing-key rotation or update approval.

- Cryptographic proof-of-rotation verification in Release Lab for APK Signature Scheme v3/v3.1 blocks, including SDK-targeted rotation across v2/v3/v3.1 signers. It reads the bounded in-project APK without modifying it, rechecks the reviewed SHA-256 before and after reading, parses the APK Signing Block, v2/v3/v3.1 signer certificates and the proof-of-rotation attribute, verifies each child certificate signature with its parent certificate and supported algorithm ID, and rejects duplicate, malformed, truncated or tampered lineage evidence. The newest lineage node must not specify a child signing algorithm, every v3/v3.1 block signer must match the newest lineage certificate or be a verified lineage certificate, the v3 signer rotation-min-sdk-version must match the v3.1 minimum SDK without overlap, and the v2/v3 legacy signer must belong to the same lineage. The Android-reported current signer fingerprints bind to the matching verified v2, v3 or v3.1 block signer, covering older platforms that select an ancestor key. v2-only, single-key and absent-attribute APKs report no lineage without claiming key history; conflicting block lineages, malformed rotation attributes and legacy signers outside the lineage are rejected, and more than one signer inside a single v2/v3/v3.1 block reports unsupported. This verifies lineage certificates, parent signatures and block-signer consistency only, not the APK content signature, signer trust or update eligibility.

- Automatic Release Lab capture for the reviewed install-only Android flow. The Android panel's **Install APK** action inspects the exact in-project APK, confirms its path, package, SHA-256 and pinned selected serial, then runs `clydevibe-android device install-reviewed` on a private digest-matched temporary copy with no launch, screenshot or logcat. The process exit status is stored as a separate `INSTALL_COMMAND` automated-command source: zero exit is Passed, nonzero Failed, and unavailable/runtime-error Blocked. It does not prove app launch, runtime behavior, hardware acceptance, signing trust or release approval.
- Persisted Auto/Alpha/Stable update-track selection. Explicit Stable selection can offer the same-base stable upgrade from an Alpha, but downloaded APK package ID, release version, Alpha code, strictly higher Android code and current signer set must all match the update policy. Concurrent downloads use separate private files.
- Manual recipes optionally require an explicit foreground approval before every subsequent step. Existing recipes retain automatic advancement after confirmed success; gated recipes stop on dismissal, stale task state, or dirty editor. No pending step is persisted or replayed.

- Optional per-recipe in-app review reminders support one-shot due times and definitive standalone build success, build failure, test success, test failure or task failure events. A due reminder coalesces until acknowledged, and event triggers rearm after acknowledgment. Reminders persist across project reopening, highlight recipes and notify while the project is open; they never automatically start commands or trigger recursively from a recipe, reproduction or repair.

- One-shot scheduled reviews also use an `AlarmManager` wake-up and a private Android notification channel, including while the project is closed. Delivery re-reads persisted recipe state and recipe identity before posting; removed, changed, acknowledged or stale alarms produce nothing. A notification Dismiss action clears only the exact displayed due timestamp of that scheduled review; stale actions cannot clear a replacement reminder, and renamed recipes refresh notification text. Boot, package-replacement, clock and timezone broadcasts restore pending alarms. Delivery requires notification permission, can be delayed by Doze/battery optimization, and is cleared by Android force-stop until the app is launched again. No automatic task, workflow step, reproduction, repair or background execution is added.

- Optional exact-time scheduled reminders. Reminders stay inexact by default. In the reminder About dialog, **Timing → Use exact** records an opt-in and opens Android's exact-alarm access screen when the platform requires special access. The scheduler uses `setExactAndAllowWhileIdle` only when the user opted in and `AlarmManager.canScheduleExactAlarms()` allows it; otherwise it falls back to inexact `setAndAllowWhileIdle`. The exact-alarm permission-change broadcast, boot, clock and timezone changes reschedule persisted reminders, and the app refreshes timing on resume after the settings screen. Exact alarms can still be delayed by Doze or battery policy and never start tasks automatically.

- Combined Release Lab signature and lineage report. APK actions → **Combined signature + lineage report** runs installed-SDK `apksigner` on a digest-matched temporary copy, then verifies proof-of-rotation lineage for the same reviewed SHA-256. A pure assessment policy separates signature-and-lineage success, signature-only success without a lineage, lineage-only success when apksigner failed, signer mismatch, invalid/changed/tampered lineage, and unverified evidence. The report includes bounded redacted apksigner output, the lineage report, and observed reference comparisons for the same package ID. Passing both checks does not prove signer trust, guarantee Android update acceptance, or authorize publication.

- Bounded screenshot-content verification for saved device captures. Device test history → capture details → **Verify screenshot content** runs off the UI thread on a bounded project-confined capture and reports SHA-256, dimensions, PNG format, sampled colors and luminance range. It verifies PNG signature, chunk CRCs, non-interlaced 8-bit grayscale/grayscale-alpha/RGB/RGBA structure, bounded zlib decoding, row filters and sampled pixel variation, separating non-uniform image content from uniform/blank or corrupt captures. It rejects truncated, trailing-data, crc-failed, palette, 16-bit, interlaced or oversized images and reports unsupported formats explicitly. A blank result can still be a legitimate flat-color screen; the check does not perform OCR, recognize app controls or expected screens, or establish UI, smoke-test or hardware acceptance.

- Explicit one-shot foreground run authorization binds the exact recipe and trigger, expires after five minutes of monotonic elapsed time, and disarms on lifecycle/plan changes, edits, or another task. Scheduled triggers may execute when due; task-event triggers require the exact due event to have been observed in the foreground before approval. The run consumes the arm and acknowledges the reminder before launching; existing subsequent step approval gates remain. No background execution, persistent authorization or automatic replay.

**Implemented next slice:** reminder-only `BUILD_FAILURE` and `TEST_SUCCESS` review triggers arm after a definitive standalone failed build or successful test. They reuse the existing foreground event-arm rules and never start a task, resume a recipe, or schedule a background alarm. Recipe, reproduction and repair results do not arm them.

**Implemented next slice:** reminder-only `TASK_SUCCESS` review trigger arms after a definitive standalone successful `build`, `test`, or `bundle` task. It uses the same foreground event-arm rules, rearms after acknowledgment, and never starts a task, resumes a recipe, or schedules a background alarm. Failed, cancelled, non-standalone, and unknown tasks do not arm it.

**Implemented next slice:** automatic Release Lab capture of the reviewed smoke report file after a successful smoke command. The capture accepts exactly one confined `.clydevibe/device-tests` report, requires unique install/launch/screenshot lines, and binds the report's APK and screenshot digests to the reviewed APK and saved screenshot. Passing report evidence is stored separately from the smoke command and screenshot-content checks. It does not prove UI behavior, hardware acceptance or release approval.

**Remaining:** additional authorized automated trigger policies beyond the reminder-only standalone build, test, and task outcomes, and automatic capture for richer smoke/test workflows.

### Phase 9 — Remote development
**Implemented foundation**
- Optional SSH remote Linux environments with encrypted credential handling, explicit local/remote session distinction, project synchronization, and remote build/test task discovery.
- Local Ubuntu/PRoot sessions remain available when remote hosts are offline.

**Implemented next slice:** bounded read-only remote directory navigation, UTF-8 text previews, and manifest-based build/test suggestions in the remote workbench using trusted-host, noninteractive SSH. Suggestions must be explicitly reviewed and run.

**Implemented next slice:** literal remote filename search and five bounded pages of up to 120 regular files/directories each, responsive list and browse options, refresh/parent navigation, and return from text preview to the same search/page. Results are read-only, limited to the current folder, and may shift when the remote directory changes.

- Bounded nested filename search (up to eight levels, no symlink traversal, generated directories pruned).

- Declared task suggestions from complete bounded npm, Makefile, Gradle, Cargo and Go manifest previews. Cargo/Go previews use conservative static package/workspace/module markers, not full manifest validity, and fixed build/test commands. Existing filename hints remain available. Suggestions retain explicit folder/command review; discovery executes no command and makes no dependency-resolution claim.

- Explicit bounded existing-file remote text replacement with before/after review, SHA-256 and identity revalidation, no-symlink child traversal, cooperative locking and same-directory atomic replacement. Requires a compatible Linux/Python host; no automatic retry on ambiguous connection failure.

- Remote replacement rejects extended attributes and refuses replacement if the remote host cannot inspect them, preventing silent loss of metadata.

- Optional native tracked remote task mode uses noninteractive authenticated SSH with strict known-host verification, bounded redacted live output, explicit local connection stop, and per-project metadata-only history. History decoding requires strict JSON field types, canonical UUIDs and consistent outcome/exit-code evidence; malformed root data fails closed, malformed rows are discarded, and all rows in duplicate-ID or ambiguous-sequence groups are discarded. Interactive SSH task mode remains available for authentication prompts. Transport failures or interrupted runs remain unknown; disconnect is not proof that the remote process stopped.

- Native tracked remote task sequences accept 2–5 explicitly reviewed commands on the same trusted SSH profile. Each succeeding step requires fresh foreground approval after an observed successful result; failed, stopped or unknown outcomes cannot advance. Metadata-only history correlates sequence ID and step; commands, endpoint details and output are not retained. A local disconnect does not guarantee remote process termination.

- Durable reusable SSH task recipes can be explicitly saved, loaded and deleted. Two to five commands are encrypted via Android Keystore AES-GCM with recipe, exact canonical project and SSH profile bindings; changed or unreadable data fails closed. Loading, and each subsequent step after success, still requires explicit foreground approval and identity revalidation. Unsaved task sequences retain existing behavior; no automatic replay or credential storage.

- Bounded remote artifact retrieval. Remote file previews offer **Retrieve file** for one non-sensitive regular file up to 8 MiB; the host-side Python helper traverses with `O_NOFOLLOW` directory handles and emits framed base64 with SHA-256 and size. The local parser enforces output and decoded-size limits, rejects malformed/duplicate framing, verifies the digest, and saves without overwrite into the project's ignored `.clydevibe/remote-artifacts` folder. Before transferring payload bytes, inspect size and SHA-256 on the host and require fresh explicit confirmation (five-minute review window). Retrieval rejects changed content and changed local project identity; host-side reads reject changing file identity and symbolic links in root path components. Requires existing trusted noninteractive SSH and Python 3 on the host; retrieval does not verify trust, authenticated build provenance or executable safety. The later advisory provenance record is listed below.

- Successful tracked runs and completed sequences offer **Browse outputs** on the same SSH profile. Browse options allow selecting one to five eligible files on the current page. Each file requires its own size and digest review, destination confirmation and explicit continuation. Cancellation or failure ends the queue. The browser shows current files and makes no claim about which ones the task created. The reviewed destination must still be an existing canonical directory; deleted or redirected projects and changed SSH form identity stop artifact selection instead of silently creating project directories. Recovery terminal launches revalidate the reviewed local project, including manually selected connections.

- Successful remote artifact retrieval writes a local advisory provenance record beside the saved file. The record stores the local name, reviewed remote path, size, SHA-256, retrieval time, and non-secret project and SSH profile bindings. It does not store the host, username, credentials, or file contents. A missing or changed record is not treated as authenticated build provenance, and retrieval still does not verify trust or executable safety.

**Remaining:** broader recipe portability/reconnect workflows, stronger artifact provenance beyond the local advisory retrieval record, and broader remote editor capabilities; live-network acceptance requires an authorized SSH host.

### Phase 10 — Voice coding and “Hey Clyde”
**Implemented foundation**
- Push-to-talk dictation in terminal and source editor using Android's selected recognition provider.
- Opt-in foreground wake listener for “Hey Clyde”, with visible ongoing microphone notification and stop action.
- Uses Android on-device speech recognition when available, otherwise the configured speech-recognition provider with offline preference; this is an app-local listener, not a replacement for Google Assistant's system hotword.
- Allow-listed voice routing for IDE navigation, OBD workbench, external devices, settings, shortcuts, and new OpenCode/Codex/Claude/Shell sessions.
- Build/test speech routes open the reviewable project workbench; they do not execute a build without user interaction.
- Unrecognized speech remains editable dictation; it is never silently executed as a shell command.
- Wake listener can pause while the user dictates a full command and resume afterward.

**Implemented next slice:** explicit Speak recent output action in Agent Operations Center, with a 10-line/1,000-character cap and redaction of common bearer, API, provider, and private-key credentials before text-to-speech.

**Implemented next slice:** shared terminal/editor wake and push-to-talk routes for project analysis, editor tabs/files, device history, worktrees, patch review, Git branch/commit/PR/conflict/checkpoint dialogs and failure diagnosis. Build/test requests now require explicit confirmation; recognized commands never fall through into source dictation. Wake dispatch waits for final recognition, and unclaimed wake events recover automatically. Explicit “dictate” or “insert text” supports literal speech.

**Implemented next slice:** persisted speech language and wake-recognizer selection (prefer on-device, on-device-only with no system fallback, or Android system provider), provider failure reporting, and a separate advisory offline preference for Android push-to-talk. Failed dictation launch resumes the wake listener. English voice commands remain the allow-list; other recognition languages support dictation.

**Implemented next slice:** streaming wake-recognition status in the existing microphone notification, indicating the wake phrase, possible allow-listed action, waiting for final recognition, and dictation pause. Partial speech never triggers a command, never displays raw dictated arguments, and is not stored. Providers that do not issue partial results retain the final-recognition flow.

- Explicit on-device-only push-to-talk for the terminal and editor uses Android 12+ on-device speech recognizer where installed, with no system fallback on errors or unavailable models. Existing recognition activity remains the default. Foreground cancel, timeout, microphone permission and wake-listener resume are handled; no partial speech is executed or persisted.

- External launcher command and voice-action extras require a complete bounded foreground review before execution; hidden control/format characters are rejected and line endings normalized. In-app nonexported voice handoffs retain their original behavior using exact, one-time, expiring in-process action tokens. Shared terminal text displays its complete bounded preview rather than a truncated prefix, with a warning that multiline/raw input can execute commands.

- Final wake dispatch uses an app-signature receiver permission on all supported Android versions and a short-lived one-use recognition ticket. Only a focused visible activity may claim a ticket, preventing duplicate handling in multiple resumed DeX windows. Environment, API, database, LXQt and calibration screens now support allow-listed navigation and stop-listening actions without executing SQL, HTTP requests, vehicle operations or arbitrary terminal input. Explicit API workbench navigation is also available from terminal, editor and OBD.

- Secondary workbench wake navigation can open project file selection, quick open, file-by-name, project search, Git changes/branches/conflicts/PR views, task and intelligence panels, device history and other allow-listed IDE review views. It passes the current canonical project and bounded existing speech argument, requires an available rootfs-confined directory, and binds fresh terminal/agent launches to that directory. Secondary panels do not directly trigger builds, saves, checkouts, device log streams, SQL/HTTP requests or vehicle writes. Rootfs-wide IDE/API/database navigation requires selecting a project directory rather than implicitly redirecting to `/root`.

- Secondary workbenches can also open the repair-patch review dialog for the current canonical project. The spoken command only opens that review surface. Checking or applying a patch still requires the existing IDE confirmation, and secondary panels do not apply patches.

- Secondary workbenches can open the current-file find dialog, refresh the Git changes panel, and move to the next or previous already open editor tab. Find only opens the dialog; searching and selecting text still require the dialog confirmation. Tab changes use the existing unsaved-file prompt and do not save automatically. Git refresh runs the same read-only `git status` display already used by the changes view. Secondary workbenches can also show the current hardware keyboard shortcuts. That dialog is read-only and does not open the shortcut editor. Secondary workbenches can also open the current-file find dialog with a spoken query already filled in. That dialog does not search or select text until the user confirms Find. Secondary panels still do not show the terminal dock, because opening it can start a shell, and they still do not close tabs, toggle split layout, load a preview URL, save, build, select a find match, or apply a patch.

- Secondary workbenches can open the existing failure-diagnosis review for the current canonical project. The spoken command only opens that review surface. The prompt stays secret-redacted, and copying it or sending it to an agent still requires the existing dialog confirmation. Secondary panels do not paste the diagnosis into a terminal.

- Secondary workbenches can open the existing lockfile consistency report for the current canonical project. The spoken command only opens that read-only dialog. Refresh re-reads bounded manifests and lockfiles and does not run a package manager or change a file.

- Secondary workbenches can open the existing npm dependency declaration comparison for the current canonical project. The spoken command only opens that review dialog. Refresh re-reads the bounded manifest and lockfile. Opening the manifest still requires the dialog button. Secondary panels do not install packages or change package.json.

- Secondary workbenches can open the existing Go checksum inventory for the current canonical project. The spoken command only opens that read-only dialog. Refresh re-reads bounded go.mod and go.sum records and does not run Go. Opening go.mod still requires the dialog button.

**Remaining:** validated offline model availability for supported devices/languages, dedicated wake-word model, further secondary-panel commands that would start a shell, close a tab, change layout, or mutate project data, and Galaxy battery/DeX acceptance testing.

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
- User-defined manufacturer-specific read-only Mode 22 PID profiles with bounded identifiers and response parsing.
- VIN identification, MIL/readiness status, stored/pending/permanent DTC reads.
- CSV live-data logging with Android share export and voice start/stop controls.
- Read-only calibration image import, SHA-256/header inspection, byte-level comparison, and report export.

- Read-only raw numeric table inspection uses explicit user-specified file offsets, dimensions and signed/unsigned 8-, 16-, or 32-bit endian encodings. Values are extracted from the same stream whose SHA-256 must match the imported image, with bounded table and image sizes. It does not infer map identities, scaling, ECU addresses, or vehicle programming data; Intel HEX and S-record containers are excluded from raw-table interpretation.

**Remaining:** service/actuator tests, manufacturer-specific extended PID and ECU/TCU profiles, trusted calibration map definitions and visualization/editing, validated vendor-specific programming adapters, verified checksums, original readback/backup, recovery and stable-power interlocks. Generic ELM327 remains read/diagnostic oriented; ECU flashing requires validated vehicle-specific protocols and compatible hardware. No emissions or safety-system defeat workflows.

### Phase 11 — Native Android app development
**Foundation implemented**
- Kotlin Android starter project from the New Project picker, including Gradle Kotlin DSL, Android Gradle Plugin, manifest, launcher Activity, AndroidX and SDK configuration.
- Android toolchain doctor/install helper and IDE build-task integration.
- Local Gradle APK assembly where host-compatible SDK binaries exist.
- GitHub Actions Android build workflow and remote-build helper for ARM64 devices where x86_64-only Android SDK binaries cannot run inside PRoot.
- APKs downloaded into project artifacts and installed through Android's package installer.

**Implemented next slice:** native ADB discovery/selection, guarded APK install and launch, filtered/bounded logcat, screenshots and per-project capture history, plus a single release-variant APK build and ARM64 runtime verification.

- Separate local App Bundle task and manually dispatched remote AAB workflow; normal debug APK path remains unchanged. Signing is controlled by each project, not generated or certified by ClydeVibe.

- Explicit Android smoke workflow reviews the APK package and SHA-256, pins the selected online device serial, installs a private digest-matched copy, verifies launcher acceptance and captures a PNG plus result report. It stops on changed device or failed step, captures no logcat, and does not imply UI or hardware acceptance. Results are available in device capture history. The smoke command's exit status is also recorded automatically in Release Lab history against the exact reviewed APK as a separate automated source: zero exit is Passed, nonzero exit is Failed, and unavailable or runtime-error results are Blocked. This record is not a user report, screenshot review, UI test or hardware acceptance.

- The Android panel's reviewed Install APK flow inspects and confirms the exact in-project APK, package, SHA-256 and pinned device serial, then runs `clydevibe-android device install-reviewed` on a private digest-matched copy. Its exit status is captured in Release Lab history as automated install-command evidence; no launch, screenshot, logcat or hardware acceptance is implied.

- New-project signing key bootstrap opens Java keytool in its own persistent interactive terminal. It requires hidden password prompts, validates the alias, creates a new private PKCS12 location with no overwrite, and reports the key path and backup requirement. It does not change Gradle configuration, sign an artifact, replace an existing key, or configure ClydeVibe stable signing.

- Reviewed project-specific Gradle release signing configuration. **IDE → ⋮ → Release signing config** (and the command palette) validates a key alias and absolute keystore path, then reviews the exact new `app/clydevibe-signing.gradle` shared script and one apply line for an `app/build.gradle` or `app/build.gradle.kts` module. The script reads passwords only from `CLYDEVIBE_SIGNING_STORE_PASSWORD` and `CLYDEVIBE_SIGNING_KEY_PASSWORD` environment variables and fails release tasks when signing is not ready. Application rechecks the exact inspected build-file SHA-256, creates the script without overwrite, appends the single line, and removes the new script if the build file changed. Existing signing configuration, an existing script file, symbolic links, both Groovy and Kotlin build files, missing `android { }` blocks and changed inputs are refused. No password is stored in project files, no release build is run, and ClydeVibe's own release signing is unchanged. Post-handoff correction: Kotlin build files apply the same dynamic Groovy script instead of relying on unavailable Kotlin applied-script Android accessors. Existing legacy scripts are preserved, not overwritten; release task guarding also covers direct packaging, signing, install and flavored release tasks.

- Localhost-only USB permission forwarding/control for Linux sessions is implemented (`clydevibe-usb`, localhost control port) to list/status/request Android USB serial permission via the normal system dialog; no permission bypass and no raw `/dev/bus/usb` exposure into PRoot. Real-device validation remains required.

- Bounded crash and ANR clue extraction from an already saved project-confined logcat capture: the device history log viewer can re-read a safe capture file and list at most 20 secret-redacted fatal, runtime, ANR and process-death clues with line numbers. Matches are clues only; they are not a verified root cause, not new instrumentation, and not UI or hardware acceptance. When the Android panel application ID is set, only clues whose line or the following eight lines mention that exact package are kept. A blank application ID leaves the package unchecked.

- Bounded per-clue context from the same saved capture: after the crash-clue list is shown, the user can choose one listed clue and open a secret-redacted window of lines before and after that clue line. The capture is re-read, safety-checked, and the clue is re-matched before display; stale or missing clues fail closed with an error. When the application ID filter was used for the list, the same filter applies before opening the window. Context is not a verified root cause, not instrumentation, and not UI or hardware acceptance.

**Remaining:** physical-device validation of USB permission forwarding, reviewed project-specific Gradle signing configuration (implemented slice listed above; pending Codex review), and richer app-run/debug feedback and instrumentation beyond the saved-logcat crash and ANR clues and per-clue context window slices above.

## Next implementation priorities

1. Autonomous debugging: extend the existing diagnosis, linked reproduction and checked text-repair workflow with broader log triage, linked post-repair verification and independent review. Agent actions and patch application remain explicitly user-approved.
2. Terminal workspace management: stronger reconnect behavior, session recovery visibility, and cross-workspace process/session controls.
3. Remote development: remote file browsing, deeper IDE-native remote build/test discovery, and clear offline/reconnect behavior.
4. Voice coding: broader command coverage across IDE panels and Git, partial-command UX, language/provider settings, and a robust offline wake-word model with battery validation.
5. OBD-II expansion: validated service/actuator tests, trusted calibration map definitions, and vehicle-specific programming adapters only where protocol and recovery support are documented.
6. Workflow automation and Release Lab: visual recipes, approval gates, APK metadata/signature/version comparison, artifact history, and install/test result capture.
7. Galaxy DeX acceptance: validate LXQt, resizable panels, keyboard shortcuts, mouse interaction, multi-window behavior, and sustained operation on actual Galaxy hardware.

## Validation gates

For every implementation slice:
1. Kotlin/unit tests and Android build pass.
2. Shell helpers and embedded provisioning scripts pass their existing checks.
3. ARM64 runtime packaging verification passes.
4. UI is checked in narrow phone layout and wide DeX layout.
5. Actual Galaxy + DeX keyboard/mouse testing is performed by the user before release acceptance.

A phase is not complete merely because its documentation or UI entry point exists. Each feature must have working behavior, regression coverage where practical, and clear failure states. CI success is not a substitute for physical-device acceptance.


### Phase 13 — Integrated LXQt Linux desktop
**Implemented and CI-smoke-tested**
- Install, diagnose, start, and stop LXQt inside the existing Ubuntu/PRoot filesystem without replacing terminal or agent sessions.
- Supervised TigerVNC, LXQt process group, and loopback-only noVNC viewer with readiness checks and clean shutdown.
- SSH and RDP launchers are installed in the Linux desktop.
- CI installs the actual desktop packages in an Ubuntu chroot, verifies the real viewer endpoint, and checks process cleanup.
- Framebuffer startup resolution uses the measured Android desktop window, preserves aspect ratio, and is bounded for phone, DeX and external displays. CI run 52997100229 (PR #238) confirmed the real Ubuntu chroot TigerVNC ExtendedDesktopSize response and X display geometry at 1300x760; 11 protocol regression tests passed. DeX/window live resize now requests a bounded TigerVNC framebuffer change without restarting LXQt or terminal/agent sessions; phone layouts keep 1280×720 and viewer scaling. If live resize cannot be confirmed, the viewer continues scaling. Actual Galaxy/DeX acceptance remains required.
- Per-session private runtime directory, removed after supervised shutdown, without changing the permissions of an inherited runtime directory. OpenCode provisioning uses bounded download and execution retries with ELF64 architecture, version execution and PATH-shadow checks.

**Remaining acceptance:** user-run physical Galaxy DeX checks for keyboard/mouse input, resizing, multi-window behavior, and sustained desktop stability. CI does not replace hardware acceptance.

### Phase 14 — Unified agent providers and quota continuation

See [AGENT_HANDOFF.md](../AGENT_HANDOFF.md) for the active handoff, tested scope, open acceptance checks and the next quota and cooldown work.

**Alpha integration in progress**
- Add Grok and FreeBuff CLI providers alongside OpenCode, Codex, Claude Code and shell. Preserve existing profile records and persistent terminal sessions during migration.
- Install and verify supported provider builds in Ubuntu/PRoot on Android ARM64, including upgrades and sign-in recovery. Keep each CLI available as a normal interactive session.
- Add user-controlled automatic failover across configured providers and available models after a provider reports quota exhaustion. Distinguish quota errors from network, authentication, tool and task failures. Show the selected provider, model and reason for switching, with controls to pause, resume and select priority.
- Carry the active task summary, user directions, completed steps and unresolved failure context into a replacement session. Preserve a checkpoint before retry, check current workspace state, and avoid repeating completed or irreversible operations. Let the user review and resume work. Do not claim task resumption until observed.
- Keep credentials in each provider’s supported authentication store. Exclude tokens and private screen content from checkpoints, diagnostics and logs.
- Include providers in Agent Operations Center, profiles, task states, activity evidence, DeX session controls and visual app testing workflows. Keep provider sessions persistent and visible.
- Verify package identity, signatures or checksums where available, architecture, CLI execution, login prompts, MCP tool availability, model image understanding, explicit quota failover, checkpoint transfer, retry behavior, session persistence and failure handling. Add regression tests and Android/ARM64 validation. Owner-run Galaxy DeX acceptance is required.

**Local integration evidence, 2027-01-01** — Grok and FreeBuff are available in tab creation, saved defaults, keyboard launches, profile editing, Agent Operations, dispatch and activity history. Profiles launch once in the selected project. Choose the model inside these two CLIs. The optional Ubuntu installer uses npm registry entries [@xai-official/grok 1.0.122](https://www.npmjs.com/package/@xai-official/grok/v/1.0.122) and [freebuff 0.2.40](https://www.npmjs.com/package/freebuff/v/0.2.40). It stays off unless CLYDEVIBE_INSTALL_OPTIONAL_PROVIDERS=1. Four simulated setup paths passed. Registry bin names were checked. Artifact authenticity, Linux ARM64 execution in ClydeVibe, sign-in and MCP remain unverified.

**Manual continuity** — In Agent Operations, choose “Review with another agent” for an unfinished task. Edit the task title and note, review the redacted preview, then open a separate tab with local Needs review metadata. The original session stays unchanged. No prompt is sent and no process is resumed. Handoff order in Agent Operations saves eligible destinations and their order locally. Pause blocks manual handoffs while keeping the order. The picker starts after the current agent, wraps once and excludes the source and shell. Live quota detection, automatic routing, full checkpoint persistence, ownership, retry controls, workspace checks and hardware acceptance remain open. See [AGENT_HANDOFF.md](../AGENT_HANDOFF.md) for scoped verification.

**OpenCode temporary-lead slice, 2027-01-01** — CI run 53072162142 (codex/provider-handoff-alpha, 56c4614) passed; no CI fix required. Added `ProviderFailoverState` for persisted redacted checkpoint fields (task-bound, age-limited), attempted-provider tracking, and quota cooldown timestamps (default 15 minutes). Manual handoff now restores a saved checkpoint for the same task, records optional failure text, classifies it with `ProviderFailoverPolicy` (quota/auth/network/provider/tool/task/unknown), applies cooldown only for explicit quota classification, blocks already-attempted providers for that task, and keeps the original session unchanged. No prompt/command is auto-sent; no terminal-output scraping; no automatic failover. Focused `lab-build --offline` tests passed: `ProviderFailover*`, `ProviderOrderTest`, `SessionKindTest` (BUILD SUCCESSFUL). Remaining: reliable live quota-signal detection from provider output/exit paths, automatic opt-in retry with visible controls, full workspace-state preflight before resume, ownership/claim enforcement, and real Grok/FreeBuff Ubuntu ARM64/DeX acceptance.

**Integrated checkpoint safeguards** — Manual handoffs use a persistent profile ID and task revision. Selection, preview and launch recheck eligibility and freshness. Recent terminal output contributes only a category hint. Checkpoint fields reject bidi controls. Stored cooldowns beyond 24 hours are ignored. Local verification passed 32 focused tests and 532 full-suite tests with two skips. Live process recovery and automatic continuation remain open.

### Phase 15 — Provider operations and continuity improvements
**Partial Alpha implementation** — Manual provider selection, saved order, exclusions, pause and reviewed task metadata are implemented. Automatic switching and full checkpoint recovery remain open.
- Provider status panel with sign-in and connectivity checks, reported quota or model availability where providers expose it, timestamps, and manual refresh. Do not infer remaining quota when an API does not expose it.
- Editable failover order, preferred models, provider-switch and model-switch policy, pause-and-ask option, switch reason, cooldown after failure, and visible retry history.
- Reviewable task continuity checkpoint containing goal, user decisions, completed steps, changed files and next action. Let the owner edit or exclude context before handoff. Keep checkpoints private to the device by default and bounded in size.
- Single active owner per task, with explicit claim and release. Before resuming, inspect current Git diff, active sessions and checkpoint age. Flag conflicts and stale checkpoints for review.
- Recovery choices for resume, retry last step or start fresh. Record attempt outcome without replaying successful or irreversible work. Allow the owner to mark task completion and clear checkpoint data.
- Provider setup assistant for install, architecture and version checks, sign-in instructions and actionable diagnostics. Preserve provider-owned authentication flows and avoid exposing credentials.
- Owner-started visual test controls with clear active state, screenshot preview, provider action log, stop control and explicit display selection. Do not start app tests without owner initiation.
- Failure classification for quota, authentication, network, service outage and tool/runtime errors. Only quota and configured model-availability failures trigger automatic failover by default. Other categories show a targeted recovery action.
- Handoff preview that displays the exact checkpoint fields and lets the owner redact or remove them before transfer.
- Usage-aware model selection that prefers configured free or lower-cost models for routine work, supports manual overrides, and makes provider-reported costs and model assumptions visible.

**Dependencies and acceptance:** deliver after Phase 14 has verified provider installs, supported authentication, persistent sessions, quota signals and basic checkpoint continuation. Add unit coverage for provider error classification, failover order, cooldown, checkpoint redaction and stale-task protection. Verify on Android ARM64 and owner-run Galaxy DeX. Keep this phase proposed until each behavior has working implementation and validation evidence.

### Phase 16 — Task health, routing and recovery controls
**Proposed scope, not implemented**
- Task-level health signals for last useful activity, progress, blocked state and suspected stalls. Keep stalled-session detection distinct from provider quota exhaustion and avoid treating terminal output volume as proof of agent progress.
- Shared task board across persistent sessions, showing owner, provider, checkpoint age, state and handoff history. Support filtering and direct navigation to the session without restarting its PTY.
- Provider capability matching for visual, Android, research and coding tasks. Base recommendations on verified provider/model capabilities, show the routing reason, and allow owner override.
- Handoff rehearsal in a temporary session with a reviewable checkpoint, so the owner can correct missing or inaccurate context before retrying the active task. Clearly separate rehearsal output from the original task.
- Recovery snapshots at each handoff with Git revision and changed-file summary. Compare current state with the checkpoint before any replacement agent acts, and surface changes that need review.
- Offline request queue that stores work locally during connectivity loss and asks before dispatching when connectivity returns. Show queue age and allow edit, dispatch or discard.
- Failover simulation using synthetic quota, network and provider errors. Do not consume model usage, alter live sessions or touch project files during simulation.
- Workspace-wide pause and resume for automatic switches and retries. On resume, present pending work and stale checkpoints for review.

**Dependencies and acceptance:** follow Phase 14 provider integration and Phase 15 provider operations. Add deterministic tests for health classification, routing evidence, snapshot comparisons, offline queue state and global pause behavior. Validate persistent sessions and task board layout on phone and DeX. Owner-run hardware testing remains required. Keep this scope proposed until implemented and verified.

### Phase 17 — Task dependencies, artifacts and parallel work
**Proposed scope, not implemented**
- Task dependencies that record prerequisite tasks, readiness and blocked reasons. Prevent automatic dispatch or retry while required outputs remain unavailable, and let the owner override with a recorded decision.
- Shared task artifacts for reviewed patches, build and test reports, and selected screenshots. Bind each artifact to its source session and task checkpoint. Keep sensitive content excluded unless the owner explicitly selects it.
- Regression watch that compares focused build and test results with a recorded task baseline. Report changed outcomes and environment differences without claiming causation.
- Workspace resource monitor for available storage, memory and CPU pressure. Connect resource readings to build and agent failures as context, without treating correlation as root cause.
- Provider change log for CLI and model versions associated with each task, with timestamps and upgrade events. Avoid recording credentials or prompt contents.
- Reusable task templates for inspect, implement, focused test and independent review flows. Each template defines explicit approval points and records completed steps.
- Conflict-aware parallel work that identifies overlapping changed files and offers isolated Git worktrees for independent tasks. Preserve existing sessions and require review before applying or merging worktree changes.
- Handoff restore points that let the owner inspect earlier checkpoint and patch states, compare them with the current workspace, and explicitly restore a selected state. Never silently discard newer work.

**Dependencies and acceptance:** follow Phases 14 through 16. Add tests for dependency readiness, artifact provenance, baseline comparisons, resource reporting, version history, template approval gates, file overlap and restore preflight. Validate worktree and recovery behavior on Android ARM64 and owner-run Galaxy DeX. Keep this phase proposed until implementation and verification evidence exist.

### Phase 18 — Acceptance criteria, evidence and portability
**Proposed scope, not implemented**
- Task acceptance criteria defined before dispatch, with per-criterion evidence state and owner review for criteria that still need verification.
- Evidence-linked completion that connects result claims to a build, test, reviewed diff or selected screenshot, including timestamp and source session. Distinguish generated summaries from observed evidence.
- Independent cross-provider review of a patch or task result, with separate reviewer findings and a comparison against the author summary. Preserve the original patch and require owner review before applying changes.
- Long-running task notifications for stalls, blocked state, review readiness and pending owner decisions. Keep the session available and allow notification controls to be configured.
- Decision log that stores owner-provided decisions and constraints separately from generated checkpoint summaries, with timestamps and explicit edit or removal.
- Task time and usage summary with elapsed time and provider-reported usage when available. Label estimates, missing fields and provider-specific limits clearly.
- Provider health history for connection failures, quota events and successful recovery, with retention controls and no credential or prompt capture.
- Workspace portability check that identifies which task settings, instructions and artifacts can move to another device. Preview and explicitly approve each export before sharing it.

**Dependencies and acceptance:** follow Phases 14 through 17. Add tests for criteria evidence state, artifact provenance, independent review separation, notification transitions, decision-log persistence, usage-data labeling, health-history retention and export filtering. Verify Android lifecycle behavior, offline operation and owner-run Galaxy DeX notifications and review flows. Keep this phase proposed until implemented and validated.

### Phase 19 — Task intake, scheduling and workspace profiles
**Proposed scope, not implemented**
- Task inbox for requests captured from ClydeVibe, terminal handoff and shared notes. Review, edit, prioritize, dispatch or discard each item explicitly.
- Scheduled work windows that control when queued tasks may start, pause or retry. Show the next run time, allow manual override and require review before dispatching stale tasks.
- Deadline and priority tracking with clear blocked and at-risk states. Do not infer deadlines or silently change priority.
- Cross-device sync for explicitly selected task metadata. Keep project files and credentials local unless the owner explicitly includes them. Show destination and export contents before sync.
- Workspace profiles that save layout, preferred agents, failover order and project-specific tool settings, with preview and compatibility checks before applying.
- Chronological session handoff timeline for agent switches, checkpoints, retries and owner decisions, linked to existing activity evidence.
- Recovery drill that restores a selected checkpoint into an isolated preview session without modifying the active workspace or replaying commands.
- Accessibility review for DeX controls, task status and handoff dialogs, including keyboard navigation, screen-reader labels, focus order, contrast and larger text.

**Dependencies and acceptance:** follow Phases 14 through 18. Add tests for inbox state transitions, schedule boundaries and timezone changes, deadline status, sync filtering, workspace profile compatibility, timeline ordering, isolated recovery and accessibility semantics. Validate offline and Android lifecycle behavior, plus owner-run Galaxy DeX keyboard, mouse and assistive-technology flows. Keep this phase proposed until implemented and verified.

### Phase 20 — Workflow preview, change limits and recovery bundles
**Proposed scope, not implemented**
- Task dependency graph showing blockers, downstream work and the reason a task cannot start. Keep manual dependency overrides visible in task history.
- Automation dry run that previews providers, commands, files and approval points before execution. Do not execute commands or alter project state during preview.
- Owner-configurable change budget for files, lines and project areas. Pause for review when a limit is reached and show the measured changes before continuing.
- Build environment snapshot for tool versions, relevant nonsecret environment settings and build target, linked to task and result evidence. Exclude credentials and redact sensitive values.
- Task branch lifecycle with explicit branch creation, review, merge and cleanup steps. Never merge or delete a branch without owner confirmation and a clean identity check.
- Notification routing that lets the owner choose which task events appear in ClydeVibe, Android notifications or the DeX workspace. Preserve quiet-hours and per-event controls.
- Project readiness checks for Git state, available storage, required tools and provider sign-in before dispatch. Report each check and allow review of warnings.
- Recovery bundle export containing reviewed task metadata, selected checkpoints and evidence. Preview contents and destination, exclude credentials, and require explicit confirmation before writing or sharing.

**Dependencies and acceptance:** follow Phases 14 through 19. Add tests for dependency graph consistency, dry-run nonmutation, change-budget boundaries, environment redaction, branch identity and confirmation, notification routing, readiness diagnostics and recovery-bundle filtering. Verify interrupted export recovery and owner-run Galaxy DeX workflows. Keep this phase proposed until implemented and validated.

### Cross-phase product organization requirement — Progressive workspace UX
**Required for all provider, task and automation phases; not yet implemented for this proposed scope**
- Keep the primary screen centered on the current project and active task. Show only the next useful action for setup, dispatch, review or recovery.
- Group capabilities into a small number of clear destinations: Work for projects and tasks, Agents for providers and sessions, and Activity for handoffs, results and history. Keep DeX panes compact and preserve the terminal as a first-class surface.
- Reveal advanced failover rules, model preferences, schedules, change budgets, dependency graphs and portability controls only from the relevant task or workspace context. Use sensible defaults and progressive disclosure rather than placing every option on one screen.
- Use consistent names and state labels across phone and DeX. Distinguish suggested, running, blocked, awaiting owner, needs review and complete states. Show one primary action and keep secondary actions grouped.
- Explain provider and automation decisions in plain language at the point they occur. Keep detailed diagnostics and event history available on demand. Avoid duplicate controls in the dashboard, settings and agent command center.
- Provide first-run guidance and contextual help without blocking existing projects or terminal sessions. Allow the user to dismiss guidance and find it again from Help.
- Organize roadmap delivery into user-facing slices. Do not expose placeholder entries for unimplemented capabilities or mark a phase complete based on navigation and labels alone. Test information hierarchy, keyboard access, focus, text scaling and phone/DeX layouts with representative active, blocked and recovery states.

This is a cross-phase usability constraint. It does not add a new primary destination for every roadmap phase. Before adding UI, map each capability to an existing destination and document why a new destination is necessary.

### Concurrent agent continuity requirement — 2027-01-01

Codex, Grok, OpenCode and FreeBuff must keep shared documentation current while working concurrently. Before taking ownership, read the repository instructions and latest recovery handoff, inspect Git status, and append a short dated claim naming the files and task. Never claim files already owned by another agent. At meaningful milestones, record changed files, focused checks and outcomes. When usage is low or a provider is nearing its limit, immediately record current status, exact next step, unresolved failures and any work that must not be repeated. Before ending a slice, append tested results and release the claim. Store task context in the designated private checkpoint when available. Never record credentials, tokens, private screenshots or raw terminal transcripts. Each agent should reuse the same handoff and checkpoint conventions so another provider can resume without guesswork.
