#!/bin/sh
# Optional Ubuntu developer tool packs. Expensive stacks are opt-in.
set -e
usage() { echo "agentterm-tools list | install core|web|python|native|go|rust|java|database|mcp|llama|cloud|all | update"; }
pkg() { agentterm-pkg install "$@"; }
install_profile() {
  case "$1" in
    core) pkg git git-lfs openssh-client gh neovim micro tmux fzf fd-find ripgrep jq yq bat tree htop ;;
    web) pkg nodejs; npm install -g --no-audit --no-fund pnpm typescript vite ;;
    python) pkg python3 python3-venv python3-pip; python3 -m venv /opt/agentterm/python; /opt/agentterm/python/bin/pip install --upgrade pip uv ;;
    native) pkg build-essential clang cmake ninja-build make pkg-config gdb ;;
    go) pkg golang-go ;;
    rust) pkg rustc cargo ;;
    java) pkg openjdk-21-jdk gradle ;;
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
  install) [ "$#" -eq 2 ] || { usage; exit 2; }; install_profile "$2" ;;
  update) agentterm-update ;;
  help|-h|--help) usage ;;
  *) usage; exit 2 ;;
esac
