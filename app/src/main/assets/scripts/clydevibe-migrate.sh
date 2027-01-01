#!/bin/sh
# One-time non-destructive Ubuntu developer workspace upgrade.
set -eu
MARKER=/root/.clydevibe/workspace-v5.done
[ -f "$MARKER" ] && exit 0
echo "ClydeVibe: upgrading developer workspace; projects and user configuration are preserved."
export DEBIAN_FRONTEND=noninteractive
if [ ! -f /root/.clydevibe/workspace-v4.done ]; then
  clydevibe-pkg install bash bash-completion micro neovim tmux git-lfs gh openssh-client curl wget \
    ripgrep fd-find fzf jq yq bat tree htop python3 python3-pip python3-venv python3-dev build-essential clang cmake ninja-build \
    make pkg-config file zip unzip sqlite3 shellcheck shfmt netcat-openbsd
  clydevibe-tools install lazygit
  npm config set update-notifier false
  npm uninstall -g opencode-ai @opencode/cli 2>/dev/null || true
  npm install -g --no-audit --no-fund @openai/codex@latest
  npm install -g --no-audit --no-fund @anthropic-ai/claude-code@latest
  command -v claude >/dev/null 2>&1 || { echo "Claude Code verification failed; migration will retry next launch." >&2; exit 1; }
  clydevibe-opencode install || { echo "OpenCode 2 verification failed; migration will retry next launch." >&2; exit 1; }
  mkdir -p /root/.agents/skills /root/.config/opencode
  date > /root/.clydevibe/workspace-v4.done
fi
npm config set update-notifier false
npm install -g --no-audit --no-fund @xai-official/grok@latest
npm install -g --no-audit --no-fund freebuff@latest
command -v grok >/dev/null 2>&1 || { echo "Grok verification failed; migration will retry next launch." >&2; exit 1; }
grok --version >/dev/null 2>&1 || { echo "Grok verification failed; migration will retry next launch." >&2; exit 1; }
command -v freebuff >/dev/null 2>&1 || { echo "Freebuff verification failed; migration will retry next launch." >&2; exit 1; }
freebuff --version >/dev/null 2>&1 || { echo "Freebuff verification failed; migration will retry next launch." >&2; exit 1; }
date > "$MARKER"
echo "ClydeVibe developer workspace upgrade complete."
