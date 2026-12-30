# Codex handoff — ClydeVibe continuation

Date: 2026-12-30
Application ID: `dev.clydevibe`
Primary repository: https://github.com/CKissinger1988/ClydeVibe

## 1. Starting commit and repository state

- Starting `origin/main`: `9b461f2` — `Add persisted workflow review schedules and standalone task event reminders (#190)`.
- Open pull requests at handoff start: `#191` (`fix/external-launch-review`, head `c65809d`) and `#192` (`fix/foreground-wake-routing`, head `13ab70e`).
- Open issues: `#167` (agent handoff directive) and `#171` (post-handoff regression review).
- Current local branch: `integration/roadmap-continue`.
- Local branch state: clean after this handoff commit. The branch has **not** been pushed because this environment has no GitHub credential or connected GitHub app. `origin/main` is still `9b461f2` on GitHub.
- No legacy branding strings were found in repository text. An old `AgentTerm-debug*.apk` asset still exists on the historical `v0.1.0-debug` GitHub release and needs cleanup when GitHub access is available.
- Audit confirmed that the static findings in `#171` are addressed in current source: OpenCode curl timeouts, ELF64 magic/class/endian checks, PATH-shadow rejection, private LXQt runtime directories, immutable extended-attribute fail-closed replacement, independent desktop extra-key visibility, scrollable popup bounded to window bounds, and capability-filtered terminal context actions. No new code was needed for those findings; `#171` still needs final PR/issue closure with GitHub access.

## 2. Completed implementations in this continuation

### Open PR integration

- Merged `#191` locally: exported launcher command and voice extras now need bounded full-text foreground review; internal nonexported handoffs use exact one-time expiring tokens; shared-text preview is complete and bounded.
- Merged `#192` locally and resolved two conflicts with newer `main`:
  - `ProjectIdeActivity.onResume()` now keeps both the signature-protected wake receiver registration and the newer persisted workflow review-reminder poll.
  - Phase 10 roadmap text keeps both the external-launch review record and the signature/ticket wake-dispatch record.
- Preserved both PRs' feature behavior and regression tests.

### Background review reminders for workflow recipes

- Added `WorkflowRecipeStore` to share bounded recipe serialization between the IDE and background receivers.
- Added `WorkflowReminderPolicy` for:
  - Scheduled-only alarm times, with a one-second catch-up after missed delivery.
  - Revalidation of the stored project, recipe, trigger kind, due time and current clock before notification.
  - Stable 31-bit notification IDs that avoid the wake-service notification ID.
  - Collision-resistant full SHA-256 request keys for alarm/dismiss intents.
- Added `WorkflowReminderScheduler` and receivers:
  - Uses inexact `AlarmManager.setAndAllowWhileIdle`, so no exact-alarm permission is requested.
  - Posts a private notification on the `workflow_review_reminders` channel with **Open** and **Dismiss reminder** actions.
  - Dismiss removes only that recipe's one-shot scheduled trigger; it never starts a task or workflow step.
  - Boot completed, package replaced, time changed and timezone changed restore pending alarms.
  - Removed, edited, acknowledged or stale reminders cancel pending alarms and notifications.
- `ProjectIdeActivity` now writes recipes through the shared store, reschedules affected alarms on every recipe change, restores this project's pending alarms when the IDE opens, and explains background delivery limits in the trigger dialog.
- Added `RECEIVE_BOOT_COMPLETED` and declared the internal reminder receiver plus system-only resync receiver in `AndroidManifest.xml`.
- Limitations are documented in the UI, README and roadmap: delivery is inexact, requires notification permission, can be delayed by Doze/battery optimization, and is cleared by Android force-stop until the app starts again. No automated task execution was added.

### Automatic smoke-command result capture in Release Lab

- Extended `ReleaseLabHistory` with a distinct `SMOKE_COMMAND` check and an explicit `Source`:
  - `USER` records keep the existing user-reported behavior and cannot claim the automated smoke check.
  - `AUTOMATED_SMOKE_COMMAND` records cannot change their check type.
  - Encoding adds an eleventh field for the source; older 9- and 10-field records remain readable as `USER` records.
- The reviewed Android smoke flow now passes the exact inspected APK metadata to the device command runner. On completion, it records zero exit as `Passed`, nonzero exit as `Failed`, and unavailable/runtime-error results as `Blocked`.
- Release Lab history labels automated records as `command exit`, explains that capture comes from the reviewed process exit status, and keeps them distinct from user-reported phone/DeX/external-display results.
- This is not screenshot-content verification, UI testing, installation proof, hardware acceptance, signing trust or release approval.

## 3. Modified and added files

Merged PR files (preserved from `#191` and `#192`):

