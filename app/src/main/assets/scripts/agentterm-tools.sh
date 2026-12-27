#!/bin/sh
# Optional Alpine developer tool packs. Expensive stacks are opt-in.
set -e
usage() { echo "agentterm-tools list | install core|web|python|native|go|rust|java|database|mcp|llama|all | update"; }
install_profile() {
  case "$1" in
    core) apk add --no-cache git git-lfs openssh-client github-cli neovim micro tmux lazygit fzf fd ripgrep jq yq bat tree htop ;;
    web) apk add --no-cache nodejs npm; npm install -g --no-audit --no-fund pnpm typescript vite ;;
    python) apk add --no-cache python3 py3-pip py3-virtualenv; python3 -m venv /opt/agentterm/python; /opt/agentterm/python/bin/pip install --upgrade pip uv ;;
    native) apk add --no-cache build-base clang cmake ninja make pkgconf gdb ;;
    go) apk add --no-cache go ;;
    rust) apk add --no-cache rust cargo ;;
    java) apk add --no-cache openjdk21-jdk gradle ;;
    database) apk add --no-cache sqlite postgresql-client mariadb-client redis ;;
    mcp) apk add --no-cache python3 py3-pip nodejs npm; python3 -m venv /opt/agentterm/mcp; /opt/agentterm/mcp/bin/pip install --upgrade pip uv mcp; mkdir -p /root/.config/opencode /root/.agents/skills ;;
    llama)
      apk add --no-cache build-base cmake ninja git openblas-dev
      mkdir -p /opt/agentterm/src
      if [ ! -d /opt/agentterm/src/llama.cpp ]; then git clone --depth 1 https://github.com/ggml-org/llama.cpp /opt/agentterm/src/llama.cpp; else git -C /opt/agentterm/src/llama.cpp pull --ff-only; fi
      cmake -S /opt/agentterm/src/llama.cpp -B /opt/agentterm/src/llama.cpp/build -DCMAKE_BUILD_TYPE=Release -DGGML_NATIVE=OFF -DGGML_OPENMP=ON -DLLAMA_BUILD_SERVER=ON -DLLAMA_BUILD_TESTS=OFF
      cmake --build /opt/agentterm/src/llama.cpp/build --config Release -j2
      install -Dm755 /opt/agentterm/src/llama.cpp/build/bin/llama-server /usr/local/bin/llama-server
      install -Dm755 /opt/agentterm/src/llama.cpp/build/bin/llama-cli /usr/local/bin/llama-cli
      ;;
    all) for p in core web python native go rust java database mcp; do install_profile "$p"; done ;;
    *) echo "Unknown profile: $1" >&2; usage; exit 2 ;;
  esac
}
cmd="$1"; [ -n "$cmd" ] || cmd=help
case "$cmd" in
  list)
    echo "Installed developer commands:"
    for tool in git gh lazygit node npm python3 gcc clang cmake go rustc cargo java gradle sqlite uv llama-server; do
      if command -v "$tool" >/dev/null 2>&1; then printf "  [x] %s\\n" "$tool"; else printf "  [ ] %s\\n" "$tool"; fi
    done
    echo "Optional profiles: core web python native go rust java database mcp llama"
    ;;
  install) [ "$#" -eq 2 ] || { usage; exit 2; }; install_profile "$2" ;;
  update) apk update && apk upgrade --available; npm update -g ;;
  help|-h|--help) usage ;;
  *) usage; exit 2 ;;
esac
