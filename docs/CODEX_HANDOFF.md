# Codex handoff — ClydeVibe continuation

Date: 2026-12-31
Application ID: `dev.clydevibe`
Primary repository: https://github.com/CKissinger1988/ClydeVibe

**Advisory remote artifact provenance, 2026-12-31** — PR #346 on `cursor/remote-artifact-provenance-dbee` head `92d4e7f61bebebc1aad2c68850be012e9e5abced` writes `<name>.provenance.json` beside a successfully retrieved remote artifact. The record stores the local name, reviewed remote path, size, SHA-256, retrieval time, and non-secret project and SSH profile bindings. It does not store the host, username, credentials, or file contents. An existing or symbolic-link provenance file fails closed, and a failed provenance write removes only the files that save created. The record is advisory and does not verify trust, authenticated build provenance, or executable safety. Local `sh tools/test-scripts.sh` passed. Local `testDebugUnitTest` passed: 93 classes, 501 tests, 0 failures. #346 is open and not merged. Current-head CI `53065094093` is still in progress. Stronger artifact provenance, recipe portability, remote editor capabilities, live SSH acceptance, hardware acceptance, and the other remaining roadmap items stay listed. `origin/main` is still `a635105`. #344 head `2f6981e921dc52a0f258234540eabcb7b76009b3` passed current-head `build-and-test` run `53064115149`; earlier CI `53062808273` on `7baf6d5` is not current-head evidence. #344 is not merged. #345 head `24afce9` CI `53064721740` and handoff head `56f8894` CI `53064767042` were still in progress. #251 stays unmerged until this handoff matches main and current-head CI passes. This does not claim roadmap completion, stable signing, or Galaxy/DeX acceptance.

**Process activity evidence, 2026-12-31** — PR #345 on `cursor/agent-process-activity-dbee` head `24afce9e96e4c7d2c217e99fa666ca5d95f07b3a` records the local PTY child process id and observed running state in the metadata-only agent activity journal. Legacy journal rows still load. Local `sh tools/test-scripts.sh` passed. Local `testDebugUnitTest` passed: 93 classes, 502 tests, 0 failures. #345 is open and not merged. Current-head CI still needs to be confirmed. Further process-level evidence, independent review, reviewer-origin proof, hardware acceptance, and the other remaining roadmap items stay listed. This does not claim roadmap completion.

**Roadmap continuation, 2026-12-31** — The user asked to continue toward roadmap completion and to keep documentation updated at all times. Unimplemented features and roadmap items added by other agents stay listed until implemented. `origin/main` is still `a635105`. #344 head `2f6981e` CI `53064115149` and handoff head `b8db29b` CI `53064240400` were still in progress. Neither PR is merged. The next independent slice is richer process-level agent activity evidence: record the local PTY process id and observed running state in the metadata-only journal, without commands or terminal output. Hardware acceptance, stable signing, and the other remaining roadmap items stay open. This does not claim roadmap completion.

**Documentation review and remaining CI, 2026-12-31** — A documentation review of the Grok and Freebuff slice found stale agent lists and incomplete MCP, skill, voice, update, and shortcut notes. Those corrections are on PR #344 head `2f6981e921dc52a0f258234540eabcb7b76009b3`. Earlier #344 CI `53062808273` on `7baf6d5` is not current-head evidence after that commit. Current-head CI `53064115149` was still in progress. #344 is not merged. Galaxy/DeX acceptance remains open. Live current-head `build-and-test` success was also verified for the previously unconfirmed restacked heads: #269 `76d124e` run `53060009690`, #270 `30806c4` run `53060053781`, #273 `ff97c41` run `53060001167`, #274 `2f75678` run `53060066570`, #275 `96dd868` run `53060011464`, #276 `55e582b` run `53060009556`, #278 `b6310b2` run `53059983603`, #279 `6894b43` run `53060057452`, #282 `a2c4dca` run `53060051768`, #283 `6eff187` run `53059984963`, #284 `0d8c36c` run `53060050583`, #285 `78da26c` run `53060041332`, #286 `a65f429` run `53059977237`, #287 `9af53cd` run `53059987421`, #288 `9c98d11` run `53060008939`, #289 `5bb7bf2` run `53060063083`, #293 `e356121` run `53060016401`, #294 `5b6f45a` run `53060048368`, #297 `fe1cb20` run `53060014984`, #299 `cb5ca23` run `53060005451`, #300 `41c7d24` run `53060008231`, #301 `2ced8d8` run `53060051074`, #302 `8c0457f` run `53060029378`, #303 `897e5cf` run `53060016064`, #304 `9652e87` run `53059964183`, #305 `255349c` run `53060043663`, #306 `5813411` run `53060067861`, #307 `b65c4fe` run `53060055734`, #308 `84fab25` run `53060038147`, #309 `0e43177` run `53060002609`, #310 `7f7598d` run `53060019577`, #311 `66bca95` run `53060058729`, #312 `010a037` run `53060008618`, #313 `95cfc03` run `53060031493`, #314 `9463799` run `53060070779`, #315 `20fc6c9` run `53060040347`, #316 `10cfff5` run `53060064911`, #317 `cebdb56` run `53059973939`, #318 `0050ebb` run `53060006238`, #319 `2da1c46` run `53060043918`, #320 `05711b5` run `53060059857`, #321 `6b7eeaf` run `53060008361`, #322 `ba721ed` run `53060067069`, #323 `4585e7d` run `53060068578`, #324 `689420b` run `53060036478`, #325 `dcef80e` run `53060023369`, #326 `6b3068e` run `53060062878`, #327 `004bb3b` run `53060074234`, #328 `dd8f94c` run `53059996509`, #329 `0d7ed9f` run `53060048417`, #330 `d9d279b` run `53059987317`, #331 `fa19987` run `53060044778`, #335 `64ad393` run `53060037952`, #336 `1ac87aa` run `53060063614`, #338 `9d2669b` run `53060064846`, #339 `f47f70e` run `53060036006`, #340 `f0b4eab` run `53060008302`, #341 `6d2bf0b` run `53060066102`, #342 `91ed52f` run `53060068110`, and #343 `a138641` run `53060052792`. Those PRs stay unmerged while their parents are open. This does not authorize merge. Handoff head `816f619` CI `53063701865` was still in progress. #251 stays unmerged until this handoff matches main and current-head CI passes.

**Grok and Freebuff CI, 2026-12-31** — PR #344 head `7baf6d519942753032d677852e95aeb8a5a9ecde` passed current-head `build-and-test` run `53062808273`. The later documentation commit supersedes that head. The PR was mergeable and clean, with no review comments, and it is not merged. Galaxy/DeX acceptance of Grok and Freebuff remains open. Handoff head `6fd67dd` passed CI `53062965855`, but #251 stays unmerged until this handoff matches main after later merges.

**Confirmed current-head CI, 2026-12-31** — Live `build-and-test` success was verified on the current heads: #264 `8d2d3c8` run `53060003377`, #290 `226d032` run `53060049251`, #295 `1688c3e` run `53060013746`, #298 `fcaa7c2` run `53060017552`, and #332 `a400e1b` run `53059993756`. An earlier #332 run `53059993541` was cancelled and is not the current result. Those PRs stay unmerged while their parents are open. This does not authorize merge.

**Grok and Freebuff sessions, 2026-12-31** — PR #344 on `cursor/grok-freebuff-agents-dbee` head `7baf6d519942753032d677852e95aeb8a5a9ecde` adds Grok and Freebuff as native session kinds. Setup, `workspace-v5.done` migration, and update install `@xai-official/grok` and `freebuff`. Menus, defaults, profiles, shortcuts, voice routes, worktrees, dispatch, compaction, spoken output, and peer review include both agents. Freebuff launch omits `--model`. Local verification: `sh tools/test-scripts.sh` passed, and `./gradlew --no-daemon -Pclydevibe.prebuiltNative=true testDebugUnitTest` passed with 93 classes, 501 tests, and 0 failures. CLI help checks confirmed Grok 1.0.122 and Freebuff 0.2.40 outside PRoot. #344 is open and not merged. The later CI note records current-head success on `7baf6d5`. Galaxy/DeX login and TUI acceptance remain open. This slice does not claim roadmap completion, stable signing, or hardware acceptance.

**Open continuation checkpoint, 2026-12-31** — `origin/main` is `a635105a32a9b89b68e1f1e60206eb6b0961f426`, the merge of #257. Head `fe2543f` CI `53030249864` passed before that merge. The merged tree matches `fe2543f`. Main CI `53059760493` passed on `a635105`. Previous main CI `53025632328` passed on `25ffc01`. GitHub restacked the lockfile and mutation stack onto `a635105`. #258 is `c1c5275459121b0ccc223d912b769fa3d4c7eea1`, based on main. Live `build-and-test` run `53059999076` passed on that head. #258 is mergeable and clean, with no review comments, and it is not merged. #268 `dc89480` live CI `53059964875` passed, and #268 stays unmerged while #258 is open. The restacked #258 tree matches the pre-restack tree of `4efd067`. Pre-restack CI on `4efd067`, `9a95bc8`, `b779e8e`, `a0b690e`, `e006005`, `880300a`, `94cd9a3`, `7f1c1ac`, and `390df19` is not current-head evidence for the restacked SHAs. Current mutation heads are #339 `f47f70ee4472cdd29b10f7325e9e78b3c15dc6a0`, #340 `f0b4eabef2349aa0468789543631c49336a75872`, #341 `6d2bf0b8039bf224e76ea2abc0455eff66f74e00`, #342 `91ed52fb7023357726902d09d88d6aa2b5f1238e`, and #343 `a13864160b647e5e538d66a0bae8fc27664a4180`. The restacked #343 tree matches the pre-restack tree of `390df19`. Live checks for #339 run `53060036006`, #343 run `53060052792`, and #338 run `53060064846` were still queued. Earlier success notifications for those restacked SHAs are not current-head evidence until the live check run shows success. Independent bases rebased onto `a635105` have current-head CI success, clean mergeability, and no review comments: #260 `c1ae26d30a6282aee66f7446433bf1c9ff368308` CI `53059907269`, #261 `4e42e9c6fedd4cf6d1842269bd8dce4d4330127a` CI `53059908854`, #267 `fd04aa562020b5d8d89dd59819b99811e621798e` CI `53059909012`, and #280 `c8b384b00234e1ccfd6740f8ed57a54a7c8cb765` CI `53059912250`. Those four PRs are not merged. #258 and #267 both edit the Yarn Berry remaining line in `docs/DEVELOPMENT_EXPANSION_ROADMAP.md`, so whichever of those two merges second needs a rebase that keeps both texts. The #267 rebase kept both the uv roadmap text and the preview route-candidate roadmap text. Voice children were restacked onto #260 through #334 `2060005097e16695a3fc3276f22ad6e6eaf8eee6`. Repair children were restacked onto #261 through #337 `a060bd8532e3e84a381ae9801cb6e7d1d72c4c00`. Confirmed current-head CI success on restacked children: #271 `101d603` CI `53059988917`, #281 `c9c08f4` CI `53059989971`, #291 `99dc959` CI `53059990585`, #333 `eaf45e9` CI `53059994615`, #334 `2060005` CI `53059996909`, #262 `a711fb5` CI `53060006356`, #265 `c71b657` CI `53060003011`, #266 `9f7acc0` CI `53060007301`, #277 `779b8a7` CI `53060007620`, #292 `3e98e66` CI `53060009376`, #296 `aafb55f` CI `53060014390`, and #337 `a060bd8` CI `53060021626`. Those children stay unmerged while their parent is open. #332 `a400e1b` later passed current-head CI `53059993756`; the earlier cancelled run is not current evidence. Other restacked voice, repair, and lockfile heads still need a confirmed current-head CI result before merge. Git rename followed by replacing the destination with a symlink is already accepted on #337 as a delete of the old path plus a symlink create of the new path; a same-path type change remains the #337 operation. Current feature remotes for these PRs are pushed. Do not push diverged local lockfile worktrees over the restacked remotes, and do not push the diverged local Bun, smoke-report, or workflow-trigger histories. #251 head is the handoff commit that records this checkpoint. Earlier #251 CI `53060111418` on `1585f0b` is not current-head evidence after that commit. #251 stays unmerged until this handoff matches main after later merges and current-head CI passes. Historical notes below that still call #257 unmerged, or that cite the pre-rebase or pre-restack heads, are superseded. No Galaxy/DeX, signing, or roadmap-completion claim. Alpha only.