- `app/src/main/java/dev/clydevibe/MainActivity.kt`
- `app/src/main/java/dev/clydevibe/obd/ObdWorkbenchActivity.kt`
- `app/src/main/java/dev/clydevibe/obd/CalibrationWorkbenchActivity.kt`
- `app/src/main/java/dev/clydevibe/ui/ProjectIdeActivity.kt`
- `app/src/main/java/dev/clydevibe/ui/ExternalLaunchReview.kt`
- `app/src/main/java/dev/clydevibe/ui/ApiWorkbenchActivity.kt`
- `app/src/main/java/dev/clydevibe/ui/DatabaseWorkbenchActivity.kt`
- `app/src/main/java/dev/clydevibe/ui/EnvironmentWorkbenchActivity.kt`
- `app/src/main/java/dev/clydevibe/ui/LinuxDesktopActivity.kt`
- `app/src/main/java/dev/clydevibe/voice/HeyClydeWakeService.kt`
- `app/src/main/java/dev/clydevibe/voice/VoiceCommandRouter.kt`
- `app/src/main/java/dev/clydevibe/voice/WakeDispatchGate.kt`
- `app/src/main/java/dev/clydevibe/voice/WorkbenchWakeNavigation.kt`
- `app/src/main/AndroidManifest.xml`
- Tests: `ExternalLaunchReviewTest.kt`, `WakeDispatchGateTest.kt`

Continuation changes in commit `806837a`:

- Added `app/src/main/java/dev/clydevibe/ui/WorkflowRecipeStore.kt`
- Added `app/src/main/java/dev/clydevibe/ui/WorkflowReminderPolicy.kt`
- Added `app/src/main/java/dev/clydevibe/ui/WorkflowReminderScheduler.kt`
- Added `app/src/main/java/dev/clydevibe/ui/WorkflowReminderReceiver.kt`
- Added tests `WorkflowRecipeStoreTest.kt`, `WorkflowReminderPolicyTest.kt`
- Extended `ReleaseLabHistory.kt`, `ReleaseLabHistoryTest.kt`, `ProjectIdeActivity.kt`
- Updated `AndroidManifest.xml`, `README.md`, `docs/DEVELOPMENT_EXPANSION_ROADMAP.md`
- Added this handoff document.

Architectural decisions:

- Keep reminder policy pure and JVM-testable; keep Android alarm/notification code thin.
- Store only recipe identifiers/paths in alarm extras, and always re-read persisted recipes before notifying so stale or tampered extras cannot trigger an action.
- Keep automated command evidence separate by schema field rather than merging it into user-reported results.
- Preserve backward decoding for older Release Lab records and existing workflow recipe preferences.

## 4. Tests performed and actual results

Environment provisioned outside the repository under `/workspace/chats/6bbd02223ad46e9f912fdc95/.toolchain`: Temurin JDK 17.0.21.1, Android SDK platform 35, build-tools 35.0.0, platform-tools. Builds used `-Pclydevibe.prebuiltNative=true` so the checked-in native libraries were packaged.

- `sh ./tools/test-scripts.sh` — **passed** after both continuation slices, including embedded helper, fake ADB, desktop, OpenCode ELF/retry and smoke-flow checks.
- `./gradlew --no-daemon -Pclydevibe.prebuiltNative=true testDebugUnitTest assembleRelease` — **BUILD SUCCESSFUL**.
  - 62 test classes, **300 tests**, 0 failures, 0 errors, 0 skipped.
  - Includes new reminder policy/store tests and Release Lab automated-source tests.
- Shell tests and Gradle run again after the Release Lab changes; both passed.
- `apksigner verify --verbose --print-certs` on the local release APK — **Verifies** with APK Signature Scheme v2, one debug signer (`CN=Android Debug`).
- APK contains `lib/arm64-v8a/libclydevibe.so` and `assets/proot/proot-aarch64.tar`.

Not performed in this environment:

- No physical Samsung Galaxy, DeX, external display, keyboard/mouse, vehicle, SSH-host or notification-delivery hardware test.
- No emulator/UI interaction or visual regression run.
- No CI chroot provisioning or LXQt smoke run (CI workflow unchanged; local environment lacks root/sudo).
- No GitHub CI run for the local merge commit or continuation commit because the branch could not be pushed.
- No automated test can prove that Android AlarmManager delivers at a desired wall-clock time under a specific OEM battery policy.

## 5. Commits, branches and pull requests

Local branch: `integration/roadmap-continue`, based on `main` at `9b461f2`.

- `1ea1ad1` — Merge PR `#191` (`c65809d`) into the integration branch.
- `ef1efcb` — Merge PR `#192` (`13ab70e`) after resolving the `ProjectIdeActivity.kt` and roadmap conflicts.
- `806837a` (`806837a556054b034a8d9607347aadbe980ae29d`) — Schedule review-only workflow reminders and capture smoke command results.
- A final documentation-only commit adds this handoff file; see `git log -1`.

