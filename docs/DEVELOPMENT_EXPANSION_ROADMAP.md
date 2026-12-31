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

- Agent Operations Center refreshes visible session rows every two seconds while open, showing recent PTY output, successful PTY write age and output byte volume. These in-memory transport observations do not establish agent processing, token usage or completion. Lists that change while open show a refresh action; polling stops on dismissal.

- Peer-review handoff records whether the exact paste reached the local PTY write stream, with queued/confirmed/unconfirmed/legacy states. Transport evidence is independent of the user-reported review outcome, and stale callbacks cannot overwrite newer requests or outcomes. A successful local write does not demonstrate agent submission, response, or independent approval.

**Remaining:** independent review across other agent workflows, richer process-level activity evidence, and review evidence that proves reviewer origin rather than only captured terminal text.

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

- Reviewed repair now also accepts bounded rename-and-text-edit diffs with explicit destructive-operation confirmation, matching rename headers, validated text hunks, unchanged mode, collision checks and real Git check/apply/reverse-check regression coverage. Binary patches and mode changes on existing files remain rejected.

- Bounded execution-path analysis for retained redacted task logs: extracts failing Gradle tasks, the last 12 task steps, up to 40 relative source locations (Kotlin/Java, Maven compiler, TypeScript, C/C++/Go-style colon diagnostics, Rust arrows, Python tracebacks), up to 20 failed test identities (Gradle and pytest short summaries) and a small exception chain. Unsafe, absolute, hidden or traversal paths are refused; pytest parameter values are masked. Task triage and diagnosis prompts include the clues; source locations open only through the guarded project file check and select the reported line only after the file opens. Clues are not a verified root cause.

- Failed task triage links directly to retained reruns and repair verifications in newest-first order. Each comparison requires a unique, older failed run of the same task. Multi-step comparisons show the retained failure chain and the immediate parent output without executing commands.

- Triage and diagnosis prompts show up to 20 explicit task dependency edges from Gradle circular dependency reports. The parser stops at malformed branches and keeps execution order separate from dependency evidence.

- Retained workflow execution evidence now stores full workflow run and recipe UUIDs, one-based step and total alongside each task result. The read-only workflow view and failure diagnosis link only adjacent retained steps from the same unambiguous run after a verified successful preceding exit. Legacy display-only records, duplicates, malformed numeric metadata, out-of-order steps and missing history never create inferred edges. Missing steps remain explicitly unknown; sequence progression is not proof of causality or repair success.

- User-requested peer-review capture records a bounded redacted reviewer transcript excerpt only when reviewer text after the current handoff prompt cites the checked HEAD and patch SHA-256. A single verdict line is stored as terminal-text evidence. The capture does not change the user-reported outcome, prove reviewer independence, or authorize applying the patch.

**Remaining:** deeper execution-path analysis (structured task/source clues and exact observed workflow progression implemented above; broader cross-task causal graphs remain), broader repair formats, and independently verified review evidence beyond captured reviewer terminal text and the user-reported patch review.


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

- Read-only Yarn root lockfile consistency compares `package.json` declaration sections with root `yarn.lock` descriptors on bounded no-follow reads. Yarn Classic locks match `name@specifier` keys. Yarn Berry locks (`__metadata`) compare root `name@npm:specifier` descriptors only; workspace, file, link, portal, patch, virtual, git and URL descriptor forms remain unchecked, and a declaration whose lock entries use only those forms stays unchecked. Duplicate keys, symlinks, indented content before the first entry, and unsupported syntax fail closed. Lock-only packages, resolved versions, transitive dependencies, and full resolution are not compared. No yarn command runs and no file is changed.

- Read-only Bun text lockfile consistency compares `package.json` declaration sections with root workspace (`""`) specifier strings in `bun.lock` on bounded no-follow reads. Supported `lockfileVersion` integers when present are 0, 1, and 2; the `packages` map, binary `bun.lockb`, lock-only packages, resolved versions, transitive dependencies, and full resolution are not compared. JSONC comments and trailing commas are accepted. Duplicate keys, malformed JSON, symlinks, and unsupported syntax fail closed. No bun command runs and no file is changed.