**Merged continuation checkpoint, 2026-12-31** — `origin/main` is `25ffc01e145b4689cf0bae07fae6e26c6d36804e`. Main CI `53025632328` passed on `25ffc01`. Main CI `53024793849` passed on the previous main commit `30b66e8`. PR #248 merged as `4a45581` after head `c75ecc2` CI `53021087573` passed. PR #249 merged as `5f5e6d6` after head `92300e2` CI `53021111797` passed. Main CI `53022365598` passed on `5f5e6d6`. PR #250 merged as `68f2d69` after head `2dca9e8` CI `53022778718` passed. Main CI `53023626981` passed on `68f2d69`. PR #252 merged as `ec31457` after head `28e88ba` CI `53023709075` passed. PR #253 merged as `467e20d` after head `3127c22` CI `53023636449` passed. PR #256 merged as `30b66e8` after head `dc1883e` CI `53023862482` passed. PR #255 merged as `25ffc01` after head `42a393e` CI `53024745907` passed. Main runs for `ec31457` and `467e20d` were cancelled by later merges. The later open-continuation checkpoint supersedes the sentence that named #257 as the only open lockfile PR. Historical notes below that still call #243 through #256 unmerged are superseded by this checkpoint. No Galaxy/DeX, signing, or roadmap-completion claim. Alpha only.

**Lead recovery and bounded live resize, 2026-12-31** — Fresh fetch found `origin/main` at `2c77ed2` after this session started from `1058d32`. That direct-main commit attempted live noVNC resize by switching the viewer to `resize=remote` and reloading the WebView, but it removed the `package dev.clydevibe.ui` declaration. Main CI `53007961308` failed: `LinuxDesktopActivity` became unresolved and the Android build never produced an APK. Recovery branch `cursor/lxqt-live-resize-dbee` at `41230b4` restores the package declaration and implements bounded live resize with the proven localhost RFB helper: DeX/window geometry is clamped by `DesktopGeometry`, phone layouts keep `1280x720` plus viewer scaling, LXQt/X/PTY sessions are not restarted, and a failed resize falls back to scaling. After merging `2c77ed2` and retaining the compilable bounded RFB implementation, a forced rebuild passed: `sh tools/test-scripts.sh`, 11 RFB probe tests, and `./gradlew --no-daemon -Pclydevibe.prebuiltNative=true testDebugUnitTest assembleRelease --rerun-tasks`: 87 classes, 432 tests, 0 failures. Local APK is debug-signed Alpha `1.0.3-alpha.30400`, SHA-256 `73d3b86922b582fb032b4995ac7779d67dbcacbe6a43539bfd6110ba30240d08`. No Galaxy/DeX, signing, or stable-release acceptance is claimed. PR #239 CI and the real chroot resize smoke remain the merge gate.

**Atomic snapshot restore, 2026-12-31** — PR #240 merged as `cc02b64`. Snapshot restore stages extraction in a private sibling directory and promotes it only with `renameat2` `RENAME_NOREPLACE`. Failed extraction removes staging and does not create the destination. PR CI `53009693846` passed on head `488ed22`. The later main commit `3545b98` includes this merge; main CI `53010813767` passed on that commit. Hardware restore acceptance remains open.

**Guarded source-map navigation, 2026-12-31** — PR #242 merged as `3545b98` after its Android CI passed. It lists existing local original text files from a trailing local source map, refuses remote, inline, indexed, and unsafe maps, and does not claim preview-coordinate mapping. Main CI `53010813767` passed on `3545b98`. Device acceptance remains open.

**Merged live-resize recovery, 2026-12-31** — PR #239 merged as `2b43a12` after Android CI `53009188190` passed, including `VNC_RESIZE_APPLIED` at 1300x760 and `VNC_RESIZE_SUPPORTED` at 1440x900 in the Ubuntu chroot. Main push CI for `2b43a12` was queued. Galaxy/DeX acceptance is still required.

**Captured reviewer response evidence, 2026-12-31** — Branch `cursor/review-response-evidence-dbee` records a user-requested redacted reviewer transcript excerpt only when the reviewer text, outside the inserted handoff prompt, cites the checked HEAD and patch digest. A saved excerpt is restored only when its SHA-256, identity citations, and verdict still match. Captured verdict text does not become user approval and does not authorize patch application. Capture redacts the full reviewer scrollback, then keeps only text after the current handoff prompt, so a long reviewer reply cannot drop that prompt before the identity check. It also accepts a small set of prefixed verdict lines. PR #243 Android CI `53010819571` passed on the earlier head `e18cf32`; the capture corrections still need a new CI run. Forced local `testDebugUnitTest --rerun-tasks` passed: 87 classes, 435 tests, 0 failures. This slice is not merged.

**Workflow review trigger policies, 2026-12-31** — Branch `cursor/workflow-trigger-policy-dbee` adds reminder-only `BUILD_FAILURE` and `TEST_SUCCESS` triggers. They arm only after a definitive standalone failed build or successful test, rearm after acknowledgment, and never start commands or background alarms. Lower-cost implementation was reviewed, non-standalone and cancelled results were added to the trigger tests, and a forced `testDebugUnitTest --rerun-tasks` passed: 87 classes, 435 tests, 0 failures. PR #244 Android CI `53011417923` passed on the earlier head `02c626c`. This slice is restacked and not merged.

**Reviewed smoke report capture, 2026-12-31** — Branch `cursor/smoke-report-capture-dbee` records a separate Release Lab result for the bounded smoke report after a successful reviewed smoke command. Lead review rejected repeated report fields, non-regular files, and dot or empty path segments. Forced `testDebugUnitTest --rerun-tasks` passed: 88 classes, 444 tests, 0 failures. PR #245 Android CI `53011821516` passed on the earlier head `99b77dc`. This slice is restacked, not merged, and is not device or hardware acceptance.

**LXQt capability breakthrough, 2026-12-31** — PR #236 merged `b97ab82` after CI `52996104930` passed; a real exact successful client acknowledgement was surrounded by target-size initialization reports. PR #238 merged `cd17c23dbc958fcfe02b5c8d2bacfc1d4daaf2db` after full CI `52997100229` passed with `VNC_RESIZE_SUPPORTED: RFB and xdpyinfo confirmed 1300x760` in the actual Ubuntu chroot. Eleven fake-server tests passed. This establishes server-side resize capability for the tested environment only, not Android WebView/noVNC/DeX end-to-end support. PR #237 later merged as `1058d32` after CI `52997847935` passed; production bounded live resize is the current recovery branch, not that older pending state. Further scoped lower-cost work: peer review response evidence, atomic snapshot restore and guarded source-map navigation; see [root recovery checkpoint](../AGENT_RECOVERY_HANDOFF.md). Do not mark roadmap or stable release complete.

**Latest verified integration checkpoint, 2026-12-31** — PR #234 merged `5de23b6` after CI run `52994658322` passed (7 fake-server tests, actual chroot smoke, Android build/unit/APK checks). Actual `VNC_RESIZE_INCONCLUSIVE: server sent multiple ExtendedDesktopSize rectangles`; the protocol is not yet validated, production live resize remains unimplemented, and a bounded follow-up is in progress. PR #235 merged `3154efe4a988300734bd16b19e6b735a11d52d48` after CI `52995026607` passed; Maven/Pytest clues and conservative Poetry comparison were independently implemented by lower-cost agents, reviewed and corrected by the lead. Combined main tree `80599f54b058798be4e96a32808f2f6a3a09f050` matches the expected merge; check latest main CI before APK use. Remote history and remote Cargo/Go discovery are in parallel worktrees and still await review/CI. The [root recovery checkpoint](../AGENT_RECOVERY_HANDOFF.md) tracks exact commits and worktrees. No scope reduction, signing acceptance, or real Galaxy/DeX acceptance claimed.

**Verified integration checkpoint, 2026-12-31** — PR #232 merged as `9a74c0f` after CI `52992605186` passed; PR #233 merged as `038f0972f4f2509aef387307c28de376f727383f` after CI `52992952484` passed. Fetched main matched the tested #233 code tree with only the root recovery checkpoint changed. This supersedes pending status below. The keyboard regression fix is merged; hardware acceptance remains pending. Lower-cost agents continue the bounded Poetry lock comparison and host-only LXQt TigerVNC resize capability probe; neither is accepted until lead review and CI. See [root recovery checkpoint](../AGENT_RECOVERY_HANDOFF.md) for worktrees, branch details and outstanding blockers. No scope reduction or stable release claim.

**Independent lower-cost audit, 2026-12-31** — Read-only review of fetched main `484332f` examined recent merges, launch/onboarding, Android packaging/PRoot, updater, voice/SSH, terminal and DeX paths and documented roadmap/test coverage. Confirmed project IDE one-shot shortcuts lacked a repeat guard, unlike MainActivity. Correction resolves recognized chords and consumes held-key repeat events without duplicate side effects; Alt/Meta and unrelated input fall through. Unit policy tests cover build, shell, close/leave, all other existing chords and repeat/key-up behavior. Await CI and physical keyboard focus/repeat testing. The audit found live desktop resize is a documented limitation (startup framebuffer, noVNC viewer scaling; restart required), not evidence that resizing is implemented. Roadmap wording now distinguishes this; a chroot capability probe precedes any production resize change. No further definite launch/updater/ARM64 regressions established in this scoped static pass. CI does not validate real Android ARM64 execution, external displays or OEM behavior. No claim of exhaustive correctness.

**Current integration evidence, 2026-12-31** — PR #230 merged as `4b68327` after PR CI run `52990798237` passed; PR #231 merged as `484332f` after combined-tree PR CI run `52991290852` passed. Both include shell helpers, real LXQt chroot smoke, Android unit tests/build, ARM64 packaging and APK signature/classification checks. Fetched main `484332f` has exact tested tree `0802cb8a37e082c915db88050eac6411331bd0aa`. Any historical pending PR/CI state below is superseded. No Galaxy/DeX, live SSH, microphone/provider or stable signing acceptance is inferred. Main push CI for `484332f` was triggered separately.

**Workflow execution evidence continuation** — Added exact run/recipe UUID and step/total persistence to local workflow task history. Read-only graph shows retained outcomes and adjacent observed successful-predecessor links, without inferring causality, linking separate runs or interpreting old display labels as identities. Includes strict JSON numeric parsing, fail-closed metadata validation and focused tests; new slice awaits PR CI. No existing build/test/rerun workflow removed.

