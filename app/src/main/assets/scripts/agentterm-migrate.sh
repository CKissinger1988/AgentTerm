#!/bin/sh
# One-time non-destructive upgrade for existing AgentTerm Alpine homes.
set -eu
MARKER=/root/.agentterm/workspace-v1.done
[ -f "$MARKER" ] && exit 0
echo "AgentTerm: upgrading developer workspace; existing projects and home are preserved."
apk update
apk add --no-cache bash bash-completion micro neovim tmux git-lfs github-cli lazygit openssh-client curl wget \
  ripgrep fd fzf jq yq bat tree htop python3 py3-pip py3-virtualenv build-base clang cmake ninja \
  make pkgconf file zip unzip sqlite shellcheck shfmt netcat-openbsd
npm config set update-notifier false
npm install -g --no-audit --no-fund @openai/codex@latest
agentterm-opencode install
mkdir -p /root/.agents/skills /root/.config/opencode
date > "$MARKER"
echo "AgentTerm developer workspace upgrade complete."
