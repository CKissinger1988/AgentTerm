# ClydeVibe agent handoff

Updated 2027-01-01 (Codex takeover from OpenCode)

## Owner direction

One agent at a time. Preserve all existing functionality and complete every mandatory roadmap item in docs/DEVELOPMENT_EXPANSION_ROADMAP.md. No DeX or physical-device work unless explicitly requested. All builds remain Alpha until stable signing and owner-run acceptance. Continue uninterrupted through consolidation, comprehensive audit, repairs, and unfinished implementation. Keep provider actions, task execution and review owner-controlled.

## Verified consolidation

- OpenCode's PR #366 was merged before takeover (main merge 4eb7a60). Its prior local working copy remains preserved in archive/clydevibe-working-snapshot-20270101 (c577164e2a7a95d2d844460c58ce42a37ec5c52a); do not reset the original CLI workspace. Codex fetched it for comparison. Archive provider order matches main; main contains strengthened failover checkpoint redaction/policy/state, and includes the archive's execute-only-directory SSH traversal fix.
- Before consolidation main was 95a6b4cf53186ef52fbe418159a54b2a8a1663a4. PR #367 integration/unify exact tested head d71a9321aad833a49c477851e64ec9ecf79ad454 passed Android CI run 53100108959. Merged with history as d77780c0822538289af93679b2a07d5936eaab7d. Local fetch verified identical tree 37196c4a0920d6d4605a4afbd59738f28ad6d8c2, including all 93 previously open stacked PR heads. A fresh direct PR inventory found 12 closed and 82 open out of the 94 initially listed (including #367). All 82 remaining exact heads were confirmed ancestors of merged main. GitHub prevents retargeting stacked PRs (422 on #268); All 82 redundant stacked PRs were closed with their exact ancestry and combined CI evidence, retaining source branches; each update returned the expected head and closed state. Do not duplicate integration.
- Local shell helper suite passed, 11 Python RFB probe tests passed, and git diff --check passed on the tested integration tree. Fresh local Gradle/Android SDK unavailable in this executor; exact remote Android CI passed. Main push CI must be checked separately. No physical-device, live provider, SSH, vehicle or stable release acceptance is claimed.

## Audit in progress and active file claim

- PR #368, branch fix/consolidation-audit, based on d77780c0; exact remote head 7c5300f365b554932a1a9b35ded5f10917b595c1, CI 53101035783 passed. Merged as 31de98f547dfb79467e15a16da9406f068c12c3d. Released claim: TerminalSession.kt, TerminalService.kt, README.md, clydevibe-mcp.sh, DEVELOPMENT_EXPANSION_ROADMAP.md and this handoff.
- Found journal start ticks were read again from /proc after the original child could have exited and its PID been reused. Capture once at spawn before the reader/reaper starts, and reuse the original optional ticks for journal events. Correct misleading MCP guidance about skipping Freebuff trust prompts, retain explicit trust review, and consolidate stale duplicate roadmap remaining paragraphs without dropping outstanding work.
- Focused checks: bash syntax on MCP script, Python probe suite 11 passed, git diff --check passed. Exact audit branch Android CI passed. No audit or roadmap completion claim.
- All original feature stacks are consolidated. Continue reviewing every feature stack against baseline and requirements (repair patch safety, lock consistency correctness, provider session lifecycle and trust, workflow evidence, remote editor, UI and update flow). Continue unfinished roadmap; current remaining scope includes broader task causality, independent review evidence, package resolution and mutations, remote recipe portability and provenance, preview source mapping, voice workflow, OBD validated capabilities, release and device acceptance requirements. Do not treat any remaining item as optional.

## Provider audit follow-up

- PR #369, branch fix/provider-attempt-history (based on exact contents of PR #368), remote head 4c54a3fb79b11263ab7baab941e2dac68b927ea7, CI 53101232731 passed; merged as fdb5d2f41036e9a2fe67b95590e139ab7048ec86 after local merge-tree matched exact tested tree c476d16c7f48300ce0c5b5a16a14be28b340741d. Released claim: MainActivity.kt, ProviderFailoverState.kt, ProviderFailoverStateTest.kt, roadmap and this handoff.
- Found handoff eligibility failed to record the selected target after provider launch, permitting repeated launches for the same source task. Switching between tasks also replaced the single persisted attempt record. Record successful target creation, preserve the source attempt, migrate legacy single-task state into a bounded 32-task history, and test separate task isolation, migration and bounded retention. Failed target creation remains eligible for an explicit retry. Cross-session task lineage and live quota acceptance remain unfinished.
- Local diff check and exact Android CI passed; parent #368 already merged. Continue the broader audit afterwards.