GitHub PR `#191` and `#192` remain open on GitHub until the branch is pushed and the PRs are merged/closed with an authenticated account.

## 6. APK build and release information

- Local artifact: `app/build/outputs/apk/release/app-release.apk`
- Local size: 2.9 MiB.
- Local SHA-256: `f1e136879e4dc5e73de6dee1e28d5c14e64374dafe020776b4ed4fd223cadad8` (from the local build before the final handoff-only commit; no application code changed after this build).
- `versionCode`: `30400`
- `versionName`: `1.0.3-alpha.30400`
- `package`: `dev.clydevibe`; minSdk 26; targetSdk 28; compileSdk 35.
- Signer: local debug key only. This APK is **Alpha**, is not an in-place update for any existing build with a different signer, and is not published.
- No direct public APK download URL exists for this continuation because GitHub push/release publishing is blocked by missing GitHub credentials. The existing GitHub releases do not contain this build.
- No stable signing credentials were read, created or exposed. Stable signing and final DeX acceptance remain deferred.

## 7. Remaining roadmap requirements

The canonical list remains in `docs/DEVELOPMENT_EXPANSION_ROADMAP.md`. Unfinished work includes:

- Authorized automated trigger policy for workflows; optional exact-time notification flow if owner wants stricter timing.
- Cryptographic signing-key rotation lineage verification in Release Lab; optional proof-of-rotation parsing is not implemented.
- Automatic capture for direct install-only and richer test workflows, plus screenshot-content verification.
- Broader dependency management and reviewed dependency mutations across package managers; richer preview-to-editor mapping.
- Durable reusable remote recipes, artifact retrieval orchestration, broader remote editor capabilities, and live authorized SSH acceptance.
- Direct authorized Android USB permission forwarding into the Linux environment.
- Reviewed project-specific Gradle signing configuration; project key bootstrap exists, but Gradle signing is not automatically configured.
- Independent review evidence beyond local PTY delivery, deeper execution-path analysis, broader repair formats and richer process-level agent activity.
- Dedicated wake-word model, validated offline model availability, deeper context-specific wake commands, and Galaxy battery acceptance.
- OBD-II service/actuator tests, manufacturer-specific profiles, trusted calibration maps/scaling, validated vehicle-specific programming/recovery/stable-power interlocks. No safety-system or emissions defeat workflows.
- Physical Samsung Galaxy/DeX acceptance for LXQt, resizing, multi-window, keyboard/mouse, pointer context menus, notification delivery and sustained operation.
- Google Assistant system integration is not present; “Hey Clyde” remains an app-local foreground SpeechRecognizer experience. No Google Actions project or Assistant account setup was added.

## 8. Known issues and genuine blockers

- **GitHub authentication is absent.** The workspace has no token, no connected GitHub app, and the clone uses HTTPS without credentials. Commit pushing, PR merging/closure and release publishing cannot run until the owner connects GitHub or provides an authenticated environment. Do not paste tokens into chat or files.
- **Test signing secrets are not configured** in this environment. CI Alpha publication requires the repository's persistent test-signing secrets; local builds use the debug signer.
- **Physical hardware testing** remains owner-only. No hardware acceptance is claimed.
- **PR #192 conflict** was resolved locally and tested, but GitHub will continue to show the PR as conflicted/open until the integration branch is pushed or a conflict-resolved branch is pushed and merged.
- **Notification delivery** depends on Android permission, OEM battery settings and Doze; inexact delivery is expected. Force-stop clears pending alarms until relaunch. These are documented product limits, not hidden failures.

## 9. Exact recommended next development steps

1. Connect GitHub authentication in Freebuff, then push `integration/roadmap-continue` from this workspace or push a clean branch containing it. Run CI on the exact head. If green, merge/close `#191` and `#192` as appropriate and merge the continuation into `main`.
2. After GitHub access exists, delete the legacy `AgentTerm-debug*.apk` assets from the old `v0.1.0-debug` release, review/close issue `#171` with a note that its findings were verified, and check issue `#167` for any newer owner instructions.
3. Produce one Alpha APK from the merged `main` CI run. Copy its direct asset URL into the handoff/issue. Do not promote to stable until stable signing and Galaxy/DeX hardware acceptance are complete.
4. Continue with a focused security slice: implement APK Signing Block v2/v3 proof-of-rotation parsing and signature verification in a bounded copy/temp artifact path, exposed through Release Lab as explicit cryptographic lineage evidence separate from fingerprint comparison. Add fixtures from the Android build-tools/apksigner test tooling and negative/tamper tests.
5. Then continue the remaining roadmap in order: background authorized trigger policy (with explicit foreground approval semantics), direct install result capture, project-specific Gradle signing review flow, durable remote recipes/artifact choreography, USB forwarding, voice model/provider improvements, and validated OBD-II extensions. Keep each slice independently tested and documented; never claim hardware acceptance from CI.
