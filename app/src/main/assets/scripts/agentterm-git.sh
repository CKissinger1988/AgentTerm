#!/bin/sh
# Safe, reversible Git snapshots for AI-assisted coding sessions.
set -eu

usage() {
  cat <<'EOF'
AgentTerm Git safety helper

  agentterm-git status                 Show branch and working-tree state
  agentterm-git checkpoint [MESSAGE]   Save tracked + untracked changes in a Git stash
  agentterm-git restore                Re-apply the latest checkpoint (keeps the snapshot)
  agentterm-git diff                   Review staged and unstaged changes
  agentterm-git history                List saved checkpoints
  agentterm-git help                   Show this help

A checkpoint is stored in Git's stash and clears those changes from the working tree.
Restore applies the snapshot without deleting it. Resolve any conflicts normally.
EOF
}

require_repo() {
  git rev-parse --show-toplevel >/dev/null 2>&1 || {
    echo "Not inside a Git repository. Run this from your project folder." >&2
    exit 2
  }
}

cmd="${1:-help}"
case "$cmd" in
  status)
    require_repo
    git status --short --branch
    echo
    echo "Latest commit:"
    git log -1 --oneline
    echo
    echo "Saved AgentTerm checkpoints:"
    git stash list --grep='AgentTerm checkpoint' || true
    ;;
  checkpoint)
    require_repo
    shift
    message="$*"
    [ -n "$message" ] || message="Before AI agent changes"
    if [ -z "$(git status --porcelain)" ]; then
      echo "Working tree is already clean; no checkpoint was needed."
      exit 0
    fi
    echo "Saving tracked and untracked project changes as a Git checkpoint..."
    git stash push --include-untracked -m "AgentTerm checkpoint: $message"
    echo
    git stash list -n 5
    echo
    echo "Checkpoint saved. The working tree is now clean for the agent."
    echo "Use 'agentterm-git restore' to re-apply the latest snapshot."
    ;;
  restore)
    require_repo
    checkpoint_ref=$(git stash list --grep='AgentTerm checkpoint' -n 1 | sed 's/:.*//')
    if [ -z "$checkpoint_ref" ]; then
      echo "No AgentTerm checkpoint was found." >&2
      exit 1
    fi
    echo "Latest checkpoint: $checkpoint_ref"
    git stash list --grep='AgentTerm checkpoint' -n 1
    printf "Type RESTORE to apply it without deleting the saved checkpoint: "
    IFS= read -r answer
    [ "$answer" = "RESTORE" ] || { echo "Cancelled."; exit 1; }
    git stash apply --index "$checkpoint_ref"
    echo "Checkpoint applied. The saved snapshot remains in Git stash history."
    ;;
  diff)
    require_repo
    echo "Unstaged changes:"
    git diff --stat
    git diff
    echo
    echo "Staged changes:"
    git diff --cached --stat
    git diff --cached
    ;;
  history)
    require_repo
    git stash list --grep='AgentTerm checkpoint'
    ;;
  help|-h|--help) usage ;;
  *) usage >&2; exit 2 ;;
esac
