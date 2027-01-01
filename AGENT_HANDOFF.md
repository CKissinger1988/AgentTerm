# ClydeVibe agent handoff

## Current owner direction

OpenCode is the temporary sole agent. Use one agent at a time; do not delegate or spawn agents unless the owner explicitly asks. DeX and lab-build workflows are not in use. Follow repository build instructions and do not perform device work unless requested.

## Workspace and Git

The intended project workspace is `~/ClydeVibe`. The current temporary provider work is in `~/ClydeVibe-OpenCode`, branch `codex/provider-handoff-alpha`. PR #366 targets `main`; latest checked head was `6e3cbb249be009ade5bb7c25f0f6a1a33997e996`, with Android CI still running and merge state UNSTABLE. Check current GitHub status before acting. Do not reset or overwrite the dirty `~/ClydeVibe` checkout; it contains local provider changes and is 53 commits behind origin/main. An archived snapshot exists at `archive/clydevibe-working-snapshot-20270101` (`c577164e`). Preserve it.

There are many other open PRs/branches, including a dependency chain. Review each branch's base, CI, review state, conflicts, and dependencies before merging. Merge only after required checks pass; update dependent PR bases in order. Do not force push. Record branches merged and remaining blockers here.

## Work and verification

Continue only unfinished provider work and required roadmap scope. Preserve owner review: quota hints cannot authorize automatic prompt submission or retries. Verify optional provider package provenance and ARM64 compatibility before expanding provisioning. Keep the app Alpha. Prior recorded local evidence is 32 focused tests passed and full JVM suite 532 passed, two skipped, zero failures; those results predate current docs and are not fresh verification. Check CI for the exact commit.

Provider authentication, automatic continuation, and stable signing acceptance are unverified. Do not claim device acceptance. Keep credentials, private screen content, and raw transcripts out of logs and handoffs.

## Handoff procedure

Before editing, check `git status`, worktrees, remote state, and active file claims. At completion record exact branch/commit, PR and CI state, changes, checks, limitations, blockers, and next safe action. Continue only unfinished work.