- Read-only uv root lockfile consistency compares `pyproject.toml` `[project] dependencies` with the root `[[package]]` (`source = { virtual = "." }` or `{ editable = "." }`) `[package.metadata] requires-dist` specifier strings when that metadata is present on bounded no-follow reads. Specifier comparison ignores whitespace and clause order. Direct references, markers, and marker-only lock records stay unchecked. Lockfile `version` must be 1; duplicate root packages, repeated root dependency fields, symlinks, and unsupported syntax fail closed. A repeated unconditional requires-dist name with the same specifier is kept, and conflicting unconditional specifiers for one name stay unchecked. Without requires-dist, only root `dependencies` name presence is checked and present names are unchecked. `tool.poetry`, extras, lock-only packages, resolved versions, transitive dependencies, and full resolution are not compared. No uv command runs and no file is changed.

- Read-only NuGet root lockfile consistency compares root `PackageReference` declarations in a single root `*.csproj` with `type: Direct` entries in `packages.lock.json` on bounded no-follow reads. Manifest versions must be exact pins; ranges, wildcards, floating versions, missing versions, and `Condition` attributes remain unchecked. Lock `requested` strings compare with the manifest when they are an exact version or the minimum of `[version, )` or `[version]` ranges; other requested forms stay unchecked. `Directory.Packages.props`, multiple root project files, `Transitive`/`Project` lock entries, lock-only packages, resolved versions, restore state, and full resolution are not compared. Lockfile `version` must be 1. Duplicate names (case-insensitive), symlinks, malformed JSON/XML, and unsupported syntax fail closed. No dotnet or NuGet command runs and no file is changed.

- Read-only Gradle root lockfile consistency compares supported exact dependency declaration forms in a single root `build.gradle` or `build.gradle.kts` with `group:artifact` entries in root `gradle.lockfile` on bounded no-follow reads. Version catalog declarations remain unchecked. Project and file dependencies are not compared. Ranges, dynamic versions, and variables remain unchecked. A line that starts with a supported configuration name but is not a supported declaration form fails closed. Settings that include subprojects, both root build scripts or settings scripts, submodule lockfiles, lock-only coordinates, transitive dependencies, and full resolution are not compared. Declarations inside line or block comments are ignored. Duplicate lock keys, conflicting exact duplicate declarations, symlinks, malformed lock lines, and unsupported syntax fail closed. No Gradle command runs and no file is changed.

- Read-only Dart/Flutter pubspec lockfile consistency compares root `pubspec.yaml` `dependencies` and `dev_dependencies` declarations with direct hosted `pubspec.lock` `packages` entries on bounded no-follow reads. Supported forms are same-line exact version pins and indented `version:` blocks with an optional `hosted:` section. `path`, `git`, and `sdk` declarations and caret or other version constraints remain unchecked. A `dependency_overrides` section fails closed. Only `direct main` and `direct dev` hosted lock entries are compared; `path`, `git`, `sdk`, `transitive`, and `direct overridden` lock entries, lock-only packages, and full resolution are not compared. Duplicate names, conflicting exact versions across sections, duplicate lock package keys, symlinks, malformed indentation or YAML, and unsupported syntax fail closed. No pub, dart or flutter command runs and no file is changed; the check does not prove installed packages.

- Read-only CocoaPods root lockfile consistency compares supported `pod` declarations in root `Podfile` with top-level `PODS:` entries in `Podfile.lock` on bounded no-follow reads. Supported forms are `pod 'Name'` / `pod "Name"` lines with an optional exact version token; operators, ranges, and `:path`, `:git`, and `:podspec` options remain unchecked. Nested lock dependency lines, lock-only pods, subspec resolution, and full resolution are not compared. Duplicate pod or PODS names, tabs, symlinks, malformed indentation, a missing `PODS:` section, and unsupported syntax fail closed. No pod, ruby or CocoaPods command runs and no file is changed; the check does not prove installed pods.

