#!/bin/sh
# Optional Ubuntu developer tool packs. Expensive stacks are opt-in.
set -e
usage() { echo "agentterm-tools list | install core|lazygit|web|python|native|go|rust|java|database|mcp|llama|cloud|all | update"; }
pkg() { agentterm-pkg install "$@"; }
install_lazygit() {
  command -v lazygit >/dev/null 2>&1 && return 0
  case "$(uname -m)" in
    aarch64|arm64) arch=arm64 ;;
    x86_64|amd64) arch=x86_64 ;;
    *) echo "No lazygit release for $(uname -m)." >&2; return 1 ;;
  esac
  tmp="$(mktemp -d)"
  curl -fsSL https://github.com/jesseduffield/lazygit/releases/latest/download/checksums.txt -o "$tmp/checksums.txt"
  line="$(grep "  lazygit_.*_linux_${arch}.tar.gz$" "$tmp/checksums.txt" | head -n 1)"
  [ -n "$line" ] || { echo "No lazygit archive for Linux ${arch}." >&2; rm -rf "$tmp"; return 1; }
  expected="${line%% *}"
  archive="${line##* }"
  version="${archive#lazygit_}"
  version="${version%%_*}"
  curl -fsSL "https://github.com/jesseduffield/lazygit/releases/download/v${version}/${archive}" -o "$tmp/$archive"
  printf '%s  %s\n' "$expected" "$tmp/$archive" | sha256sum -c -
  tar -xzf "$tmp/$archive" -C "$tmp" lazygit
  install -m 755 "$tmp/lazygit" /usr/local/bin/lazygit
  rm -rf "$tmp"
}
install_profile() {
  case "$1" in
    core) pkg git git-lfs openssh-client gh micro neovim tmux fzf fd-find ripgrep jq yq bat tree htop; install_lazygit ;;
    web) pkg nodejs; npm install -g --no-audit --no-fund pnpm typescript vite ;;
    python) pkg python3 python3-venv python3-pip; python3 -m venv /opt/agentterm/python; /opt/agentterm/python/bin/pip install --upgrade pip uv ;;
    native) pkg build-essential clang cmake ninja-build make pkg-config gdb ;;
    go) pkg golang-go ;;
    rust) pkg rustc cargo ;;
    java) pkg openjdk-21-jdk gradle maven ;;
    database) pkg sqlite3 postgresql-client mariadb-client redis-tools ;;
    mcp) pkg python3 python3-venv nodejs; python3 -m venv /opt/agentterm/mcp; /opt/agentterm/mcp/bin/pip install --upgrade pip uv mcp; mkdir -p /root/.config/opencode /root/.agents/skills ;;
    llama)
      pkg build-essential cmake ninja-build git libopenblas-dev
      mkdir -p /opt/agentterm/src
      if [ ! -d /opt/agentterm/src/llama.cpp ]; then git clone --depth 1 https://github.com/ggml-org/llama.cpp /opt/agentterm/src/llama.cpp; else git -C /opt/agentterm/src/llama.cpp pull --ff-only; fi
      cmake -S /opt/agentterm/src/llama.cpp -B /opt/agentterm/src/llama.cpp/build -DCMAKE_BUILD_TYPE=Release -DGGML_NATIVE=OFF -DGGML_OPENMP=ON -DLLAMA_BUILD_SERVER=ON -DLLAMA_BUILD_TESTS=OFF
      cmake --build /opt/agentterm/src/llama.cpp/build --config Release -j2
      install -Dm755 /opt/agentterm/src/llama.cpp/build/bin/llama-server /usr/local/bin/llama-server
      install -Dm755 /opt/agentterm/src/llama.cpp/build/bin/llama-cli /usr/local/bin/llama-cli
      ;;
    cloud) pkg rclone ;;
    all) for p in core web python native go rust java database mcp cloud; do install_profile "$p"; done ;;
    *) echo "Unknown profile: $1" >&2; usage; exit 2 ;;
  esac
}
cmd="${1:-help}"
case "$cmd" in
  list)
    echo "Installed developer commands:"
    for tool in git gh lazygit node npm python3 gcc clang cmake go rustc cargo java gradle sqlite3 uv rclone llama-server; do
      if command -v "$tool" >/dev/null 2>&1; then printf "  [x] %s\\n" "$tool"; else printf "  [ ] %s\\n" "$tool"; fi
    done
    echo "Optional profiles: core web python native go rust java database mcp llama cloud"
    ;;
  install) [ "$#" -eq 2 ] || { usage; exit 2; }; if [ "$2" = lazygit ]; then install_lazygit; else install_profile "$2"; fi ;;
  update) agentterm-update ;;
  help|-h|--help) usage ;;
  *) usage; exit 2 ;;
esac