## Repair and preview evidence audit

- PR #370, branch fix/repair-preview-evidence follows #369; exact remote head 761a7ccc8efe2dc6414fa75daff3e8bf328e643c, CI 53101478928 passed. Merged as 373ba927288514369932504066271b900ed91b75 after local merge-tree matched exact tested tree 5bf54c5bcfa972ab1f757e4bc7f6a176f8b5720d. Released claim: ReviewedRepairPatch.kt and tests, PreviewPointInspection.kt and tests, ProjectIdeActivity.kt, roadmap and this handoff.
- Found copy verification compared current source and destination only, allowing both to be changed together after the reviewed patch. Rebind source type, mode and bytes to reviewed HEAD, reject symlink parents again during verification, use literal Git pathspecs for tracked-file queries and explicit relative paths for ignore checks. Test tampering with both copies and literal wildcard file names.
- Preview source point mapping previously ignored the rendered tag and clipped long IDs before lookup, allowing a false local-source mapping. Require the full bounded ID and matching tag, retain duplicate-ID rejection, bound bridge JSON, and accept only numeric rectangle values. Added focused regressions.
- Local git diff check, literal Git pathspec/check-ignore fixture, Git apply --check and exact Android CI passed. Continue independent audit of lockfile consistency, remote transport, workflow and update/runtime surfaces.

## Profile instruction file audit

- PR #371, branch fix/profile-instruction-files follows #370; exact remote head 2add2573c6381bdebacd4b7d1b5cbf3be9baf230, CI 53101887067 passed, merged a998999719a48e43b4ea06b00f94faff05186aa2 with exact tree 26ee56a234ee695a22ad5e4b35ebc7edfc918071 verified on main. Released claim: MainActivity.kt, AppEnv.kt, RootfsConfigurator.kt, clydevibe-profile-instructions.py, test_profile_instructions.py, tools/test-scripts.sh, README, roadmap and this handoff.
- Found profile launch could truncate user content after an unmatched managed instruction marker, follow a linked metadata directory/file, and continue after a failed edit. Replace the shell redirections with a bounded Python helper that validates complete marker pairs in all files, uses no-follow directory handles and regular-file checks, stages sibling temporary files and revalidates originals before atomic replacement, retains user bytes and modes outside only the managed block, and stops launch on failure. Managed runtime revision 13 refreshes helper without replacing Ubuntu. Correct README Grok model argument claim.
- Four focused host tests pass (user-content retention, repeated launch, malformed marker, linked directory/file, reserved marker). Entire local shell helper suite passed, including these four focused tests. Exact Android CI remains required. Device runtime compatibility has not been demonstrated. Keep prior PR merges in tested parent order.

## Provider task lineage audit

- PR #372, branch fix/provider-task-lineage follows #371; exact head 0e854e3a255d5745b4efc01f0c8167001d6a4cdb, CI 53102142717 passed, merged 3f48b19b5e9269e6c02431b9b18a7c56d04b82ee after exact merge-tree 9862b6d3960165f78edbacd8a903a3e2b103451a check. Released claim: MainActivity.kt, TerminalService.kt, TerminalSession.kt, AgentTaskIdentity.kt and focused tests, this handoff and roadmap.
- The attempted-provider history was keyed to the source session revision. An explicitly handed-off task or a same-title state/notes edit received a new revision and could revisit already-attempted providers. Persist a separate bounded lineage ID through explicit handoff and recovery, keep preview receipts bound to the exact source revision and state, and retain attempts across same-title updates. Clearing the task or assigning a different title starts new lineage. Existing records fall back to their original profile/revision identity.
- Added deterministic lineage, malformed-value, attempt-cycle and unrelated-task tests. Diff check passed; exact Android CI required. This does not automatically run, halt, or dispatch agents; source and target PTYs and owner review remain unchanged.

## Remote review and artifact audit

- PR #373, branch fix/remote-review-binding follows #372; exact head 13923f81c68e1caa7768c34c141184ed8df22f55, CI 53102391522 passed, merged ff6a02df06dbb4dd2873e04293b1ebdd8149dd23 with exact tree 892cd6112d4bc4afe5b3a347e46781674b183d17 verified on main. Released claim: RemoteEditPeerReview.kt, EnvironmentWorkbenchActivity.kt, RemoteArtifactTransfer.kt, both focused tests, roadmap and this handoff.
- Found an advisory remote replacement receipt could be reused for identical paths/content on another SSH endpoint. Bind receipts, prompt identity and storage keys to the existing nonsecret profile digest; old unbound receipts require new review. Support a legitimate root-directory SSH profile, recheck current profile/project before saving, and reject changed identity. No host/user credentials added to receipts.
- Artifact retrieval previously accepted any nonempty ignore file, including a rule exposing retrieved payloads or provenance. Require bounded, no-follow ignore rules that cover all retrieved files. Preserve custom files intact and refuse unsafe rules. Tests cover different endpoint identity, root path, malformed binding, incomplete ignore rules and explicit unignore.
- Diff check passed; exact Android CI required. Live authorized SSH and Android device acceptance remain unverified.