- Read-only Mix root lockfile consistency compares supported dependency tuples in root `mix.exs` `def deps` / `defp deps` with `:hex` entries in `mix.lock` on bounded no-follow reads. Supported forms are two-element tuples with an exact version string or `==`-prefixed exact version; requirement operators, keyword options, and path, git, and github sources remain unchecked. A tuple line that begins like a dependency declaration but uses an unsupported form fails closed. Non-hex lock sources, lock-only packages, transitive dependencies, and full resolution are not compared. Duplicate dependency or lock names, symlinks, malformed map syntax, and unsupported syntax fail closed. No mix or Elixir command runs and no file is changed; the check does not prove installed packages.

- Read-only SwiftPM root lockfile consistency compares exact package pins in root `Package.swift` with `Package.resolved` versions on bounded no-follow reads. Supported exact forms are `.package(url: "...", exact: "1.2.3")`, `.package(url: "...", .exact("1.2.3"))`, and the same exact forms with a registry `id`. Optional `name:` labels are ignored. Single-line and bounded multi-line `.package(...)` declarations are compared. `from`, range, branch, revision, and path requirements stay unchecked, including the older `.branch(...)` and `.revision(...)` forms. Exact versions may include both a prerelease and build metadata. Source-control identities come from the repository URL name; registry identities come from the package id. A matching identity with a different repository location stays unchecked. Lock versions 1, 2, and 3 are read. Revision-only pins stay unchecked. Path labels may be `..` or contain spaces and stay unchecked. Conditional `#if` dependency construction, raw strings, duplicate identities, an identity that disagrees with a remote location, duplicate JSON keys, unsupported lock versions, symlinks, and unsupported package syntax fail closed. Nested block comments are ignored. Lock-only packages and full resolution are not compared. No swift or SwiftPM command runs and no file is changed; the check does not prove resolved checkouts.

- Read-only Deno root lockfile consistency compares exact `jsr:` and `npm:` entries in root `deno.json` or `deno.jsonc` `imports` with `deno.lock` specifier resolutions on bounded no-follow reads. Lock versions 3, 4, and 5 are read. Version 3 uses `packages.specifiers`; versions 4 and 5 use top-level `specifiers`. Exact versions may include both a prerelease and build metadata. Ranges, tags, and non-registry imports stay unchecked. `deno.jsonc` comments and trailing commas are accepted. A boolean `lock` setting uses the default `deno.lock` path. A workspace manifest, an external `importMap`, both config files, a custom lock path, duplicate JSON keys, symlinks, and unsupported syntax fail closed. `scopes`, `package.json` dependencies, integrity hashes, lock-only specifiers, and full resolution are not compared. No deno command runs and no file is changed; the check does not prove installed packages.

- Read-only Conan root lockfile consistency compares exact references in root `conanfile.txt` `[requires]`, `[tool_requires]`, `[test_requires]`, and `[build_requires]` with `conan.lock` recipe versions on bounded no-follow reads. Lock versions 0.5 and 0.4 are read. Version 0.5 uses `requires` and `build_requires`; version 0.4 uses `graph_lock.nodes` references and skips the consumer node. Ranges and unversioned references stay unchecked. A lock that records more than one version for the same package name stays unchecked. A pinned recipe revision may be present on the manifest reference and is not compared. Both `conanfile.txt` and `conanfile.py`, `conanfile.py` alone, duplicate names, duplicate JSON keys, symlinks, and unsupported syntax fail closed. Recipe revisions, package ids, lock-only packages, and full resolution are not compared. No conan command runs and no file is changed; the check does not prove installed packages.

- Read-only Carthage root lockfile consistency compares exact quoted `github`, `git`, and `binary` declarations in root `Cartfile` with `Cartfile.resolved` entries on bounded no-follow reads. GitHub identity uses the lowercased `org/repo` text. Git and binary identity uses the lowercased URL with a trailing slash and `.git` suffix removed. Only `==` exact Cartfile versions compare when the resolved token is an exact version string. Exact versions may include both a prerelease and build metadata. Ranges, branches, commit pins, unquoted locations, and resolved commit hashes or other non-version lock tokens stay unchecked. `platform` lines, `#` comments, and blank lines are ignored. Duplicate Cartfile or resolved identities, unterminated quotes, symlinks, and malformed lines fail closed. Lock-only resolved dependencies and full resolution are not compared. No carthage command runs and no file is changed; the check does not prove installed frameworks or hardware acceptance.

