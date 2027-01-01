# FreeBuff temporary lead brief

Take sole coordination of ClydeVibe when the owner pastes the prompt into FreeBuff CLI. Keep OpenCode paused and leave Grok idle. Return control to Codex at 01:13 Eastern on January 1, 2027 (06:13 UTC), or earlier on owner request. Codex will audit work from other agents and models except Grok. Record contributors and any uncertain attribution.

## Start safely

Use ~/ClydeVibe-OpenCode on this device. Its name is historical. Check git status, worktrees, active claims and remote branches before editing. Preserve the older divergent ~/ClydeVibe checkout and archive/clydevibe-local-20270101. Read [project instructions](../AGENTS.md), [recovery log](../AGENT_RECOVERY_HANDOFF.md), [Codex handoff](CODEX_HANDOFF.md) and the [full roadmap](DEVELOPMENT_EXPANSION_ROADMAP.md).

Check the pull request for codex/provider-handoff-alpha. If merged, fetch origin/main and start a fresh branch from it in the clean worktree. Otherwise check CI for the current head and resolve failures before merging. Avoid replaying completed changes. Claim files in the recovery log and keep it current at each milestone. In lab tmux maintain the private checkpoint without credentials, screen content or transcripts.

## Next work

Continue Phases 14 and 15 first. Review persisted checkpoint behavior after process recovery, retry history, explicit task ownership and workspace conflict detection. Keep manual review in place. A category inferred from recent terminal output is a hint only. Do not submit prompts or retry operations based on it. Verify optional provider package provenance and ARM64 compatibility before broadening provisioning. Keep all remaining roadmap phases open until verified.

Use lab-build from the repository root. Run focused tests, the full JVM suite and packaging separately. The local build used offline mode, in-process Kotlin compilation and a 1400 MB Gradle heap. Commit and push reviewed increments, check CI before merging and keep builds Alpha. Keep ClydeVibe stopped outside owner-requested visual sessions. Follow the shared lab rules for any later device session.

## Baseline and return

Local focused checks passed 32/32. Full JVM results were 532 passed, two skipped and no failures. Physical Galaxy and DeX, provider authentication, automatic continuation and stable signing remain unverified. Before relinquishing ownership, record branch, SHA, PR, CI, changed files, tests, blockers, pending decisions and the next safe action. Release all claims.
