# Temporary OpenCode lead handoff

## Active lead · 2027-01-01 03:09 UTC

**Codex coordinates and updates handoffs only. OpenCode is paused.** This supersedes the temporary lead transfer below. Do not resume autonomous edits or replay work. The owner wants usage conserved and a single-agent fallback ready.

- Primary workspace is `~/ClydeVibe-OpenCode`, branch `codex/provider-handoff-alpha`. Preserve the divergent `~/ClydeVibe` checkout and archive branch. No reset, merge, release, installation or device actions.
- Last green GitHub source baseline is `56c46149`, [CI 53072162142](https://github.com/CKissinger1988/ClydeVibe/actions/runs/53072162142). OpenCode pushed checkpoint and cooldown work at `75ae20e6`. Its CI is unverified. It also left local changes in MainActivity, TerminalSession, ProviderFailoverPolicy and its test. A private backup of that source diff is at `~/.local/state/clyde-recovery/20270101-0309-opencode.patch`. Do not apply it over existing changes.
- Codex owns these notes. Review found an unbounded stored cooldown and false quota matches on ordinary plan or billing text. Both reviewers released the State and Policy fixes and tests. verify_only is running one focused build. OpenCode stays paused. Codex resumes implementation after the owner reset on 2027-01-01 at 01:13 Eastern (06:13 UTC).
- Single-agent recovery: check status, worktrees, HEAD and the local diff first. Read this section and latest recovery log before older instructions. Resolve confirmed issues in isolated changes, start with focused provider tests using lab-build, preserve manual review and never persist raw terminal output. Record findings, changed files, verification and the next safe step before relinquishing ownership.

2027-01-01 UTC · ClydeVibe Alpha · Android ARM64, Galaxy and DeX

## Start here

Use the clean worktree at `~/ClydeVibe-OpenCode` on `codex/provider-handoff-alpha`. The shared `~/ClydeVibe` checkout is divergent and contains earlier versions of the same changes. Leave it intact. The snapshot on `archive/clydevibe-local-20270101` preserves history for recovery only. Its old status and merge claims are superseded by this branch.

1. Read the applicable shared instructions, [AGENTS.md](../AGENTS.md), [recovery log](../AGENT_RECOVERY_HANDOFF.md), [Codex handoff](CODEX_HANDOFF.md) and [roadmap](DEVELOPMENT_EXPANSION_ROADMAP.md). Check `git status -sb`, `git worktree list`, fetch origin and compare HEAD with the remote branch. Inspect any newer commits before proceeding.
2. Check lab ownership and any matching private checkpoint. Claim only free files in the recovery log. Keep one lead and one writer per file. In a lab tmux session update the private checkpoint from this worktree. Never copy credentials, raw terminal history or private screen content.
3. Check GitHub Actions for the exact head. Use the Android CI workflow on this branch with stable publication disabled if no run exists. Investigate failures first. Do not merge or publish a release during the temporary handoff.

## Work inventory

| Owner | Delivered | Next check |
| --- | --- | --- |
| Codex and delegated reviewers | Profile launches, Agent Operations, activity history, saved handoff order, exclusions, pause, reviewed task metadata, routing tests and Termux artifact traversal | Verify CI and preserve the existing manual path |
| Grok | Optional CLI provisioning that tolerates missing binaries or install failures | Lead corrected the Grok package and pinned both versions. Verify provenance and Ubuntu ARM64 operation before wider use |
| FreeBuff | Identified database URL credentials escaping redaction | Regression added for database and token-only Git URLs. Review other note formats before any broader transfer |
| OpenCode | Earlier routing inspection. Codex finished the routing patch and tests | Take temporary lead after checking current claims |

All assignments above are released. New claims in the live recovery log take precedence. Keep Grok and FreeBuff on separate bounded tasks when available. Review their diffs and run a single integrated build.

## Next implementation slice

Start with [Phase 14 and Phase 15](DEVELOPMENT_EXPANSION_ROADMAP.md#phase-14--unified-agent-providers-and-quota-continuation). Trace how provider failures reach the terminal service. Add focused tests for explicit quota signals versus authentication, network, tool and task failures. Connect reliable quota evidence to a visible, opt-in review path with cooldown, pause and attempted-provider tracking. Keep ordinary shells and unrelated sessions out. Do not interpret arbitrary terminal text as permission to submit prompts or replay commands.

Today the user can open a new tab with a reviewed title and note marked **Needs review**. The original process stays open. The app does not yet transfer a full conversation, enforce single task ownership, or automatically resume work. Preserve every remaining roadmap item, including Phases 16–20. Record progress, tests, blockers and exact next action before returning control.

## Verified baseline

Source commit `03f64e895ac07324a257e5ceb99dff94f2d3afe9` on `a635105`. The later handoff update changes documentation only. Local JVM results were 522 passed, zero failures, two skipped (Go preview and remote text writer). The shell helpers passed with the Termux compatibility libraries. The local debug Alpha APK passed v2 signature, ZIP, ARM64 ELF, PRoot and resize asset checks. Its SHA-256 is `8f404621a1a1edcd74e8c31f0c8ea69a9e1bf8e6e1479d982de2896864ee3e11`. Build output stays local. Signing continuity, real provider login, live failover, SSH, device and vehicle acceptance are unverified.

Use focused tests first. Run tests and packaging separately to limit memory use.

```sh
lab-build --offline -Dorg.gradle.jvmargs="-Xmx1400m -Dfile.encoding=UTF-8" -Pkotlin.compiler.execution.strategy=in-process :app:testDebugUnitTest --tests 'dev.clydevibe.term.Provider*'
lab-build --offline -Dorg.gradle.jvmargs="-Xmx1400m -Dfile.encoding=UTF-8" -Pkotlin.compiler.execution.strategy=in-process :app:testDebugUnitTest
lab-build --offline -Dorg.gradle.jvmargs="-Xmx1400m -Dfile.encoding=UTF-8" -Pkotlin.compiler.execution.strategy=in-process :app:assembleDebug
```

Keep the installed app stopped between owner-requested visual tests. No device or account actions are authorized by this handoff. Follow the lab display claim, device selection, focus, privacy and release instructions if the owner later requests testing.