- Read-only Paket root lockfile consistency compares exact `nuget` declarations in root `paket.dependencies` with `paket.lock` NUGET package entries on bounded no-follow reads. Supported forms are `nuget Name 1.2.3` and `nuget Name == 1.2.3`. Exact versions may include both a prerelease and build metadata. Ranges, other nuget requirement operators, non-nuget sources, and single-component versions stay unchecked. `group` sections fail closed. Nested lock constraint lines are not compared. Paket directives such as `source`, `framework`, and `storage` are ignored; `//` comments and blank lines are ignored. Only the `NUGET` lock group is compared; `GITHUB`, `GIT`, and other lock groups are ignored. Package identity is case-insensitive. Lock entries with a non-exact parenthesized version stay unchecked. Duplicate dependency or NUGET lock identities, symlinks, malformed supported lines, and unsupported syntax fail closed. Lock-only packages and full resolution are not compared. No paket command runs and no file is changed; the check does not prove restored packages.

- Read-only Helm root lockfile consistency compares exact dependency versions in root `Chart.yaml` with `Chart.lock` dependency versions on bounded no-follow reads. Report rows use the alias when one is present, and comparison uses the chart name. Ranges and other non-exact versions stay unchecked. Duplicate identities, unterminated quotes, symlinks, and malformed dependency fields fail closed. Lock-only charts and full resolution are not compared. No helm command runs and no file is changed; the check does not prove downloaded charts.

- Read-only Crystal root lockfile consistency compares exact dependency versions in root `shard.yml` `dependencies` and `development_dependencies` with `shard.lock` shard versions on bounded no-follow reads. Branches, commits, tags, paths, and other non-exact versions stay unchecked. A lock entry without an exact version stays unchecked. Duplicate shard names, symlinks, and malformed fields fail closed. Lock-only shards and full resolution are not compared. No shards command runs and no file is changed; the check does not prove installed shards.

- Read-only Cabal freeze consistency compares exact `==` constraints in root `cabal.project` with pins in `cabal.project.freeze` on bounded no-follow reads. Both `name ==version` and `any.name ==version` forms compare, and package identity is case-insensitive. Ranges, flag constraints, and `.cabal` `build-depends` stay unchecked. Freeze flag lines are ignored. Duplicate constraints, duplicate freeze pins, a repeated `constraints` field, symlinks, and unsupported freeze constraints fail closed. Freeze-only pins and full resolution are not compared. No cabal command runs and no file is changed; the check does not prove a resolved build plan.

- Read-only Stack lock consistency compares root `stack.yaml` `extra-deps` Hackage `name-version` pins with completed Hackage versions in `stack.yaml.lock` on bounded no-follow reads. Optional `@rev` and `@sha256` suffixes are ignored for the version comparison. Git, GitHub, archive, and other source extra-deps stay unchecked. Snapshot packages recorded only in the lock file are not compared. Duplicate extra-deps, duplicate lock package names, symlinks, and malformed pins fail closed. No stack command runs and no file is changed; the check does not prove a resolved build plan.

- Read-only Julia manifest consistency compares root `Project.toml` `[deps]` names with `Manifest.toml` `[[deps.Name]]` versions on bounded no-follow reads. Only an exact `[compat]` pin of the form `=1.2.3` compares, and the Project.toml UUID must match the manifest UUID. Caret, tilde, bare, and comma-separated compat ranges stay unchecked. Manifest format 2.1 registry fields are accepted. A version-specific `Manifest-v*.toml` beside `Manifest.toml` fails closed. Duplicate deps, duplicate manifest packages, symlinks, and malformed entries fail closed. Manifest-only packages and full resolution are not compared. No julia or Pkg command runs and no file is changed; the check does not prove an instantiated environment.

- Read-only Gleam manifest consistency compares root `gleam.toml` `[dependencies]` and `[dev-dependencies]` with `manifest.toml` package versions on bounded no-follow reads. A bare Hex version or an `==` pin compares. Ranges, path dependencies, and git dependencies stay unchecked. A package listed in both dependency sections, duplicate manifest packages, symlinks, and malformed entries fail closed. Lock-only packages and full resolution are not compared. No gleam command runs and no file is changed; the check does not prove resolved or downloaded packages.

