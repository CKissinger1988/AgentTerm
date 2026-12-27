#!/bin/sh
# One-time non-destructive Ubuntu developer workspace upgrade.
set -eu
MARKER=/root/.agentterm/workspace-v3.done
[ -f "$MARKER" ] && exit 0
echo "ClydeVibe: upgrading developer workspace; projects and user configuration are preserved."
export DEBIAN_FRONTEND=noninteractive
agentterm-pkg install bash bash-completion micro neovim tmux git-lfs gh openssh-client curl wget \
  ripgrep fd-find fzf jq yq bat tree htop python3 python3-pip python3-venv python3-dev build-essential clang cmake ninja-build \
  make pkg-config file zip unzip sqlite3 shellcheck shfmt netcat-openbsd
agentterm-tools install lazygit
npm config set update-notifier false
npm uninstall -g opencode-ai @opencode/cli 2>/dev/null || true
npm install -g --no-audit --no-fund @openai/codex@latest
curl -fsSL https://opencode.ai/v2/install | bash -s -- --no-modify-path
opencode --version | grep -Eq '(^|[[:space:]])v?2\.' || { echo "OpenCode 2 verification failed; migration will retry next launch." >&2; exit 1; }
mkdir -p /root/.agents/skills /root/.config/opencode
date > "$MARKER"
echo "ClydeVibe developer workspace upgrade complete."