**Lead regression review, 2026-12-31** — Fresh `origin/main` at `a8bb978`; reviewed all 15 changed files since last integrated alpha baseline `59cbc6c` (PRs #227, #228, #229). Kept opt-in geometry, original-profile ranking, per-artifact digest reviews, and supported terminal context actions. Hardened artifact retrieval against a deleted or redirected canonical project (no parent directory recreation); recheck project/profile before preflight, explicit retrieval, next file, and post-task browsing. Recovery now verifies the reviewed canonical local project even on manually entered SSH terminal launches. Added regression cases for missing/redirected project roots and disabled split capability with an available callback. Shell helpers passed in the local environment using fake device tools; `git diff --check` passed. Android Kotlin/build tests require CI because the Gradle 8.9 distribution download is unavailable locally. Do not infer physical Galaxy/DeX, live SSH, or signing acceptance.

**Secondary workbench voice navigation, 2026-12-31** — Added a separately allow-listed set of navigation-only IDE review routes from secondary workbenches. Existing project path is canonicalized, confined to Ubuntu and required to exist; new shell and agent sessions use the exact canonical path rather than silently starting in `/root`. Unit cases cover permitted/blocked voice actions and missing, relative, traversal and rootfs-escaping project paths. No provider, Galaxy/DeX, or microphone acceptance claimed; Android build and new unit tests pending CI.

**Workspace recovery, 2026-12-31** — Baseline `59cbc6c` passed main CI 52903278122 with temporary debug signing. Recovery now ranks saved profiles by exact SSH identity and offers review, load only, or a fresh shell. Optional v2 exports preserve bounded local terminal geometry. Verify profile removal, fallback, manual launch, rotation, phone and DeX layouts on device. Live SSH and persistent update signing remain unverified.

**Lead continuation, 2026-12-30** — All listed PRs through #226 merged after their individual CI runs passed. See [the recovery handoff](../AGENT_RECOVERY_HANDOFF.md) for run IDs and merge commits. This snapshot supersedes older pending statuses below.

- The combined local tree matched merged main `3371b53` byte for byte and passed shell helpers. The #220 retry passed after an LXQt package download timeout. Check the latest main build separately.
- Task triage now opens retained verification chains, shows immediate parent comparisons, and displays explicit Gradle cycle edges. Verify the source picker, history navigation and compact dialogs on Galaxy and DeX.
- Remote artifact preflight requires size and SHA-256 confirmation within five minutes. Live SSH, USB, physical desktop input and signed updates remain unverified. Preserve all roadmap requirements and Alpha status.

Historical baseline (superseded by the current lead review): includes PR #208 merge `22611cb` (lockfile consistency report), handoff `53cc26b` for PR #207 merge `4c36f0c` (CSS linked local assets), handoff `1f7874b` for PR #206 merge `27c4fb1` (pyproject.toml edits), handoff `a5a5f08` for PR #205 merge `f1cfbd4` (preview linked local assets), handoff `e4aa593` for PR #204 merge `9f3830f` (Pipfile edits), PR #203 merge `29e5ed6` (Composer validation fix and Gemfile edits), PR #202 merge `df2f176` (Composer composer.json edits), PR #201 merge `0772c99` (Maven pom.xml edits), PR #200 merge `bcc33d6` (Gradle version catalog edits), PR #199 merge `594479b` (remote artifact retrieval), PR #198 merge `5d72553` (reviewed Cargo.toml edits) and `8cda8f3`. Continuation merges: PR #210 `a90a843` (opencode shell-test PATH isolation fix; shell tests passed on Termux/Android aarch64) and PR #211 `e299bae` (localhost-only USB permission bridge for Linux sessions: `clydevibe-usb` list/status/request, normal Android permission dialog only, no bypass/no raw /dev/bus/usb exposure; shell tests passed; no on-device USB flow/Gradle/DeX validation) and PR #229 `a658a14` (terminal context-menu split gating to require supported split callback action; regression test + shell tests passed; no device/DeX UI run). Main CI succeeded for `8cda8f3` (`52860620991`), `5d72553` (`52864590447`), `594479b` (`52866480347`), `e264787` (`52868293311`), `ddc5194` (`52869351184`), `562f475` (`52871215841`), `3c98286` (`52872202388`), `70b5ca4` (`52873798454`), `4a172c5` (`52875807241`), `e4aa593` (`52877408517`) and `a5a5f08` (`52879359830`). PR CI succeeded for #198 (`52863577568`), #199 (`52865703227`), #200 (`52867437182`), #201 (`52870173971`), #202 (`52873004163`), #203 (`52875106550`), #204 (`52876687596`), #205 (`52878517209`), #206 (`52880771170`), #207 (`52882201828`) and #208 (`52885761438`). No open pull requests and no new Alpha release (test signing secrets remain incomplete). Main CI runs `52881497892` for `1f7874b`, `52882928774` for `7b712f7` and `52884099151` for `53cc26b` completed successfully. Main CI for `22611cb` is triggered by this handoff push and was not awaited. No open pull requests and no new Alpha release (test signing secrets remain incomplete). See the most recent continuation sections below; earlier sections preserve historical state. Roadmap items are never removed; completed slices remain listed.

## Remote outputs, 2026-12-31

Tracked SSH tasks now offer output browsing after a successful standalone run or final sequence step. Test with a trusted SSH host and verify multi-file review, cancellation, changed digest, duplicate destination refusal and loss of connection between files. Queues are in memory and stop on dismissal or failure. No live SSH acceptance claimed.

## 1. Starting commit and repository state

- Starting `origin/main`: `9b461f2` — `Add persisted workflow review schedules and standalone task event reminders (#190)`.
- Open pull requests at handoff start: `#191` (`fix/external-launch-review`, head `c65809d`) and `#192` (`fix/foreground-wake-routing`, head `13ab70e`). As of the current recovery, no pull requests are open.
- Open issues: `#167` (agent handoff directive) and `#171` (post-handoff regression review).
- Current local branch: `main`, tracking `origin/main` at `bcc33d6` plus this handoff commit. Earlier recovery start was `8cda8f3`; slice branches `feat/gradle-signing-config` and `integration/roadmap-continue` remain pushed.
- GitHub state: PR `#193` (https://github.com/CKissinger1988/ClydeVibe/pull/193) **merged** into `main` as `48ce0d5` after PR CI passed on `931b7cb` (run `52818965055`, success). PRs `#191` and `#192` were closed as superseded with comments. PR `#194` (https://github.com/CKissinger1988/ClydeVibe/pull/194) **merged** into `main` as `ddb1328` after PR CI passed on `1540597` (run `52840235300`, success) and `bb18bdb` (run `52841013124`, success). `origin/main` is `b9acd24` plus the next handoff commit after push.
- Main CI run `52820141276` for `48ce0d5` **passed** (`conclusion: success`), including shell tests, Ubuntu chroot smoke, LXQt smoke, APK build and ARM64/signature verification. It uploaded artifact `clydevibe-apk` (2,960,396 bytes, digest `sha256:c2003cbb6491bf69585783840a83a6d108dc7b4eb0c772690487bde1c88ce969`, expires 2027-01-13). **No Alpha release was published:** the persistent test-signing configuration step warned and **Publish signed ClydeVibe Alpha update** was skipped because CI test-signing secrets are not configured.
- Main CI run `52821345814` for docs-only commit `933fc66` **completed with success** (`2026-12-30T19:15:23Z`). PR CI run `52818965055` for `931b7cb` passed. No new GitHub release exists; public releases remain `v1.0.2`, `v1.0.1`, `v1.0.0`, `v0.2.310` and historical `v0.1.0-debug`.
- Main CI run `52841890899` for merge commit `ddb1328` was **cancelled** when it was superseded by the next push. Main CI run `52841988375` for `b9acd24` (contains merged PR `#194`) **passed** (`conclusion: success`), including unit tests, APK build, ARM64 runtime verification and APK signature verification. It uploaded artifact `clydevibe-apk` (2,968,376 bytes, expires `2027-01-13T21:23:55Z`). Step **Publish signed ClydeVibe Alpha update** was skipped, and the release list is unchanged: no new Alpha release was published.
- No legacy branding strings were found in repository text. An old `AgentTerm-debug*.apk` asset still exists on the historical `v0.1.0-debug` GitHub release and needs cleanup when GitHub access is available.
- Audit confirmed that the static findings in `#171` are addressed in current source: OpenCode curl timeouts, ELF64 magic/class/endian checks, PATH-shadow rejection, private LXQt runtime directories, immutable extended-attribute fail-closed replacement, independent desktop extra-key visibility, scrollable popup bounded to window bounds, and capability-filtered terminal context actions. No new code was needed for those findings; `#171` still needs final PR/issue closure with GitHub access.
- Hardened exported `OPEN_SESSION` dispatch: internal worktree and wake handoffs use Android Keystore HMAC tokens bound to kind and exact working-directory extra, with a five-minute window. Notification actions use a separately scoped token restricted to Shell/OpenCode at `/root`, without a short expiry. Unsigned launcher shortcuts and external requests queue for confirmation after the existing service/install/first-run readiness gate; malformed extras fail closed. Preserved the legacy `dev.clydevibe.ide.WORKING_DIRECTORY` key. Added pure policy coverage for valid, altered, wrong-key, expired, future, unknown-kind, unsafe/bidi-path, oversized-token and long-lived notification cases. Focused standalone Kotlin/JUnit run: **passed** (5 tests). Android compile could not run because the Gradle 8.9 wrapper download is unavailable in this environment.
- The user request remains to continue the roadmap, test and document every slice, push everything, and keep this handoff current. Do not claim the roadmap is complete while the remaining items and hardware/account blockers below exist.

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
- `ProjectIdeActivity` writes recipes through the shared store, reschedules affected alarms on every recipe change, restores this project's pending alarms when the IDE opens, and explains background delivery limits.
- Added `RECEIVE_BOOT_COMPLETED` and declared the internal reminder receiver plus system-only resync receiver.
- Limitations: delivery is inexact, requires notification permission, can be delayed by Doze/battery optimization, and is cleared by Android force-stop until the app starts again. No automated task execution was added.

### Automatic smoke-command result capture in Release Lab

- Extended `ReleaseLabHistory` with a distinct `SMOKE_COMMAND` check and an explicit `Source`:
  - `USER` records keep the existing user-reported behavior and cannot claim automated-only checks.
  - `AUTOMATED_SMOKE_COMMAND` records cannot change their check type.
  - Encoding adds an eleventh field for the source; older 9- and 10-field records remain readable as `USER` records.
- The reviewed Android smoke flow passes the exact inspected APK metadata to the command runner. On completion, zero exit is recorded as `Passed`, nonzero as `Failed`, and unavailable/runtime error as `Blocked`.
- Release Lab labels automated records as `command exit` and explains that capture comes from the reviewed process exit status, not screenshot contents, UI behavior or hardware acceptance.

### Cryptographic APK proof-of-rotation verification in Release Lab

- Added `app/src/main/java/dev/clydevibe/ui/ApkSigningLineage.kt`:
  - Bounded read-only parser for ZIP EOCD, APK Signing Block ID-value pairs, and APK Signature Scheme v2/v3/v3.1 signer blocks.
  - Reads v3/v3.1 signer blocks and parses v2 signer certificates only when a v3/v3.1 block exists. Rejects duplicate v2/v3/v3.1 entries and malformed or oversized blocks. Bounds: signing block 16 MiB, v3 block 4 MiB, lineage 256 KiB, 16 nodes, 8 signers, 32 attributes, 32 KiB certificate, 16 KiB signature, 64 KiB signed data. ZIP64 and multi-disk ZIPs are rejected with explicit messages.
  - Accepts the current apksig v2 signed-data trailing empty length-prefixed field and rejects any other trailing bytes.
  - Parses the proof-of-rotation attribute (`1000370060`) from v3/v3.1 signed data and the v3 signer rotation-min-sdk-version attribute (`0x559f8b02`), then verifies every child node:
    - Checks lineage version 1, unique certificate DER/fingerprints, exact container lengths and absence of trailing bytes.
    - Requires the newest node to have no child-signing algorithm.
    - Checks parent signature algorithm IDs against the previous node's child-signing algorithm ID.
    - Verifies each node's parent signature with the parent certificate public key over the signed child data. Supported algorithm IDs: RSA-PSS SHA-256/512, RSA PKCS#1 v1.5 SHA-256/512, ECDSA SHA-256/512, DSA SHA-256.
    - The oldest node must have no parent signature. Capability flags in lineage nodes are outside the parent-signed data and are not trusted or displayed.
    - Requires each lineage-bearing block signer to equal the lineage leaf, and every v3.1 signer to carry the lineage. Requires non-lineage v3/v2 signers to be certificates inside the verified lineage.
    - For SDK-targeted rotation across v3 and v3.1, requires the v3 signer rotation-min-sdk-version to equal the v3.1 signer minimum SDK and requires the v3 maximum SDK to be below the rotation minimum (no overlap). Conflicting v3/v3.1 lineages or missing rotation-min-sdk-version attributes are rejected.
    - Binds Android-reported current signer fingerprints to a matching verified block signer: newest v3.1 leaf, legacy v3 signer, or legacy v2 signer. This covers older platforms that select an ancestor key. No matching verified block signer produces `SIGNER_MISMATCH`.
    - Report lists each v2/v3/v3.1 block signer with SDK range (or legacy v2 label), SHA-256, and whether it matches the Android-reported signer.
  - Statuses: `VERIFIED`, `NO_PROOF_OF_ROTATION`, `INVALID`, `SIGNER_MISMATCH`, `UNAVAILABLE`. A missing v3/v3.1 block, v2-only APK, single-key signer or absent attribute produces `NO_PROOF_OF_ROTATION` without claiming key history. More than one signer inside a single v2/v3/v3.1 block returns `UNAVAILABLE`; multiple SDK-targeted blocks from one lineage are supported.
  - Re-reads and compares the bounded APK fingerprint before and after parsing, and checks the inspected SHA-256 when supplied.
  - Explicit scope in both code and report: verifies lineage certificates, parent signatures and block-signer consistency across v2/v3/v3.1 blocks. It does **not** verify the APK content signature, `apksigner` validity, signing-key trust, update eligibility or release approval.
- Added Release Lab **Signing lineage report → Verify rotation proof**:
  - Off-UI-thread verification with progress and cancel; the report includes the reviewed SHA-256, selected block, lineage subjects/fingerprints and parent-signing algorithms, and a copy action.
  - Older Android versions that select a legacy signer in the lineage are now bound and reported as `VERIFIED` when that signer matches a verified v2 or v3 block. A signer outside the verified blocks still produces `SIGNER_MISMATCH`, without claiming update compatibility.
- Added real `apksigner` fixtures under `app/src/test/resources/signing/`:
  - `rotation-v3.apk`: signed with build-tools 35.0.0 `apksigner`; v3 signer is the old key for SDK 24–32, v3.1 signer is the new key for SDK 33+ with the proof-of-rotation lineage. `apksigner verify --min-sdk-version 28 --verbose --print-certs` reports **Verifies** with both v3 and v3.1 true.
  - `single-key-v3.apk`: one signer, no proof-of-rotation attribute.
  - `multi-signer-v31.apk`: build-tools 35.0.0 `apksigner` with three disposable keys and a three-node lineage; v2 signer is old for pre-v3 platforms, v3 signer is mid for SDK 24–32 with rotation-min-sdk-version 33, v3.1 signer is new for SDK 33+ with the full lineage. `apksigner verify --min-sdk-version 24 --max-sdk-version 35 --verbose --print-certs` reports **Verifies** with v2, v3 and v3.1 true.
  - `lineage.bin`: original two-key lineage file generated by `apksigner lineage`.
  - Two-key fixture old certificate SHA-256: `569bc5206579e55364e6b19cd79408e5952ed5e44fa54fa015584bf63bb6a588`.
  - Two-key fixture new/leaf certificate SHA-256: `a153beedf1a96e52e5a56fc25580fc2c514dd02a5eaf65465e344a9474cd3d0b`.
  - Three-key fixture certificate SHA-256 (old, mid, new): `334e5846363808272637160604d2444a6b72781c8705ddfb226c91260593d20e`, `e58867a0ab2f1c036db14a8900b5cf4a62b415dd264760e651f464118764686e`, `40d521c93440ded6d480d9215a210fb069282e53520f9544f5a196add03c35d8`.
  - These are disposable test keys/fixtures only; no production secret is included.
- Added `ApkSigningLineageTest` covering real fixture verification, direct encoded-lineage parsing, single-key/no-proof behavior, tampered signature, malformed/non-ZIP/truncated files, wrong signer, changed SHA, empty/malformed signer evidence, APK outside the project root, three-signer v2/v3/v3.1 binding, legacy two-key v2/v3 binding, rejection of a mutated rotation-min-sdk-version attribute, and rejection of a newest lineage node with a child-signing algorithm.

### Automatic captured install-only command in Release Lab

- Extended `ReleaseLabHistory`:
  - Added distinct `Check.INSTALL_COMMAND` and `Source.AUTOMATED_INSTALL_COMMAND`.
  - Added `automatedInstallResult(...)` using the same baseline validation and outcome mapping as smoke capture.
  - User records cannot claim `SMOKE_COMMAND` or `INSTALL_COMMAND`; automated install records must keep `INSTALL_COMMAND`; automated smoke records cannot switch to `INSTALL_COMMAND`.
  - Encoding still uses the same 11 fields, so older records remain readable.
- Added `clydevibe-android device install-reviewed APK SERIAL SHA256`:
  - Validates a pinned serial and SHA-256, rejects non-regular/outside-project APKs, copies at most 512 MiB + 1 byte to a private temporary file, rechecks the exact SHA-256, rechecks the selected device before install, and runs `adb -s SERIAL install -r` with a 180-second timeout.
  - Requires the install output line `Success`; does not launch, screenshot or collect logcat. Exit 4 means install acceptance was not observed.
- The Android panel's former raw **Install APK** action now opens a reviewed inspect-and-confirm flow:
  - Inspects the exact in-project APK off the UI thread and shows path, package, SHA-256 and selected serial in the confirmation.
  - Runs `device install-reviewed` and records its exit status in Release Lab history: zero exit `Passed`, nonzero `Failed`, unavailable/runtime error `Blocked`.
  - Release Lab history labels this source `command exit`, identifies it as automated reviewed install command evidence, and states that it does not prove app launch, runtime behavior, hardware acceptance, signing trust or release approval.
- Added Release Lab history regression tests for automated install records and distinctness from user/smoke evidence.
- Extended `tools/test-scripts.sh` with fake-ADB coverage for reviewed install success, wrong target, changed APK bytes, failed install and absence of launch/screenshot/logcat commands.

### Optional exact-time workflow reminders

- Added `use-permission android:name="android.permission.SCHEDULE_EXACT_ALARM"` and the exact-alarm permission-change broadcast to the reminder lifecycle receiver.
- Extended `WorkflowReminderPolicy` with `AlarmMode` and `alarmMode(exactRequested, exactAllowed)`: exact timing requires both explicit user opt-in and system permission; otherwise reminders stay inexact.
- Extended `WorkflowReminderScheduler`:
  - Added `exactAlarmAllowed(context)`: true below API 31; uses `AlarmManager.canScheduleExactAlarms()` on API 31+.
  - Adds opt-in preference storage in `WorkflowReminderSettings` with separate SharedPreferences.
  - Uses `setExactAndAllowWhileIdle` only when opted in and allowed, with runtime `SecurityException` fallback to `setAndAllowWhileIdle`; all other cases use inexact delivery.
  - Exact-alarm permission-change broadcasts, boot, package replacement, clock and timezone changes reschedule persisted reminders.
- Added reminder timing controls in the IDE:
  - Reminder **About** dialog shows current timing status and a **Timing** action.
  - **Timing → Use exact** records the opt-in and opens `Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM` on Android 12+ when access is missing; **Use inexact** turns exact timing off.
  - Returning from the settings screen refreshes pending alarms and reports whether exact-alarm access is allowed.
  - UI text states that exact alarms can still be delayed by Doze or battery policy and never start tasks automatically.
- Added policy unit test coverage for all exact/inexact and requested/allowed combinations.
- Limits: exact timing is optional and may be denied by Android or the device owner; force-stop clears alarms; no physical OEM delivery test was done.

### Combined APK signature and lineage report

- Added `app/src/main/java/dev/clydevibe/ui/ApkUpdateEvidence.kt`:
  - Pure assessment policy combining the `apksigner` result with `ApkSigningLineage.Result`, bound to the reviewed APK SHA-256.
  - Statuses: `VERIFIED_ROTATED`, `VERIFIED_NO_LINEAGE`, `VERIFIED_LINEAGE_UNAVAILABLE`, `LINEAGE_ONLY`, `SIGNER_MISMATCH`, `INVALID_LINEAGE`, `NOT_VERIFIED`.
  - Rejects a lineage result whose embedded SHA-256 differs from the reviewed SHA-256.
  - Produces bounded, redacted apksigner output in the combined report and always states that the result does not prove signer trust, guarantee update acceptance, or authorize publication.
- Added Release Lab **APK actions → Combined signature + lineage report**:
  - Confirms the reviewed path and SHA-256, runs `clydevibe-android verify-apk` (installed SDK `apksigner`) on a digest-matched temporary copy, then runs proof-of-rotation verification on the reviewed APK off the UI thread.
  - Progress dialog supports Stop; cancellation or a newer inspection discards both results.
  - Shows the combined assessment, apksigner output, lineage report, and observed reference comparisons for the same package ID. Copy-report action included.
- Added `ApkUpdateEvidenceTest` covering every combined status, digest mismatch rejection, failed-signature handling, signer mismatch, unavailable lineage and bounded/redacted output. Test count: 6.
- Limits: `apksigner` still runs only when the Linux environment has an installed SDK; failure or cancellation produces `LINEAGE_ONLY` or `NOT_VERIFIED`, never a pass. No UI or physical-device test was done.

### Screenshot content verification for device captures

- Added `app/src/main/java/dev/clydevibe/ui/ScreenshotContentVerifier.kt`:
  - Pure bounded PNG verifier: validates signature, chunk CRC32s, IEND/trailing data, dimensions (at most 8192 per side, 16M pixels), file size (32 MiB) and expanded raw pixels (64 MiB).
  - Supports non-interlaced 8-bit grayscale, grayscale-alpha, RGB and RGBA. Reports palette, 16-bit and interlaced images as unsupported instead of silently accepting them.
  - Inflates IDAT through bounded zlib decoding, reverses None/Sub/Up/Average/Paeth row filters, samples a grid of at most 128×128 points, and reports SHA-256, dimensions, format, sampled color count and luminance range.
  - Classifies non-uniform content as `CONTENT`, single-color captures as `BLANK` (with a warning that a flat-color screen may be legitimate), and corrupt/unsupported input as `INVALID` or `UNSUPPORTED`. The report states it does not perform OCR or prove the expected app screen or UI/hardware acceptance.
- Added Device test history → capture details → **Verify screenshot content**: checks the capture path through `DeviceTestHistory.isSafeCaptureFile`, verifies off the UI thread, and shows the report with a **Copy report** action. No file is modified or created.
- Added `app/src/test/java/dev/clydevibe/ui/ScreenshotContentVerifierTest.kt` (6 tests): varied RGBA content/digest/report scope, uniform blank reporting, grayscale and Sub filter decoding, bad CRC/truncated/non-PNG/over-limit input, interlaced and oversized dimensions, and real-file digest stability.
- Limits: not run on a device or emulator. Sampling can miss tiny anomalies and cannot confirm that the screenshot shows the expected screen, controls or text.

### Automatic screenshot-content evidence after reviewed smoke

- After a successful reviewed smoke command, the CLI emits exactly one dedicated reviewed-APK SHA-256 line, one screenshot SHA-256 line (computed from the captured temporary PNG and checked against the saved file), and one screenshot path line. The IDE requires exactly one of each, verifies their association, rejects path aliases before/after project-confined safety checks, and runs the existing bounded PNG verifier off the UI thread. The verifier SHA must match the emitted capture SHA.
- A separate Release Lab record stores the reviewed APK identity, project-relative capture path, screenshot SHA-256, and sampled-content status. It is distinct from the smoke command exit record and user-reported checks. Malformed/duplicate evidence lines, mismatched hashes, unsafe/missing/replaced files and unreadable captures do not produce a content record.
- `CONTENT` means PNG integrity plus sampled pixel variation; `BLANK` means uniform sampled pixels and is a blocked sampled-content check, not a release failure. Unsupported or invalid PNG data is also blocked when a digest is available. This evidence does not establish expected-screen contents, UI behavior, hardware acceptance, signing trust or release approval. Manual screenshot verification remains available.
- Added `ReleaseLabHistoryTest` coverage for successful association/round-trip and rejection of failed runs, mismatched APK/screenshot hashes, duplicate evidence lines and traversal paths. The changed pure Kotlin history/verifier sources and both focused test classes compiled with the standalone Kotlin compiler and passed (13 tests; `ApkReleaseLab` Android-dependent API stubbed for the isolated run). `sh tools/test-scripts.sh` passed with a fake ADB, including output/report screenshot-digest comparison. `git diff --check` passed. Gradle test execution could not start because the wrapper needed Gradle 8.9 and network access was unavailable; no Android build, device or emulator test was performed.

### Reviewed project-specific Gradle release signing configuration

- Added `app/src/main/java/dev/clydevibe/ui/GradleSigningConfig.kt`:
  - Pure inspection of one `app/build.gradle` or `app/build.gradle.kts` module from a bounded (256 KiB) regular non-linked file. Refuses ambiguous Groovy + Kotlin build files, missing `app` module, symbolic links, non-regular or unreadable files, files without an `android { }` block, any existing `signingConfig`/`signingConfigs` identifier and any existing `clydevibe-signing.gradle` reference or file. Nothing existing is overwritten.
  - Validates a key alias (1–64 letters, digits, dots, underscores, hyphens) and an absolute Linux keystore path ending in `.p12`, `.jks` or `.keystore`, with safe path characters only and no `.` or `..` segments.
  - Generates a reviewed Groovy or Kotlin DSL script `app/clydevibe-signing.gradle(.kts)` that reads `CLYDEVIBE_SIGNING_STORE_PASSWORD` and `CLYDEVIBE_SIGNING_KEY_PASSWORD` only from environment variables, with the reviewed keystore path and alias as defaults overridable through `CLYDEVIBE_SIGNING_STORE_FILE` and `CLYDEVIBE_SIGNING_KEY_ALIAS`. The script configures the `release` signing config and release build type only when passwords are present and the keystore file exists, and throws a Gradle error when `assembleRelease` or `bundleRelease` is requested without ready signing.
  - Generates one additive apply line (`apply from: 'clydevibe-signing.gradle'` or `apply(from = "clydevibe-signing.gradle.kts")`) appended to the build file.
  - `applyPlan` re-runs inspection, compares the build-file SHA-256, script path and script content with the reviewed plan, creates the script with `CREATE_NEW` (no overwrite), rechecks the build-file digest before appending the single line, and deletes the newly created script if the build file changed or could not be updated. Build-file creation is byte-preserving except for the appended line.
- Added `app/src/test/java/dev/clydevibe/ui/GradleSigningConfigTest.kt` (7 tests): Groovy plan/apply and no stored password, Kotlin DSL plan/apply, existing signing/script refusal, missing/ambiguous/non-Android build files, invalid alias and keystore paths, changed build file and tampered plan rejection, and symlinked build file/module refusal.
- Added **IDE → ⋮ → Release signing config** and a command palette entry **Configure reviewed Android release signing**: asks for alias and keystore path, inspects off the UI thread, shows the exact script and apply line for review, then applies off the UI thread and reports the result. It states that no release build was run and that ClydeVibe release signing is unchanged.
- Limits: not run on a device or emulator. The generated Gradle Groovy/Kotlin scripts are unit-tested for content and validation only; they were not compiled by a real Gradle release build in this environment. No password is stored; the user must export both password environment variables in the Linux environment before a release build. No signing lineage or key-trust check is added.

### Review fixes in `bf51d0b`

- `ApkSigningLineage` now rejects a newest lineage node that specifies a child-signing algorithm; added a mutation test for this in the direct encoded-lineage test.
- `ApkSigningLineage` parses v2 signer blocks only when a v3/v3.1 block exists, so v2-only APKs report no proof-of-rotation lineage without depending on v2 signer parsing.
- Replaced the custom lineage comparison helper with data-class equality, so subjects, aliases and node details must also match across v3/v3.1 blocks.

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

Continuation changes in commit `806837a` (reminders and smoke capture):

- Added `app/src/main/java/dev/clydevibe/ui/WorkflowRecipeStore.kt`
- Added `app/src/main/java/dev/clydevibe/ui/WorkflowReminderPolicy.kt`
- Added `app/src/main/java/dev/clydevibe/ui/WorkflowReminderScheduler.kt`
- Added `app/src/main/java/dev/clydevibe/ui/WorkflowReminderReceiver.kt`
- Added tests `WorkflowRecipeStoreTest.kt`, `WorkflowReminderPolicyTest.kt`
- Extended `ReleaseLabHistory.kt`, `ReleaseLabHistoryTest.kt`, `ProjectIdeActivity.kt`
- Updated `AndroidManifest.xml`, `README.md`, `docs/DEVELOPMENT_EXPANSION_ROADMAP.md`
- Added this handoff document in commit `2431fc8`.

Continuation changes in commit `1a492c1` (lineage verification and reviewed install capture):

- Added `app/src/main/java/dev/clydevibe/ui/ApkSigningLineage.kt`
- Added `app/src/test/java/dev/clydevibe/ui/ApkSigningLineageTest.kt`
- Added fixtures `app/src/test/resources/signing/rotation-v3.apk`, `single-key-v3.apk`, `lineage.bin`
- Extended `ReleaseLabHistory.kt`, `ReleaseLabHistoryTest.kt`, `ProjectIdeActivity.kt`
- Extended `app/src/main/assets/scripts/clydevibe-android.sh` and `tools/test-scripts.sh`
- Updated `README.md`, `docs/DEVELOPMENT_EXPANSION_ROADMAP.md`
- Updated this handoff document.

Continuation changes in commit `c181a83` (optional exact-time reminders):

- Extended `app/src/main/java/dev/clydevibe/ui/WorkflowReminderPolicy.kt`, `WorkflowReminderScheduler.kt`, `WorkflowReminderReceiver.kt`, `ProjectIdeActivity.kt`
- Extended `app/src/test/java/dev/clydevibe/ui/WorkflowReminderPolicyTest.kt`
- Updated `app/src/main/AndroidManifest.xml`, `README.md`, `docs/DEVELOPMENT_EXPANSION_ROADMAP.md`
- Updated this handoff document in commits `2fcd315`, `6e2b302` and the final handoff commit.

Continuation changes in commit `d54de45` (SDK-targeted multi-signer rotation):

- Extended `app/src/main/java/dev/clydevibe/ui/ApkSigningLineage.kt` with v2 signature-block parsing, rotation-min-sdk-version parsing, cross-block consistency checks, and per-block signer bindings.
- Extended `app/src/test/java/dev/clydevibe/ui/ApkSigningLineageTest.kt` and added `app/src/test/resources/signing/multi-signer-v31.apk`.
- Updated `ProjectIdeActivity.kt` verification wording, `README.md`, and `docs/DEVELOPMENT_EXPANSION_ROADMAP.md`.
- Updated this handoff document.

Continuation changes in commit `bf51d0b` (combined signature + lineage report and review fixes):

- Added `app/src/main/java/dev/clydevibe/ui/ApkUpdateEvidence.kt` and `app/src/test/java/dev/clydevibe/ui/ApkUpdateEvidenceTest.kt`.
- Tightened `ApkSigningLineage.kt` and added a direct lineage mutation test in `ApkSigningLineageTest.kt`.
- Extended `ProjectIdeActivity.kt` with the combined report action and progress/cancel flow.
- Updated `README.md`, `docs/DEVELOPMENT_EXPANSION_ROADMAP.md` and this handoff document.

Screenshot-content verification slice (commit `Verify saved device screenshot content`):

- Added `app/src/main/java/dev/clydevibe/ui/ScreenshotContentVerifier.kt` and `app/src/test/java/dev/clydevibe/ui/ScreenshotContentVerifierTest.kt`.
- Extended `ProjectIdeActivity.kt` device capture details with **Verify screenshot content** and a copyable report dialog.
- Updated `docs/DEVELOPMENT_EXPANSION_ROADMAP.md` and this handoff document.

Reviewed Gradle signing slice (commit `3b6680a`):

- Added `app/src/main/java/dev/clydevibe/ui/GradleSigningConfig.kt` and `app/src/test/java/dev/clydevibe/ui/GradleSigningConfigTest.kt`.
- Extended `ProjectIdeActivity.kt` with the **Release signing config** menu item, command palette entry and review/apply dialogs.
- Updated `README.md`, `docs/DEVELOPMENT_EXPANSION_ROADMAP.md` and this handoff document.

Architectural decisions:

- Keep reminder policy (including exact/inexact selection), release history and proof-of-rotation verification pure/JVM-testable where possible; keep Android alarm/notification and Activity UI code thin.
- Store only recipe identifiers/paths in alarm extras, and always re-read persisted recipes before notifying so stale or tampered extras cannot trigger an action.
- Keep automated command evidence separate by check/source fields rather than merging it into user-reported results.
- Keep proof-of-rotation verification separate from fingerprint comparison and from `apksigner` content-signature verification; never present one as the other.
- Keep screenshot-content verification pure/JVM-testable and read-only; decode and sample bounded PNG data off the UI thread, and state clearly that content presence is not OCR, expected-screen matching or UI/hardware acceptance.
- Preserve backward decoding for older Release Lab records and existing workflow recipe preferences.

## 4. Tests performed and actual results

Environment provisioned outside the repository under `/workspace/chats/6bbd02223ad46e9f912fdc95/.toolchain`: Temurin JDK 17.0.21.1, Android SDK platform 35, build-tools 35.0.0, platform-tools. Builds use `-Pclydevibe.prebuiltNative=true` so checked-in native libraries are packaged.

- `sh ./tools/test-scripts.sh` — **passed** after reminders/smoke, after lineage, after reviewed-install changes, and after optional exact-time reminder changes. Includes embedded helper, fake ADB, reviewed install, reviewed smoke, desktop, OpenCode ELF/retry and smoke-flow checks.
- Focused Gradle tests after lineage: `ApkSigningLineageTest` — **passed** (5 tests).
- Focused Gradle tests after install capture: `ReleaseLabHistoryTest` + `ApkSigningLineageTest` — **passed**.
- Focused `ApkSigningLineageTest` after multi-signer rotation changes — **passed** (8 tests).
- Focused `ApkSigningLineageTest` + `ApkUpdateEvidenceTest` after review fixes and combined report — **passed** (14 tests).
- Focused `ScreenshotContentVerifierTest` after the first digest expectation fix — **passed** (6 tests).
- Focused `GradleSigningConfigTest` first run — **1 failure** in `invalidAliasAndKeystorePathsAreRejected`: the keystore path pattern accepted a `..` segment. Added an explicit segment check; the full run below passed.
- Full `./gradlew --no-daemon -Pclydevibe.prebuiltNative=true testDebugUnitTest assembleRelease` after the reviewed Gradle signing slice — **BUILD SUCCESSFUL**:
  - 66 test classes, **329 tests**, 0 failures, 0 errors, 0 skipped.
- `apksigner verify --verbose --print-certs app/build/outputs/apk/release/app-release.apk` — **Verifies** with APK Signature Scheme v2, one debug signer (`CN=Android Debug`). Built APK is not v3 signed, so it has no lineage; this is expected for the local debug signing config.
- `apksigner verify --min-sdk-version 28 --verbose --print-certs app/src/test/resources/signing/rotation-v3.apk` — **Verifies** with v3 and v3.1; reports new cert for SDK 33+ and old cert for SDK 24–32.
- `apksigner verify --min-sdk-version 28 --verbose --print-certs app/src/test/resources/signing/single-key-v3.apk` — **Verifies** with v3, one signer, no v3.1.
- `apksigner verify --min-sdk-version 24 --max-sdk-version 35 --verbose --print-certs app/src/test/resources/signing/multi-signer-v31.apk` — **Verifies** with v2, v3 and v3.1 true; reports new signer for SDK 33+ and mid signer for SDK 24–32.
- APK contains `lib/arm64-v8a/libclydevibe.so`, `assets/proot/proot-aarch64.tar` and `assets/scripts/clydevibe-android.sh`.

Not performed in this environment:

- No physical Samsung Galaxy, DeX, external display, keyboard/mouse, vehicle, SSH-host or notification-delivery hardware test.
- No emulator/UI interaction or visual regression run.
- Local environment lacks root/sudo, so chroot provisioning and LXQt smoke were not run locally; both ran in GitHub main CI run `52820141276` and passed.
- Android CI run `52818965055` for PR head `931b7cb` **passed**, and main CI run `52820141276` for merged `48ce0d5` **passed**. Both uploaded `clydevibe-apk`; neither published a GitHub release. Main CI reported missing persistent test-signing secrets, so the publication step was skipped.
- PR CI runs `52840235300` for `1540597` and `52841013124` for `bb18bdb` **passed** (`conclusion: success`). Main CI run `52841988375` for `b9acd24` **passed**; step 24 **Publish signed ClydeVibe Alpha update** was skipped, so no Alpha release is published by the reviewed Gradle signing slice. Main CI run `52843056406` for docs-only commit `1946765` also **passed** (`conclusion: success`). The final handoff commit after this line is docs-only.
- No on-device or emulator UI check of the new screenshot-content verification dialog was run.
- No automated test can prove that Android AlarmManager delivers at a desired wall-clock time under a specific OEM battery policy.
- No full APK content-signature verification is performed by `ApkSigningLineage`; the existing `apksigner` action handles that separately.

## 5. Commits, branches and pull requests

Current slice branch: `feat/gradle-signing-config`, based on `main` at `933fc66` and merged into `main` at `ddb1328`. Earlier integration branch: `integration/roadmap-continue`, based on `main` at `9b461f2`.

- `1ea1ad1` — Merge PR `#191` (`c65809d`) into the integration branch.
- `ef1efcb` — Merge PR `#192` (`13ab70e`) after resolving the `ProjectIdeActivity.kt` and roadmap conflicts.
- `806837a` — Schedule review-only workflow reminders and capture smoke command results.
- `2431fc8` — Document ClydeVibe continuation state and exact Codex handoff.
- `1a492c1` — Verify APK rotation lineage and capture reviewed install results.
- `2fcd315` — Update Codex handoff with lineage verification and install capture results.
- `6e2b302` — Record GitHub app connection and remaining push credential step.
- `c181a83` — Add opt-in exact alarm timing for workflow review reminders.
- `005bea6` — Record optional exact-time reminder results in handoff.
- `d54de45` — Verify SDK-targeted multi-signer rotation across v2, v3 and v3.1 blocks.
- `27e02d2` — Record multi-signer rotation verification results in handoff.
- `bf51d0b` — Add combined signature and lineage report and tighten lineage review.
- `0d715d6` — Record combined signature report and review fixes in handoff.
- `931b7cb` — Verify saved device screenshot content and record pushed branch/PR CI/APK state.
- `48ce0d5` — Merge PR `#193` into `main`.
- `933fc66` — Record merge, main CI and Alpha publication status (on `main`; main CI run `52821345814` passed).
- `3b6680a` — Add reviewed Gradle project signing configuration.
- `1540597` — Record reviewed Gradle signing slice and main CI status.
- `bb18bdb` — Keep roadmap items listed and record signing slice for review.
- `ddb1328` — Merge PR `#194` into `main`.
- `b9acd24` — Record merged Gradle signing slice and roadmap preservation rule (main CI run `52841988375` passed).
- The next handoff-update commit follows `b9acd24` on `main`; see `git log -3`.

`main`, `feat/gradle-signing-config` and `integration/roadmap-continue` are pushed to `https://github.com/CKissinger1988/ClydeVibe.git`. PRs `#193` and `#194` are merged; PRs `#191` and `#192` are closed as superseded. Push authentication uses the project secret `GITHUB_TOKEN` through a repository-local credential helper; the secret value is never written to repository files.

## 6. APK build and release information

- Local artifact: `app/build/outputs/apk/release/app-release.apk`
- Local size: 3,056,715 bytes (about 2.92 MiB).
- Local SHA-256: `b6c64632000d0c33dc035e1a6dba7f2f3c3f7c715838d79b48e52a49cbd6fcce`.
- Built from the workspace after the reviewed Gradle signing code changes; only documentation/handoff changed afterward.
- APK manifest includes `android.permission.SCHEDULE_EXACT_ALARM` (confirmed with `aapt2 dump permissions`).
- `versionCode`: `30400`
- `versionName`: `1.0.3-alpha.30400`
- `package`: `dev.clydevibe`; minSdk 26; targetSdk 28; compileSdk 35.
- Signer: local debug key only (`CN=Android Debug`, cert SHA-256 `81738fc86c88b4d4bde73539161f1912e6c30c3a0b002e65b6b5ecaf67ee2b32`). This APK is **Alpha**, is not an in-place update for any existing build with a different signer, has no v3 lineage, and is not published.
- No direct public APK download URL exists yet. PR run `52818965055` and main run `52820141276` uploaded `clydevibe-apk` workflow artifacts (main artifact zip 2,960,396 bytes, digest `sha256:c2003cbb6491bf69585783840a83a6d108dc7b4eb0c772690487bde1c88ce969`, expires 2027-01-13), but artifacts require GitHub authentication and are not public release assets.
- No Alpha release published for `48ce0d5`: main CI's persistent test-signing step warned that secrets are absent and the Alpha publication step was skipped. The CI-built APK is therefore a temporary debug-signed test build, not a persistent Alpha update.
- No stable signing credentials were read, created or exposed. Stable signing and final DeX acceptance remain deferred.

## 7. Remaining roadmap requirements

The canonical list remains in `docs/DEVELOPMENT_EXPANSION_ROADMAP.md`. Roadmap items are never removed; completed items stay listed and are marked with the implemented slice for Codex review. The completion claim is limited to implemented and tested slices above. Unfinished work includes:

- Reviewed project-specific Gradle signing configuration: implemented slice above (`GradleSigningConfig.kt`, commits `3b6680a`/`1540597`/`bb18bdb`, merged as `ddb1328` through PR `#194`; main CI run `52841988375` passed on `b9acd24`); awaits Codex review. Roadmap wording keeps this item listed.

- Authorized automated trigger policy for workflows.
- Automatic capture for richer smoke/test workflows.
- Broader dependency management and reviewed dependency mutations across package managers; richer preview-to-editor mapping.
- Durable reusable remote recipes, artifact retrieval orchestration, broader remote editor capabilities, and live authorized SSH acceptance.
- Direct authorized Android USB permission forwarding into the Linux environment.
- Independent review evidence beyond local PTY delivery, deeper execution-path analysis, broader repair formats and richer process-level agent activity.
- Dedicated wake-word model, validated offline model availability, deeper context-specific wake commands, and Galaxy battery acceptance.
- OBD-II service/actuator tests, manufacturer-specific profiles, trusted calibration maps/scaling, validated vehicle-specific programming/recovery/stable-power interlocks. No safety-system or emissions defeat workflows.
- Physical Samsung Galaxy/DeX acceptance for LXQt, resizing, multi-window, keyboard/mouse, pointer context menus, notification delivery and sustained operation.
- Google Assistant system integration is not present; “Hey Clyde” remains an app-local foreground SpeechRecognizer experience. No Google Actions project or Assistant account setup was added.

## 8. Known issues and genuine blockers

- **GitHub publishing status:** project secret `GITHUB_TOKEN` authenticates terminal pushes. PR `#193` is merged as `48ce0d5`, PR `#194` is merged as `ddb1328`; PR CI passed on `1540597` and `bb18bdb`, and main CI run `52841988375` passed on `b9acd24`. PRs `#191` and `#192` are closed. Do not paste tokens into chat or files.
- **CI test-signing secrets / Alpha publication:** local builds use the debug signer. Main CI run `52820141276` passed but skipped Alpha publication because repository secrets `CLYDEVIBE_TEST_KEYSTORE_BASE64`, `CLYDEVIBE_TEST_KEYSTORE_PASSWORD`, `CLYDEVIBE_TEST_KEY_ALIAS` and `CLYDEVIBE_TEST_KEY_PASSWORD` are not configured (the configure step emitted a warning). No Alpha release exists for this continuation.
- **Physical hardware testing** remains owner-only. No hardware acceptance is claimed.
- **Screenshot verification limits:** supports only non-interlaced 8-bit grayscale, grayscale-alpha, RGB and RGBA PNG within 8192 px per side, 16M pixels, 32 MiB files and 64 MiB raw pixels. Palette, 16-bit, interlaced, trailing-data and corrupt files are rejected or reported unsupported. Sampling uses at most a 128×128 grid, so tiny differences may be missed; uniform captures may be legitimate flat-color screens. No OCR, expected-screen matching, UI test or device/emulator run exists.
- **Reviewed Gradle signing limits:** supports only an `app` module with one `app/build.gradle` or `app/build.gradle.kts` file and no existing `signingConfig`/`signingConfigs`; it does not modify existing signing blocks or merge into them. Generated Groovy/Kotlin scripts are unit-tested for content and validation but were not compiled by a real Gradle release build here. The user must set the two password environment variables in the Linux environment. The review/apply dialogs were not run on a device or emulator.
- **Notification delivery** depends on Android notification permission, OEM battery settings and Doze. Reminders default to inexact delivery; opt-in exact timing depends on Android exact-alarm access and can still be delayed by OEM policy. Force-stop clears pending alarms until relaunch. No physical exact-alarm permission flow or delivery test was done.
- **Proof-of-rotation limits** are intentional and documented: up to one signer per v2/v3/v3.1 block is bound, though multiple SDK-targeted blocks from one lineage are supported; no APK content-signature verification inside the lineage parser; multiple signers inside one block report `UNAVAILABLE`; no proof attribute means no lineage conclusion; an Android-reported signer outside the verified block signers still produces `SIGNER_MISMATCH`. Verification does not prove update eligibility.
- **Combined report limits:** `apksigner` runs only inside the Linux environment with an installed Android SDK; failure leaves signature evidence unverified. The report combines checks and observed reference comparisons only. It does not install the APK, establish signer trust, guarantee Android update acceptance, or authorize release. No combined-report UI flow was run on a device or emulator.

## 9. Exact recommended next development steps

1. Owner configures the four persistent CI test-signing repository secrets (`CLYDEVIBE_TEST_KEYSTORE_BASE64`, `CLYDEVIBE_TEST_KEYSTORE_PASSWORD`, `CLYDEVIBE_TEST_KEY_ALIAS`, `CLYDEVIBE_TEST_KEY_PASSWORD`). Then run the main Android CI workflow; a single prerelease Alpha `test-v1.0.3-alpha.<run>` should publish. Copy its direct asset URL into this handoff and issue `#167`. Until then, do not claim a public Alpha release; only authenticated workflow artifacts exist.
2. Clean up the legacy `AgentTerm-debug*.apk` assets from the old `v0.1.0-debug` release, review/close issue `#171` with a note that its findings were verified, and confirm issue `#167` has no newer owner instructions.
3. Continue the remaining roadmap with small, independently tested slices. Feasible next slices that need no hardware/credentials:
   - Add automatic capture for richer reviewed smoke/test workflows beyond install-only and smoke.
   - Add an authorized automated trigger policy for workflows that preserves explicit foreground approval and never starts steps unexpectedly.
4. Keep physical Galaxy/DeX, notification-delivery, SSH-host, vehicle/OBD and USB-permission acceptance clearly blocked until owner hardware/credentials are available. Never claim hardware acceptance from CI or unit tests.


## 10. Codex resumed — post-handoff regression review (2026-12-30)

- Fresh clone of `main` at `e235997`; verified GitHub main CI run `52844099094` succeeded. PRs #193/#194 are present; issue #167 remains the full mandatory scope.
- Review of the previous agent's 41-file change set began with the Gradle signing, workflow reminder and release evidence paths. No roadmap requirement was dropped. Older uncommitted npm preview work was examined in its original workspace and carried forward with hardening.
- Gradle signing: corrected the generated Kotlin applied script by using a shared dynamic Groovy script for both build-file DSLs, rather than Kotlin type-safe Android accessors. Preserve existing legacy scripts; guard direct packaging, install, signing and flavored release tasks when credentials are absent. Added unit assertions for both DSLs and legacy script preservation. Existing affected Kotlin script installations must be reviewed/migrated manually; no project files are silently rewritten.
- npm mutation: bounded private strict-JSON preview for exact versions and removals in root dependencies/devDependencies/optionalDependencies/peerDependencies. No npm execution, network, lifecycle scripts, installs or lockfile writes. Apply only through the existing clean-tree and reviewed Git patch workflow. Tests cover scoped packages, unchanged lockfile, no-change and malformed duplicate-key rejection. Actual shell preview/apply validation passed on a disposable manifest, including remove and symlink rejection.
- Go mutation: reviewed root `go.mod` add/change/remove for a validated module path and exact v-prefixed version. A bounded no-follow snapshot is parsed/edited with local `go mod edit` under `GOTOOLCHAIN=local`, `GOPROXY=off`, `GOSUMDB=off`, `GOWORK=off`, `GOENV=off` and empty `GOFLAGS`; only `go.mod` is diffed, with application behind the existing checked Git patch review. No package, network, `go.sum` or source changes. Official Go 1.23.12 integration coverage verifies an initially empty requirement list, indirect status preservation, removing the last requirement, no-op and malformed duplicate rejection. Focused Go/npm suites pass together (`6 tests`).
- Local `sh tools/test-scripts.sh` passed. `git diff --check` passed. Local Gradle wrapper startup failed downloading Gradle 8.9 (network unreachable); Android SDK is absent. Use GitHub CI to validate the Kotlin tests and APK build; no device UI or hardware acceptance is claimed. Generated project signing script execution with a real AGP project is still a required acceptance test.
- Workflow reminder regression: rename invalidates stale notification text; dismissal PendingIntent has a distinct timestamp-bound identity and is checked against persisted due time so an old action cannot clear a newly scheduled reminder. Added focused policy coverage. APK evidence/screenshot/lineage review found no additional confirmed defect in that narrow review; more testing remains required.


## 11. Integrated follow-up validation

- PR #195 merged into `main` as `3cbca7b` after PR CI `52845529379` passed. Main CI `52846647270` also passed including the Android APK and ARM64/runtime verification; persistent Alpha publication remained skipped because signing secrets are not configured. No new public APK URL or stable release is claimed.
- Standalone Kotlin 2.2.10/JUnit checks passed (22 focused signing/npm/reminder/patch tests and 34 previous-agent APK lineage/update/screenshot/external-launch/wake tests). The complete Android CI remains the build gate.
- Real project signing verification: fetched Gradle 8.9, Android SDK 35 and build tools 35.0.0 into a disposable test location, generated both project signing configurations with ClydeVibe's actual `GradleSigningConfig` helper, then used AGP 8.7.3 to build minimal Kotlin DSL and Groovy DSL Android applications. Both correctly rejected `:app:assembleRelease` without passwords and built a signed release APK with disposable test credentials. Both APKs passed `apksigner verify`. No production signing key or project was used. Existing legacy Kotlin signing scripts remain explicitly review-only.
- Additional hardening: signing build-file reads are bounded, strictly decoded and refuse symbolic links; append failures no longer claim no modification unless the reviewed bytes are verified unchanged. Screenshot file reads are length-bounded and non-following. Screenshot history results remain associated with the original device action, and stored outcome must agree with sampled-content status.
- Delegated focused work to a lower-cost model where suitable, reviewed its changes personally, corrected missing smoke digest integration and Go empty/indirect requirement edge cases before integration. All existing features and roadmap items remain intact.
- Reviewed OpenCode timeout/ELF/PATH, LXQt runtime isolation, remote xattr and DeX menu fixes from issue #171 against current source; physical DeX interaction acceptance remains open. Issue #167 is current.
- Combined follow-up local tests: 28 focused signing/PNG/history/session tests against the actual SDK classes passed; Go/npm suites passed (6 tests) using SHA-256-verified official Go 1.23.12 including no-dependency, indirect, last-require removal and no-op rejection. Smoke shell tests include real emitted capture-digest evidence and verified fake-ADB capture. No actual phone, external display, SSH host or vehicle testing occurred.

## 12. Lead-agent review and usage policy

- PR #196 merged as `fe45861` after PR CI run `52848843649` completed successfully; main CI run `52849637281` then passed unit tests, single APK build, ARM64 runtime and signature checks. Alpha publication was skipped because persistent test signing was unavailable. PR #195 is also merged and its main CI succeeded; the earlier signing acceptance limitation is superseded by the real fixture tests in section 11.
- Standing owner instruction: use the least costly capable model for suitable ClydeVibe work, minimize repetitive context and usage, and retain lead-agent review and testing before integration. Root `AGENTS.md` carries this instruction forward.

- Next integrated slice: explicit one-shot foreground workflow authorization (scheduled due time or an already foreground-observed event), encrypted reusable SSH sequences bound to project/profile, and reviewed root Python exact-pin declaration edits. All three were implemented on isolated worktrees by lower-cost models, reviewed and corrected before integration. Combined Kotlin/JUnit validation of the workflow, remote recipe, Go/npm/Python suites passed (19 tests). Android Keystore APIs compiled against SDK 35; actual keystore persistence and SSH transport require hardware/host acceptance. Full application build is a PR CI gate, because local AGP/Kotlin plugin resolution was unavailable. Existing workflow review gates and unsaved remote sequence behavior remain.
- Remaining work still includes richer authorized automation, dependency/resolution support, remote artifact/editor capabilities, Android USB forwarding, independent debug/review evidence, voice model/system integration, validated vehicle-specific adapters, and actual Samsung Galaxy/DeX acceptance. No roadmap-complete or stable-release claim.

## 13. Recovery continuation 2026-12-30

- Pulled clean `main` from `e235997` to `8cda8f3`. Reviewed `AGENT_RECOVERY_HANDOFF.md`, `AGENTS.md`, roadmap and prior handoff. Latest main CI run `52860620991` for `8cda8f3` completed with success. No open pull requests.
- Signing credential access check (names/status only, no secret values read or printed): repository secret names contain all four stable release secrets (`CLYDEVIBE_KEYSTORE_BASE64`, `CLYDEVIBE_KEYSTORE_PASSWORD`, `CLYDEVIBE_KEY_ALIAS`, `CLYDEVIBE_KEY_PASSWORD`); the test signing set is incomplete (only `CLYDEVIBE_TEST_KEYSTORE_BASE64` exists; the three test password/alias secrets are missing). Therefore main CI still skips Alpha publication; no new Alpha release exists. Local development has only the debug keystore; no stable or test keystore files are present locally. Do not claim certificate fingerprints were verified.
- Added `app/src/main/java/dev/clydevibe/ui/CargoDependencyMutation.kt`: reviewed root `Cargo.toml` dependency edits. Validates crate names and full SemVer, stores changes as exact `=version` requirements, and boots a private bounded Python snapshot that preserves unrelated lines/comments and refuses symlinks, malformed UTF-8, duplicate keys, complex inline tables/dependency subtables, workspace/patch/replace manifests, multi-line entries or strings, unsupported existing requirements and unchanged manifests. Generates only a single-file Git diff through the existing checked repair review gate; no Cargo command, network access or `Cargo.lock` change.
- Wired **Command palette → Review Cargo dependency declaration change** (`showCargoDependencyMutation` / `previewCargoDependencyMutation`) and allowed `Cargo.toml` in the shared dependency patch preview.
- Added `app/src/test/java/dev/clydevibe/ui/CargoDependencyMutationTest.kt` (3 tests): validation, offline/private command checks, and real Python/Git preview apply for change, no-change, remove, add to an existing section, add a missing section, and rejection cases.
- Local focused test `./gradlew --no-daemon -Pclydevibe.prebuiltNative=true testDebugUnitTest --tests 'dev.clydevibe.ui.CargoDependencyMutationTest'` passed (3 tests). `sh ./tools/test-scripts.sh` passed. Full `./gradlew --no-daemon -Pclydevibe.prebuiltNative=true testDebugUnitTest assembleRelease` passed: 73 test classes, 359 tests, 0 failures, 0 errors, 1 skipped; BUILD SUCCESSFUL. Local debug-signed Alpha APK: 3,105,951 bytes, SHA-256 `9ab1264df6d374404943b7689e56f7b2c4b93e2989e7eee30bb1b5c168501095` (not published).
- PR `#198` opened and merged into `main` as `5d72553` after PR CI run `52863577568` on `697f80f` succeeded. Codex review remains.
- Added `app/src/main/java/dev/clydevibe/ui/RemoteArtifactTransfer.kt` and wired **Retrieve file** in the remote file preview and preview-unavailable dialogs in `EnvironmentWorkbenchActivity`: retrieves one non-sensitive regular file up to 8 MiB using existing trusted noninteractive SSH and a host-side Python `O_NOFOLLOW` helper, parses framed base64 with SHA-256/size checks, and saves without overwrite into the project's ignored `.clydevibe/remote-artifacts` folder. Rejects symlinks, oversized/malformed output, invalid names, existing destinations and digest mismatches. No live SSH host test was performed.
- Added `app/src/test/java/dev/clydevibe/ui/RemoteArtifactTransferTest.kt` (3 tests): eligibility/name validation, SSH command checks, and real local Python script transfer/parser/save/tamper/symlink/limit cases. Focused test passed. `sh ./tools/test-scripts.sh` passed. Full `./gradlew --no-daemon -Pclydevibe.prebuiltNative=true testDebugUnitTest assembleRelease` passed: 74 test classes, 362 tests, 0 failures, 0 errors, 1 skipped; BUILD SUCCESSFUL. Local debug-signed Alpha APK: 3,105,951 bytes, SHA-256 `22c2c72769c574bb412e72f1a7825995989855acae49a23489568fd72cf605d9` (not published).
- PR `#199` opened and merged into `main` as `594479b` after PR CI run `52865703227` on `32d6eff` succeeded. Codex review remains.
- Added `app/src/main/java/dev/clydevibe/ui/GradleVersionCatalogMutation.kt`: reviewed `gradle/libs.versions.toml` `[versions]` exact-version add/change and alias removal on a bounded private Python snapshot. Validates aliases and full semantic versions (including date-based values like `2024.09.03`), preserves comments and unrelated tables, refuses symlinked `gradle` dir/file, duplicate aliases, complex/quoted/subtable entries, multi-line strings, dynamic/range values, and removal while `version.ref`/`ref` still references the alias. Generates only a single-file Git patch through the checked repair review gate; no Gradle command, resolution or lockfile change.
- Wired **Command palette → Review Gradle version catalog change** (`showGradleCatalogMutation` / `previewGradleCatalogMutation`) and allowed `gradle/libs.versions.toml` in the shared dependency patch preview.
- Added `app/src/test/java/dev/clydevibe/ui/GradleVersionCatalogMutationTest.kt` (3 tests): validation, offline/private command checks, and real Python/Git preview apply/change/remove/add/rejections including symlinked directory. Focused test passed. `sh ./tools/test-scripts.sh` passed. Full `./gradlew --no-daemon -Pclydevibe.prebuiltNative=true testDebugUnitTest assembleRelease` passed: 75 test classes, 365 tests, 0 failures, 0 errors, 1 skipped; BUILD SUCCESSFUL. Local debug-signed Alpha APK: 3,105,951 bytes, SHA-256 `f81d1d58bd7974769daa30d9b41e5a93b3a931a7cc6cbe9a3a69edb895758045` (not published).
- PR `#200` opened and merged into `main` as `bcc33d6` after PR CI run `52867437182` on `fbb4c1e` succeeded. All three slices (#198 Cargo edits, #199 remote retrieval, #200 Gradle catalog edits) are merged; Codex review remains.
- Remaining roadmap items stay listed. Nothing was removed from the roadmap.
- Added `app/src/main/java/dev/clydevibe/ui/MavenDependencyMutation.kt`: reviewed root `pom.xml` direct dependency exact-version edit/removal/addition on a bounded private Python snapshot. Tracks XML element nesting without external parsing, edits only the root `<dependencies>` section, preserves comments/formatting/other sections, refuses DOCTYPE/entity/CDATA, malformed nesting, duplicate coordinates, property/range/complex versions, missing explicit versions, inline removal, self-closing root dependencies for additions, symlinks and invalid UTF-8. Parses rendered XML with ElementTree before emitting a single-file Git patch. No Maven command, network access or resolution.
- Wired **Command palette → Review Maven dependency change** (`showMavenDependencyMutation` / `previewMavenDependencyMutation`) and allowed `pom.xml` in the shared dependency patch preview.
- Added `app/src/test/java/dev/clydevibe/ui/MavenDependencyMutationTest.kt` (3 tests): coordinate/version validation, offline/private command checks, and real Python/Git preview apply/change/remove/add/rejections including `dependencyManagement`, compact inline removal, malformed XML, symlinks and invalid UTF-8. Focused test passed.
- `sh ./tools/test-scripts.sh` passed. Full `./gradlew --no-daemon -Pclydevibe.prebuiltNative=true testDebugUnitTest assembleRelease` passed: 76 test classes, 368 tests, 0 failures, 0 errors, 1 skipped; BUILD SUCCESSFUL. Local debug-signed Alpha APK: 3,105,951 bytes, SHA-256 `1f4f684202b1591f698ae33c6ae5028f82ad993d6c52cb61831573906ec7ed9e` (not published).
- PR `#201` opened and merged into `main` as `0772c99` after PR CI run `52870173971` on `32325b7` succeeded. Codex review remains. All slices #198-#201 are merged; no open pull requests.
- Added `app/src/main/java/dev/clydevibe/ui/ComposerDependencyMutation.kt`: reviewed root `composer.json` declaration edits for `require` and `require-dev`. Validates lowercase `vendor/package` names and exact plain versions (optional `v` prefix, no leading-zero numeric identifiers); prepares a private bounded strict-JSON snapshot preserving unrelated sections, rejects duplicate keys, non-string dependency sections, existing complex matching constraints, malformed/oversized input, symlinks and unchanged manifests. Only a single-file reviewed Git patch updates the manifest; no Composer command, scripts, network or `composer.lock` change.
- Wired **Command palette → Review Composer dependency change** (`showComposerDependencyMutation` / `previewComposerDependencyMutation`) and allowed `composer.json` in the shared dependency patch preview.
- Added `app/src/test/java/dev/clydevibe/ui/ComposerDependencyMutationTest.kt` (3 tests): validation, offline/private command checks, and real Python/Git preview apply/change/add/remove/rejections including duplicate keys and complex constraints. Focused test passed. `sh ./tools/test-scripts.sh` passed. Full `./gradlew --no-daemon -Pclydevibe.prebuiltNative=true testDebugUnitTest assembleRelease` passed: 77 test classes, 371 tests, 0 failures, 0 errors, 1 skipped; BUILD SUCCESSFUL. Local debug-signed Alpha APK: 3,122,335 bytes, SHA-256 `1b4bf1e1cf04daf623b9f2423a343d6deeff5bfcf99854ebdfb842620383385c` (not published).
- PR `#202` opened and merged into `main` as `df2f176` after PR CI run `52873004163` on `4b1c0f2` succeeded. Codex review remains. All roadmap items remain listed; no open pull requests. Main CI run `52873798454` for `70b5ca4` passed.
- Simplified Composer version validation into `ComposerDependencyMutation.validVersion(...)`: requires a full three-part exact version with optional `v` prefix, rejects leading-zero numeric core or pre-release identifiers, range/wildcard/operator values and values over 64 characters. Aligned the Python existing-requirement check. Expanded `ComposerDependencyMutationTest` validation table and rejection fixture.
- Added `app/src/main/java/dev/clydevibe/ui/RubyGemfileMutation.kt`: reviewed root `Gemfile` gem exact-version add/change/remove on a bounded private Python snapshot. Preserves comments, quoting, unrelated lines and groups; rejects complex matching declarations/options, ranges/multiple constraints, duplicate target gems, symlinks, malformed input and unchanged files. No Bundler command, network or `Gemfile.lock` change; new gems append at top level.
- Wired **Command palette → Review Gemfile gem change** (`showRubygemMutation` / `previewRubygemMutation`) and allowed `Gemfile` in the shared dependency patch preview.
- Added `app/src/test/java/dev/clydevibe/ui/RubyGemfileMutationTest.kt` (3 tests): validation, offline/private command checks, and real Python/Git preview apply/change/add/remove/rejections. Focused Composer + Ruby tests passed. `sh ./tools/test-scripts.sh` passed. Full `./gradlew --no-daemon -Pclydevibe.prebuiltNative=true testDebugUnitTest assembleRelease` passed: 78 test classes, 374 tests, 0 failures, 0 errors, 1 skipped; BUILD SUCCESSFUL. Local debug-signed Alpha APK: 3,122,335 bytes, SHA-256 `91790ac82544ac4047b3f3d720f95b818df5fd761fa1489325ced2b865a84f7b` (not published).
- PR `#203` opened and merged into `main` as `29e5ed6` after PR CI run `52875106550` on `6908ef5` succeeded. Codex review remains. All slices #198-#203 are merged; no open pull requests. Main CI run `52875807241` for `4a172c5` passed.
- Added `app/src/main/java/dev/clydevibe/ui/PipfileDependencyMutation.kt`: reviewed root `Pipfile` exact `==version` add/change/remove in `[packages]` and `[dev-packages]` on a bounded private Python snapshot. Preserves comments, unrelated tables and formatting; rejects wildcards/ranges/inline tables, normalized duplicate names, subtables, multi-line strings, symlinks, malformed input and unchanged files. Only the reviewed single-file Git patch updates `Pipfile`; no pipenv/pip command, network or `Pipfile.lock` change.
- Wired **Command palette → Review Pipfile dependency change** (`showPipfileDependencyMutation` / `previewPipfileDependencyMutation`) and allowed `Pipfile` in the shared dependency patch preview.
- Added `app/src/test/java/dev/clydevibe/ui/PipfileDependencyMutationTest.kt` (3 tests): validation, offline/private command checks, and real Python/Git preview apply/change/add/remove/new-section/rejections. Focused test passed. `sh ./tools/test-scripts.sh` passed. Full `./gradlew --no-daemon -Pclydevibe.prebuiltNative=true testDebugUnitTest assembleRelease` passed: 79 test classes, 377 tests, 0 failures, 0 errors, 1 skipped; BUILD SUCCESSFUL. Local debug-signed Alpha APK: 3,122,335 bytes, SHA-256 `943cd260cdbc6015f6a7f6ddca1c1361f10e85cad19f22f91e0a8a53a4973f8d` (not published).
- PR `#204` opened and merged into `main` as `9f3830f` after PR CI run `52876687596` on `9437492` succeeded. Codex review remains. All slices #198-#204 are merged; no open pull requests. All roadmap items remain listed.
- Enhanced `PreviewSourceNavigation.kt` with `linkedCandidates(root, sourceRelative, html)`: parses up to 200 `script src`, `link href`, `img src` and `source src` references from a bounded HTML preview source and returns up to 40 existing local text-file assets. Rejects remote, scheme, protocol-relative, traversal, hidden, percent-slash, control/format, malformed and backslash paths; resolves only through the existing guarded `resolve` check. No script execution, source maps or dynamic route mapping.
- Wired `showPreviewSourceCandidates()` to read the primary resolved HTML source (max 512 KiB) and offer a separate **Linked local assets** list that opens files only after re-resolving them safely.
- Expanded `PreviewSourceNavigationTest.kt` with deterministic linked-asset tests (root/public resolution, relative assets, deduplication, remote/traversal/missing/anchor rejection, oversized HTML, hidden source). Focused test passed. `sh ./tools/test-scripts.sh` passed. Full `./gradlew --no-daemon -Pclydevibe.prebuiltNative=true testDebugUnitTest assembleRelease` passed: 79 test classes, 378 tests, 0 failures, 0 errors, 1 skipped; BUILD SUCCESSFUL. Local debug-signed Alpha APK: 3,122,335 bytes, SHA-256 `3d651fc79e2f100c626616d26b99d78e90fb0c2d2aa0ada964b9f8c7b349e1ba` (not published).
- PR `#205` opened and merged into `main` as `f1cfbd4` after PR CI run `52878517209` on `db39c0f` succeeded. Codex review remains. All slices #198-#205 are merged; no open pull requests. All roadmap items remain listed.
- Added `app/src/main/java/dev/clydevibe/ui/PyprojectDependencyMutation.kt`: reviewed root `pyproject.toml` `[project] dependencies` exact `name==version` add/change/remove on a bounded private Python snapshot. Preserves comments, quoting, indentation and other tables; rejects ranges/markers/extras/wildcards, non-empty one-line arrays, nested arrays/tables, duplicate normalized names, duplicate/missing `[project]`, multi-line strings, symlinks, malformed input and unchanged files. Only the reviewed single-file Git patch updates `pyproject.toml`; no pip/uv/poetry command, network or lockfile change.
- Wired **Command palette → Review pyproject.toml dependency change** (`showPyprojectDependencyMutation` / `previewPyprojectDependencyMutation`) and allowed `pyproject.toml` in the shared dependency patch preview.
- Added `app/src/test/java/dev/clydevibe/ui/PyprojectDependencyMutationTest.kt` (3 tests): validation, offline/private command checks, and real Python/Git preview apply/change/add/remove/empty-array/missing-array/rejections. Focused test passed. `sh ./tools/test-scripts.sh` passed. Full `./gradlew --no-daemon -Pclydevibe.prebuiltNative=true testDebugUnitTest assembleRelease` passed: 80 test classes, 381 tests, 0 failures, 0 errors, 1 skipped; BUILD SUCCESSFUL. Local debug-signed Alpha APK: 3,122,335 bytes, SHA-256 `946a6271db72955f1f9a75b741394e2c790699bdca59fdcdbb12a38e535acc38` (not published).
- PR `#206` opened and merged into `main` as `27c4fb1` after PR CI run `52880771170` on `85a758c` succeeded. Codex review remains. All slices #198-#206 are merged; no open pull requests. All roadmap items remain listed.
- Added `PreviewSourceNavigation.linkedCssCandidates(root, sourceRelative, css)`: bounded CSS comment removal and one-pass parsing of `url(...)` and quoted `@import` references yields up to 40 existing local text assets; rejects remote, `data:`, scheme, traversal, hidden, percent-slash, control/format and malformed references; resolves only through the guarded `resolve` check. No script execution or source-map claims.
- Wired `showPreviewSourceCandidates()` to offer linked local assets for a resolved CSS source as well as HTML.
- Expanded `PreviewSourceNavigationTest.kt` with deterministic CSS linked-asset tests (document order, comments ignored, relative/root/public resolution, remote/data/traversal rejection, unclosed comment, hidden source and size limit). Focused test passed. `sh ./tools/test-scripts.sh` passed. Full `./gradlew --no-daemon -Pclydevibe.prebuiltNative=true testDebugUnitTest assembleRelease` passed: 80 test classes, 382 tests, 0 failures, 0 errors, 1 skipped; BUILD SUCCESSFUL. Local debug-signed Alpha APK: 3,122,335 bytes, SHA-256 `10eade2b16ec8148416699215abfe22b7db73d09b7f929ab238906610c11bd32` (not published).
- PR `#207` opened and merged into `main` as `4c36f0c` after PR CI run `52882201828` on `2afbe10` succeeded. Codex review remains. All slices #198-#207 are merged; no open pull requests. All roadmap items remain listed.
- Added `app/src/main/java/dev/clydevibe/ui/LockfileConsistencyCheck.kt`: read-only static consistency report for root Composer (`composer.json`/`composer.lock`), Cargo (`Cargo.toml`/`Cargo.lock`), Pipfile (`Pipfile`/`Pipfile.lock`) and Bundler (`Gemfile`/`Gemfile.lock`) pairs, alongside existing npm and Go checks. Uses bounded no-follow reads (256 KiB manifests, 2 MiB lockfiles), limits declarations/lock entries, rejects symlinks, invalid UTF-8, NUL and malformed/unsupported input, hides raw dependency specifications, and lists only manifest declarations (not transitive lock-only entries). Compares exact versions, stable Cargo caret versions, Pipfile wildcards and Gemfile exact versions; marks other constraints unchecked. No package manager, resolver or network command runs and no file is changed; results do not prove installed state, integrity or security.
- Wired **Command palette → Review lockfile consistency** (`showLockfileConsistencyCheck`) with a read-only report dialog and Refresh action.
- Added `app/src/test/java/dev/clydevibe/ui/LockfileConsistencyCheckTest.kt` (3 tests): all four ecosystems with match/different/missing/unchecked rows and no raw specs, empty project/missing lock/malformed/unsupported/symlink/oversized handling, and missing-row reporting for unchecked constraints. Focused test passed. `sh ./tools/test-scripts.sh` passed. Full `./gradlew --no-daemon -Pclydevibe.prebuiltNative=true testDebugUnitTest assembleRelease` passed: 81 test classes, 385 tests, 0 failures, 0 errors, 1 skipped; BUILD SUCCESSFUL. Local debug-signed Alpha APK: 3,138,719 bytes, SHA-256 `1a78aba5624094f441bc3ff4431ccbc4f3bed7a6631ea04b5084859a1adfb198` (not published).
- PR `#208` opened and merged into `main` as `22611cb` after PR CI run `52885761438` on `df7ce19` succeeded. Codex review remains. All slices #198-#208 are merged; no open pull requests. All roadmap items remain listed.
- Added `app/src/main/java/dev/clydevibe/ui/TaskExecutionPath.kt`: deterministic bounded execution-path clue extraction from retained redacted task logs. Reports failed Gradle tasks, last 12 task steps, up to 40 relative source locations (Kotlin/Java compiler with optional colon, TypeScript, C/C++/Go-style colon diagnostics, Rust arrows, Python tracebacks), up to 20 failed test identities and a small exception chain. Refuses absolute, hidden, traversal and control/format paths; clues are not a verified root cause.
- Updated `showTaskLogTriage` to include the rendered execution-path report and offer a **Source locations** list that opens only through `ProjectIntelligence.resolveMapFile` and selects the reported line after the guarded editor opens the file. `openFile` now accepts an optional line and existing direct calls keep their behavior.
- Included the rendered execution-path clues in `DebugAssist.createPrompt` alongside task log triage.
- Added `app/src/test/java/dev/clydevibe/ui/TaskExecutionPathTest.kt` (3 tests): extraction of tasks/trail/locations/tests/exceptions with redaction, unsafe/absolute/hidden/oversized line rejection, and limits for locations/tests/tasks/output. Existing `DebugAssistTest` and `TaskLogTriageTest` also passed. `sh ./tools/test-scripts.sh` passed. Full `./gradlew --no-daemon -Pclydevibe.prebuiltNative=true testDebugUnitTest assembleRelease` passed: 82 test classes, 388 tests, 0 failures, 0 errors, 1 skipped; BUILD SUCCESSFUL. Local debug-signed Alpha APK: 3,155,103 bytes, SHA-256 `f5a575ec789046e323fdccca38d22bec62e1747e185847b7bf22db5b1808b25b` (not published).
- Current slice branch: `feat/task-execution-path`; original PR CI run 52888311890 succeeded. Reconciled with newer main (afd90f8), preserving USB and task-source history; refreshed CI required. All roadmap items remain listed.

- Lead review: bound failed-task count consistently and remove bidi/control characters from execution clues; selecting a diagnostic for the already-open file now switches to the editor panel without discarding changes. Shell regression suite and diff checks passed; refreshed Android CI required because Gradle is unavailable locally.

### USB bridge regression review (after PR #212)

- Fresh fetch established `afd90f8` as the starting main commit. The earlier local USB permission gate work was preserved and reconciled on a clean branch. Other old worktrees were not overwritten.
- Hardened callback matching to a single short-lived random token bound to the current device ID/name, rechecked actual Android permission and attachment before opening, cancelled stale requests on detach/disconnect, and closed failed serial connections. Serialized USB request/callback and lifecycle operations.
- Hardened the localhost control bridge: bounded newline-terminated ASCII framing, absolute read deadline, reject extra arguments and ambiguous duplicate VID/PID matches, report request/connect failure instead of unconditional success, and close active sockets on stop. Fixed USB enumeration's expression-body early return.
- Added policy tests for callback identity, replay, expiry, cancellation, oversized/unterminated/invalid command framing. Shell helper suite passed; diff whitespace checks passed. Local Android compilation and Kotlin unit tests were blocked by unavailable Gradle 8.9 distribution (network unreachable). CI and owner physical-device/DeX acceptance remain required. No new APK or release.
- Reviewed the cumulative file inventory since recovery handoff; see the following lead-review work log for targeted source review and pending CI. No roadmap items are removed or marked complete.


### Lead review and regression fixes after PR #212

- Main advanced to `741e5fc`: PR #213 (USB bridge status UI) passed CI `52897093544`, merged as `79dd981`; PR #209 (task execution-path clues and editor line selection) reconciled with current main, corrected bounds/format handling and preserved editor state, passed CI `52897647259`, merged as `741e5fc`.
- PR #214 (USB callback gate and control channel) reconciled with merged #209/#213, preserving both documentation histories. Refreshed CI required.
- PR #215: retrieved-artifact framing bounded by declared size, off-main-thread decoding/hashing, no partial payload in diagnostics, exclusive no-follow channel save/check; existing destination and ignore-file regression coverage. CI pending.
- PR #216: independently validate Gradle version catalog before/after with Python 3.11+ tomllib, detect single-quoted and expanded version references, normalized alias collisions and dotted aliases; six direct embedded Python cases passed. CI pending.
- PR #217: lockfile comparison fixes for shared Composer dev/production packages, Cargo exact/stable caret build metadata and unsupported constraints, and simple parenthesized Gemfile calls/block comments. CI pending.
- PR #218: review delegate and lead hardened HTML asset lookup for complete tags, exact attributes, comments, raw text, duplicate attrs and malformed tags. CI pending.
- PR #219: Cargo/Pipfile/Pyproject TOML semantic checks with Python 3.11+ (available in default Ubuntu 24.04), reject target array tables, quote dotted package names, preserve pyproject line endings and comma-before-comment; 13 direct embedded Python cases passed plus delegated focused checks. CI pending.
- Two lower-cost review agents handled bounded preview and TOML inspection; lead reviewed and improved both before pushing. Shell helper suite passed twice; local Gradle download failed (network unreachable). GitHub CI is required before further merges. Do not claim a new signed APK, physical USB/DeX acceptance or complete roadmap. Signing secrets remain unverified/incomplete per prior evidence.
- Old dirty worktrees remain preserved, not overwritten. Remaining review and roadmap work: deeper task/process evidence, richer workflow/smoke capture, broader resolver/remote orchestration, voice/model and vehicle/device-specific acceptance. Canonical roadmap is still mandatory.