- Read-only Nimble lockfile consistency compares exact `==` pins in the single root `.nimble` file with `nimble.lock` package versions on bounded no-follow reads. Ranges, bare names, URL requirements, and `#head` requirements stay unchecked. Conditional `when` or `feature` requirements, multiple root `.nimble` files, a lock version other than 2, duplicate requirements, duplicate JSON keys, symlinks, and malformed entries fail closed. Lock-only packages and task lock graphs are not compared. No nimble command runs and no file is changed; the check does not prove installed packages.

- Read-only Rebar lockfile consistency compares root `rebar.config` deps with `rebar.lock` on bounded no-follow reads. Only a dependency written as an exact version string compares with the locked Hex package version. Bare names, requirement operators, renamed packages without an exact version, and git or mercurial sources stay unchecked. More than one `deps` list, duplicate names, symlinks, and malformed entries fail closed. Profile dependency lists, lock-only packages, and full resolution are not compared. No rebar3 command runs and no file is changed; the check does not prove fetched dependencies.

- Read-only PDM lockfile consistency compares `pyproject.toml` `[project] dependencies` exact `==` pins with registry `[[package]]` versions in `pdm.lock` on bounded no-follow reads. Lock `lock_version` must be present with major version 4. Ranges, markers, extras, direct references, optional and dev dependency groups, and path, git or URL lock entries stay unchecked. A repeated package name is accepted only when every entry has the same version, because PDM records extras variants separately. Conflicting versions, unsupported lock versions, symlinks, and malformed package entries fail closed. Lock-only packages, file hashes, transitive dependencies, and full resolution are not compared. No pdm, pip or resolver command runs and no file is changed; the check does not prove installed state or integrity.

- Read-only DUB selection consistency compares root `dub.json` dependencies with `dub.selections.json` on bounded no-follow reads. A bare version or an `==` pin compares with the selected version string. A subpackage dependency compares with its parent package selection. Ranges, branch pins, path and repository dependencies, and configuration dependencies stay unchecked. `dub.sdl`, a selections `fileVersion` other than 1, duplicate JSON keys, symlinks, and malformed entries fail closed. Lock-only packages and full resolution are not compared. No dub command runs and no file is changed; the check does not prove fetched packages.

- Read-only renv lockfile consistency compares exact `pkg (== version)` pins in root `DESCRIPTION` `Depends`, `Imports`, `Suggests`, and `LinkingTo` fields with `renv.lock` `Packages` versions on bounded no-follow reads. Continuation lines that begin with whitespace are joined before parsing. Bare names, ranges, and other constraint operators stay unchecked. The `R` dependency in `Depends` is ignored. Duplicate package names across those fields, a repeated dependency field, duplicate JSON keys, a `Package` field that does not match its object key, a missing `Packages` object, symlinks, and malformed entries fail closed. Package versions may use the CRAN hyphen form such as `1.2-3`. Bioconductor, GitHub, and other non-CRAN lock sources still compare by `Version` when the declaration is an exact pin. Lock-only packages, installed state, and full resolution are not compared. No R, renv, or package manager command runs and no file is changed.

- Read-only Packrat lockfile consistency compares exact `pkg (== version)` pins in root `DESCRIPTION` `Depends`, `Imports`, `Suggests`, and `LinkingTo` fields with `packrat/packrat.lock` `Package` versions on bounded no-follow reads. The `packrat` directory must be a real directory, not a symlink. Continuation lines that begin with whitespace are joined before parsing. Bare names, ranges, and other constraint operators stay unchecked. The `R` dependency in `Depends` is ignored. `PackratFormat` must be a `1.x` value. Duplicate package records, duplicate fields, a missing `Package` or `Version`, a symlinked lockfile or directory, and malformed entries fail closed. Package versions may use the CRAN hyphen form such as `1.2-3`. CRAN, GitHub, and other lock sources still compare by `Version` when the declaration is an exact pin. Lock-only packages, installed state, and full resolution are not compared. No R, Packrat, or package manager command runs and no file is changed.

