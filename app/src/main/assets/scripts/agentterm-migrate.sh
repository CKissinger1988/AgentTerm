#!/bin/sh
# One-time, retryable upgrades for existing AgentTerm Alpine homes.
# Existing projects, credentials and user configuration are never removed.
set -eu

WORKSPACE_MARKER=/root/.agentterm/workspace-v1.done
CLOUD_MARKER=/root/.agentterm/cloud-storage-v1.done

if [ ! -f "$WORKSPACE_MARKER" ]; then
  echo "AgentTerm: upgrading developer workspace; existing projects and home are preserved."
  apk update
  apk add --no-cache bash bash-completion micro neovim tmux git-lfs github-cli lazygit openssh-client curl wget \
    ripgrep fd fzf jq yq bat tree htop python3 py3-pip py3-virtualenv build-base clang cmake ninja \
    make pkgconf file zip unzip sqlite shellcheck shfmt netcat-openbsd
  npm config set update-notifier false
  npm uninstall -g opencode-ai 2>/dev/null || true
  npm install -g --no-audit --no-fund @openai/codex@latest @opencode/cli@^2.0.0
  if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
  fi
  opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed; migration will retry next launch." >&2; exit 1; }
  mkdir -p /root/.agents/skills /root/.config/opencode
  date > "$WORKSPACE_MARKER"
  echo "AgentTerm developer workspace upgrade complete."
fi

if [ ! -f "$CLOUD_MARKER" ]; then
  echo "AgentTerm: installing cloud storage support; your projects and credentials are preserved."
  apk update
  apk add --no-cache rclone
  rclone version
  date > "$CLOUD_MARKER"
  echo "AgentTerm cloud storage is ready. Run 'agentterm-cloud connect' to add a provider."
fi
