# ClydeVibe agent handoff

## Current owner direction

OpenCode is the temporary sole agent. Use one agent at a time; do not delegate or spawn agents unless the owner explicitly asks. DeX and lab-build workflows are not in use. Follow repository build instructions and do not perform device work unless requested.

## Workspace and Git

- Intended project workspace: `~/ClydeVibe` (local `main` = `7dc0dce1`, 53 commits behind `origin/main` at `a635105a`). It has substantial modified/untracked local provider work (25 paths) and was **preserved** (no reset/clean/overwrite).
- Clean integration worktree: `~/ClydeVibe-OpenCode` on `codex/provider-handoff-alpha` (this handoff consolidation commit is on that branch). PR #366 targets `main`.
- Archive preserved: `archive/clydevibe-working-snapshot-20270101` (`c577164e`).
- Dirty `~/ClydeVibe` tracked changes overlap PR #366 but are an older/divergent variant (notably `TerminalService`/`RootfsConfigurator`/`MainActivity`/handoff docs differ; local also contains stale `docs/OPENCODE_HANDOFF.md` and lacks PR #366 files such as `.github/SECURITY.md`, `AgentTaskIdentity`, `ProviderFailoverState`, `TerminalSession`). Do not overwrite `~/ClydeVibe`; use PR #366 as the reviewable integration branch.

## PR / CI status (refreshed 2027-01-01)

- PR #366 https://github.com/CKissinger1988/ClydeVibe/pull/366 (open, base `main`, head `35efb4108637139b5a110c2a617b92d01032d0be`): Android CI `build-and-test` **SUCCESS** (https://github.com/CKissinger1988/ClydeVibe/actions/runs/53092875354/job/164408237300), CodeRabbit neutral. Merge state CLEAN. Earlier heads also green: `6fdb3f48` CI https://github.com/CKissinger1988/ClydeVibe/actions/runs/53092189571/job/164406025455, `b9d97224` CI https://github.com/CKissinger1988/ClydeVibe/actions/runs/53087264950/job/164390513765. Ready to merge after final confirmation of required checks.
- Open PR inventory: **103** open PRs (all CLEAN, none draft). 102 show latest `build-and-test` SUCCESS; #332 has a cancelled build-and-test run plus a SUCCESS run (https://github.com/CKissinger1988/ClydeVibe/actions/runs/53059993756/job/164302409566) — confirm required-check policy before merge.

## Dependency / merge order (required before merging stacks)

Main-based roots: #251, #258, #260, #261, #267, #280, #344, #345, #346, #347, #348, #349, #350, #351, #352, #353, #354, #366.

Stacked chains (merge root first, then retarget next to `main`, confirm CI, repeat):
- #258 → #268 → #269 → #270 → #273 → #274 → #275 → #276 → #278 → #279 → #282 → #283 → #284 → #285 → #286 → #287 → #288 → #289 → #290 → #293 → #294 → #297 → #299 → #300 → #301 → #302 → #303 → #304 → #305 → #306 → #307 → #308 → #309 → #310 → #311 → #312 → #313 → #314 → #315 → #316 → #317 → #318 → #319 → #320 → #321 → #322 → #323 → #324 → #325 → #326 → #327 → #328 → #329 → #330 → #331 → #335 → #336 → #338 → #339 → #340 → #341 → #342 → #343
- #260 → #271 → #281 → #291 → #332 → #333 → #334
- #261 → #262 → #264 → #265 → #266 → #277 → #292 → #295 → #296 → #298 → #337
- #345 → #360
- #351 → #363
- #352 → #358
- #353 → #355 → #357 → #362 → #365

## Blockers / next safe step

- **PR #366 ready (CI green):** head `35efb410` build-and-test SUCCESS (run 53092875354). Not merged in this pass because the user asked to continue consolidation/record blockers; merge can proceed once confirmed.
- **Blocked (operational/volume):** 103 open PRs require dependency-ordered merges/retargets and per-PR required-check confirmation. No merges were executed in this pass to avoid bypassing required checks or force-pushing; perform merges only after confirming required CI and resolving any conflicts.
- **#332:** cancelled build-and-test run exists alongside a successful run; verify required check before merging.
- Next safe step: once #366 CI is green, merge #366; then merge main-based ready PRs, then process each stack in order (merge/retarget/confirm CI). After each merge batch, refresh open PR list and record merged PRs + final `main` SHA here.

## Work and verification

Continue only unfinished provider work and required roadmap scope. Preserve owner review: quota hints cannot authorize automatic prompt submission or retries. Verify optional provider package provenance and ARM64 compatibility before expanding provisioning. Keep the app Alpha. Prior recorded local evidence is 32 focused tests passed and full JVM suite 532 passed, two skipped, zero failures; those results predate current docs and are not fresh verification. Check CI for the exact commit.

Provider authentication, automatic continuation, and stable signing acceptance are unverified. Do not claim device acceptance. Keep credentials, private screen content, and raw transcripts out of logs and handoffs.

## Handoff procedure

Before editing, check `git status`, worktrees, remote state, and active file claims. At completion record exact branch/commit, PR and CI state, changes, checks, limitations, blockers, and next safe action. Continue only unfinished work.