- Read-only opam lockfile consistency compares exact `depends` pins in a single root `*.opam` file with the matching root `*.opam.locked` versions on bounded no-follow reads. A pin written as `"name" {= "version"}` compares. Bare names, ranges, and constraints without an exact version stay unchecked. Filter flags such as `with-test` do not change an exact version comparison. Package names may use mixed case, as in `menhirCST`. Locked versions may use opam forms such as `v0.18~preview.130.91+190` and virtual package versions such as `base`. More than one root opam file or lockfile, a lockfile whose name does not match the manifest, a locked dependency without an exact version, duplicate names, symlinks, and malformed entries fail closed. `depopts`, lock-only packages, and full resolution are not compared. No opam command runs and no file is changed.

- Read-only cpanfile snapshot consistency compares exact `==` pins in root `cpanfile` `requires`, `test_requires`, and `author_requires` with module versions in `cpanfile.snapshot` `provides` entries on bounded no-follow reads. Pins inside `on` and `feature` blocks compare the same way. A bare CPAN version is a minimum version and stays unchecked, as does a bare module name. Range operators such as `>=1.011` stay unchecked. The `perl` requirement is ignored. Snapshot header must be carton format `1.0`. Module names may include digits after `::`, and versions may use a leading `v` or an underscore trial form such as `0.085_04`. A provides version of `undef` fails closed when an exact pin names that module. Duplicate module declarations, symlinks, and malformed entries fail closed. Conflicting snapshot versions fail closed only when an exact pin names that module. `recommends`, `suggests`, `conflicts`, lock-only modules, and full resolution are not compared. No carton, cpanm, or package manager command runs and no file is changed.

- Read-only Homebrew lock consistency compares root `Brewfile` `brew`, `cask`, and `tap` entries with `Brewfile.lock.json` on bounded no-follow reads. A `version:` pin compares with the locked formula or cask version. An unpinned name stays unchecked when the lock contains it, and is missing when the lock does not. Tap names compare after removing a `homebrew-` repository prefix, and a present tap stays unchecked because the lock records a revision. Optional `trusted:` tap flags are accepted. Duplicate entries, duplicate JSON keys, symlinks, and malformed lines fail closed. `mas`, `vscode`, `whalebrew`, lock-only entries, bottle checksums, and full resolution are not compared. No brew or package manager command runs and no file is changed.

- Read-only conda-lock consistency compares root `environment.yml` or `environment.yaml` conda and pip declarations with `conda-lock.yml` package versions on bounded no-follow reads. An `==` pin compares with the locked version. A bare name, a conda `=` pin, and a range stay unchecked when the lock contains the package, and are missing when the lock does not. Pip names compare after PEP 503 normalization. Both environment file names, duplicate declarations, conflicting locked versions for an exact pin, symlinks, and malformed entries fail closed. Channels, platforms, hashes, lock-only packages, and full resolution are not compared. No conda, conda-lock, or package manager command runs and no file is changed.

- Read-only flake.lock consistency compares supported root `flake.nix` input declarations with `flake.lock` root inputs on bounded no-follow reads. Supported forms are dotted `inputs.name.url` lines, dotted input blocks, and an `inputs = { ... }` attribute set. A URL that pins a 40-character revision compares with the locked revision. An input without that pin stays unchecked when the lock contains it, and is missing when the lock does not. Follows overrides are accepted and not compared. Duplicate inputs, duplicate JSON keys, symlinks, block comments, and malformed declarations fail closed. Transitive nodes, nar hashes, and full resolution are not compared. No nix or package manager command runs and no file is changed.

- Generated-file source mapping accepts a 1-based line and column in a saved local generated text file and resolves that position through a trailing local version-3 source map, including bounded index maps with local section maps. The original file and line open in the editor only when the resolved path stays inside the project and the file is an existing guarded text file. Malformed mappings, negative original lines, missing or fractional index offsets, duplicate section offsets, remote or unsafe sources, unsaved editor text, and positions that do not map fail closed. The dialog states that this does not map rendered preview pixels, WebView touch points, or dynamic routes.