## Release evidence reliability audit

- PR #374, branch fix/release-evidence-validation follows #373; exact head 705133f3dc53e3db657169514b7784acd684fcc0, CI 53102647363 passed, merged f0190ae4d9025a224454a3d4c84f7c6451304d6a with exact tree 091ad78402a7f7a21bbcdde31d2343f16705073c verified on main. Released claim: SmokeReportEvidence.kt, SmokeLogcatEvidence.kt, BoundedCaptureEvidence.kt, ReleaseLabHistory.kt and focused tests, roadmap and this handoff.
- Report parser counted only affirmative status lines, allowing contradictory failure lines to be ignored. Count all status fields, reject duplicates, and preserve failed statuses. Bound report reads and screenshot/log snapshot hashing throughout the read, reject linked/changed/nonregular captures and require stable size and modification metadata. Unknown evidence source cannot be silently converted to manual owner attestation; older records lacking a source remain readable.
- No new device or log capture actions; only previously implemented offline evidence validation. Local diff check passed; exact Android CI required.

## Runtime download audit

- PR #375, branch fix/download-integrity follows #374; exact head 77aa45b2e4c83918d5d5c518bda2458d17b1fe52, CI 53102807651 passed, merged 9f34dfcb628767235941e36e9e585540cc10d709 after exact merge-tree d6f81ccad381740a8dbd48d61dc0bd2fdb6a50de check. Released claim: Downloader.kt, DownloaderTest.kt, Installer.kt, AppUpdateManager.kt, roadmap and this handoff.
- Shared downloader previously published short bodies even with a known content length, wrote into a predictable shared partial path, deleted the destination before promotion, and left partial data on errors. Use HTTPS-only requests including redirects, explicit identity encoding, bounded metadata (8 MiB) and binary payloads (2 GiB), exact known length, unique sibling staging and atomic replacement. Failed transfers clean their own partial and preserve an existing destination. Age out abandoned partials. Existing Ubuntu checksum and APK package/version/signer verification remain unchanged.
- Focused stream tests cover known/unknown lengths, short/oversized/empty payloads and final progress. Diff check passed; exact CI, actual network and Android runtime acceptance remain required.

## Roadmap implementation: synthetic failover rehearsal

- PR #376, branch feature/failover-rehearsal follows #375; exact head d8a1fe491979ef312b3710ca32eb94391c5ba6e7, CI 53102935613 passed, merged 8dd22ddfc582e72f11ca3a0792bbabe6da82d4e4 with exact tree b2d313e8d13ae03a261397f45d4f8c921203af63 verified on main. Released claim: MainActivity.kt, ProviderFailoverSimulation.kt, focused test, roadmap and this handoff.
- Phase 16 implementation resumes with a read-only failover simulation from Agent Operations Center. It uses the actual default failure classifier and routing rule with synthetic quota/authentication/network/provider/tool/task/unknown inputs, editable simulated pause/attempt/cooldown, and the configured provider order as read-only input. Shows the classification, simulated exclusions, candidate and reason; cannot submit prompts, launch sessions, read live terminal text, write settings or consume provider usage.
- Deterministic tests cover all synthetic categories, pause, exclusions, exhaustion and invalid order. Diff check passed; exact Android CI and owner acceptance required. This does not implement real automatic switching. Continue the remaining Phase 15/16 provider and task operations, other roadmap phases and independent audit.

## Roadmap implementation: task health and shared task board