**Remaining:** broader dependency management across package managers, reviewed dependency mutations (root npm, Go, Python requirements, Pipfile, pyproject.toml, Rust/Cargo, Gradle version catalog, Maven pom.xml, Composer and Ruby Gemfile slices implemented above; lockfile/dependency resolution and other managers remain — static consistency reporting implemented above for npm, Go, Composer, Cargo, Pipfile, Poetry, Bundler, static pnpm root-importer consistency, static Yarn Classic and Berry root descriptor consistency, static Bun text workspace specifier consistency, static uv root requires-dist specifier consistency, static NuGet `packages.lock.json` consistency, static Gradle root `gradle.lockfile` consistency, static Dart/Flutter pubspec consistency, static CocoaPods `Podfile.lock` consistency, static Mix `mix.lock` consistency, static SwiftPM `Package.resolved` consistency, static Deno `deno.lock` consistency, static Conan `conan.lock` consistency, static Carthage `Cartfile.resolved` consistency, static Paket `paket.lock` consistency, static Helm `Chart.lock` consistency, static Crystal `shard.lock` consistency, static Cabal `cabal.project.freeze` consistency, static Stack `stack.yaml.lock` consistency, static Julia `Manifest.toml` consistency, static Gleam `manifest.toml` consistency, static Nimble `nimble.lock` consistency, static Rebar `rebar.lock` consistency, static PDM `pdm.lock` consistency, static DUB `dub.selections.json` consistency, static renv `renv.lock` consistency, and static Packrat `packrat/packrat.lock` consistency, static opam `*.opam.locked` consistency, static cpanfile `cpanfile.snapshot` consistency, and static Homebrew `Brewfile.lock.json` consistency, and static conda-lock `conda-lock.yml` consistency, and static flake.lock consistency; full resolution remains), and richer preview-to-editor workflow (linked local HTML and CSS assets implemented above; local trailing source maps and bounded local index source maps now list existing original text files; generated-file line/column mapping is implemented above, while rendered preview pixel coordinates and dynamic routes remain unmapped). SQLite editing is now explicit, validated, and transactional.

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

**Implemented next slice:** automatic Release Lab capture of the reviewed smoke report file after a successful smoke command. The capture accepts exactly one confined `.clydevibe/device-tests` report, requires unique install/launch/screenshot lines, and binds the report's APK and screenshot digests to the reviewed APK and saved screenshot. Passing report evidence is stored separately from the smoke command and screenshot-content checks. It does not prove UI behavior, hardware acceptance or release approval.

**Remaining:** additional authorized automated trigger policies and automatic capture for richer smoke/test workflows.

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

- Bounded remote artifact retrieval. Remote file previews offer **Retrieve file** for one non-sensitive regular file up to 8 MiB; the host-side Python helper traverses with `O_NOFOLLOW` directory handles and emits framed base64 with SHA-256 and size. The local parser enforces output and decoded-size limits, rejects malformed/duplicate framing, verifies the digest, and saves without overwrite into the project's ignored `.clydevibe/remote-artifacts` folder. Before transferring payload bytes, inspect size and SHA-256 on the host and require fresh explicit confirmation (five-minute review window). Retrieval rejects changed content and changed local project identity; host-side reads reject changing file identity and symbolic links in root path components. Requires existing trusted noninteractive SSH and Python 3 on the host; retrieval does not verify trust, provenance or executable safety.

- Successful tracked runs and completed sequences offer **Browse outputs** on the same SSH profile. Browse options allow selecting one to five eligible files on the current page. Each file requires its own size and digest review, destination confirmation and explicit continuation. Cancellation or failure ends the queue. The browser shows current files and makes no claim about which ones the task created. The reviewed destination must still be an existing canonical directory; deleted or redirected projects and changed SSH form identity stop artifact selection instead of silently creating project directories. Recovery terminal launches revalidate the reviewed local project, including manually selected connections.

**Remaining:** broader recipe portability/reconnect workflows, artifact provenance and broader remote editor capabilities; live-network acceptance requires an authorized SSH host.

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

**Remaining:** validated offline model availability for supported devices/languages, dedicated wake-word model, deeper context-specific commands in secondary panels beyond repair-patch review, and Galaxy battery/DeX acceptance testing.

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

**Remaining:** physical-device validation of USB permission forwarding, reviewed project-specific Gradle signing configuration (implemented slice listed above; pending Codex review), and richer app-run/debug feedback and instrumentation.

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