- PR #377, branch feature/task-health-board follows #376; exact head 784b8b7b868edeb46f3498a053d3ac943114171d, CI 53103088621 passed; merged 8dca200be4a54c3bd70cfc3aa103021d9bbafe04 after exact merge-tree b6eb2ad7d30a761810521faad009804f898ae088 check. Released claim: MainActivity.kt, TerminalService.kt, AgentTaskHealth.kt and focused tests, roadmap and this handoff.
- Agent Operations Center gains a task board spanning current and pending saved agent sessions, filters by owner-declared state/needs attention, navigates to existing running PTYs or the explicit recovery list, and displays assigned session, provider, workspace, task metadata age, exact-revision checkpoint age and retained attempted providers. It does not claim exclusive ownership or a complete handoff timeline.
- Health classification distinguishes owner-declared states, unavailable processes, invalid timestamps and an old metadata update (30-minute review reminder), without treating terminal volume as progress or inferring quota/stalls from silence. Deterministic tests cover thresholds and clock rollback. Diff check passed; exact CI and hardware acceptance required. Actual progress evidence, explicit ownership claims, chronological handoff trail and automatic stall detection remain required.

## Roadmap implementation: explicit tracked-task ownership

- PR #378, branch feature/task-ownership follows #377; exact head 226f1404253f70f7af9d1e969fd73832600065c1, CI 53103313371 in progress. Claim: TerminalService.kt, MainActivity.kt, AgentTaskOwnership.kt and focused tests, roadmap and this handoff.
- Active tracked ownership uses stable lineage and persisted task IN_PROGRESS metadata only when the session process is available. Explicit Claim/Release actions and Save & claim enforce one active owner per lineage; a release returns metadata to Needs review without stopping or writing to native CLI. Existing conflicts are surfaced and new claims rejected until resolved. Restored fresh PTYs already transition in-progress to Needs review. Independent tasks and multiple independently tracked agent dispatch remain available; a conflicting claim cannot trigger the dispatch prompt.
- Task board shows the active claim/conflict and filters conflicts into Needs attention. Tests cover competing owner, release, unrelated tasks, unavailable processes, invalid identity and legacy conflict. Exact CI required. This is not OS-level enforcement against manually typed commands. Git diff/active-state preflight and owner-run testing remain open.

## Roadmap implementation: full owner-reviewed checkpoint fields

- PR #379, branch feature/checkpoint-continuity follows #378; exact head c38fb5c1af678ba42b26f64ba5d86e74eea48177, CI 53103541301 in progress. Claim: MainActivity.kt, ProviderFailoverState.kt and focused tests, roadmap and this handoff.
- Handoff editor exposes all six checkpoint fields (goal, owner directions, completed steps, changed-file notes, failure, next step). Empty optional fields are excluded, secret redaction and byte limits retained, and preview displays the exact retained fields before launch. On successful reviewed target creation, the checkpoint is privately copied to the recipient revision without refreshing its original age or submitting a prompt. View or clear a retained checkpoint via session menu.
- Replace overwritten global checkpoint record with bounded 32-revision history; migrate prior format, reject duplicate identities, keep exact revision and age constraints. Task board reads matching checkpoints across all retained tasks. Tests cover migration, field retention, explicit deletion, expiration, bounded record history and malformed identity. Diff check passed; exact CI required. Changed-file notes remain owner-authored, not Git evidence; preflight and restore snapshots remain required.

## Roadmap implementation: bounded Git handoff preflight

- Branch feature/handoff-git-preflight follows #379. Claim: MainActivity.kt, ProviderFailoverState.kt, AppEnv.kt, RootfsConfigurator.kt, HandoffGitSnapshot.kt, new bundled Python helper and host/unit tests, roadmap and this handoff.
- Owner-triggered handoff preview captures read-only Git HEAD, changed-path count and bounded status/unstaged-combined/staged diff fingerprints in the configured project directory. No raw project paths or diff contents emitted or retained. Git helper disables optional locks, filesystem monitor, external diff/textconv and global/system settings; bounds output and subprocess time. Runtime revision 14 refreshes the bundled helper without replacing Ubuntu.
- Checkpoint history stores capture metadata bound to the exact task revision; copied to reviewed recipient. Preview compares retained snapshot and reports running sessions and tracked owners. Explicit open rechecks snapshot and session/owner state, refuses changed state or expired revision. Non-Git/unavailable capture can only proceed via explicit Open unverified confirmation; it is never represented as verified. Does not prove untracked contents, submodule internals, actual CLI CWD or atomic worktree state.
- Three host Git fixture tests passed; added to shell helper suite. Focused Kotlin parser/retention tests and diff check added; exact CI and PRoot runtime acceptance required. Additional worktree recovery snapshots and restore drills remain required.

## Handoff procedure

Before editing, inspect git status, worktrees, remote state, active claims and this document. Record exact branch/commit, PR and CI states, changes, checks, limitations and next action at each milestone. Never store credentials, private screen content or raw transcripts. Quota hints cannot authorize automatic prompt submission or retries. Verify optional provider package provenance and ARM64 compatibility before expanding provisioning.
