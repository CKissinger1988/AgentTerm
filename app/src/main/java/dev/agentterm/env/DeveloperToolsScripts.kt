package dev.agentterm.env

/** Optional developer tooling and local/remote inference helpers for Alpine/PRoot. */
internal object DeveloperToolsScripts {
    val tools = """
#!/bin/sh
set -eu
usage() { echo "agentterm-tools list | install core|web|python|native|go|rust|java|database|mcp|llama|all | update"; }
install_profile() {
  case "${'1" in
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
case "\${1:-help}" in
  list) printf '%s\n' 'core web python native go rust java database mcp llama' ;;
  install) [ "$#" -eq 2 ] || { usage; exit 2; }; install_profile "$2" ;;
  update) apk update && apk upgrade --available; npm update -g ;;
  help|-h|--help) usage ;;
  *) usage; exit 2 ;;
esac
}1" in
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
    all) for p in core web python native go rust java database mcp; do install_profile "${'p"; done ;;
    *) echo "Unknown profile: $1" >&2; usage; exit 2 ;;
  esac
}
case "\${1:-help}" in
  list) printf '%s\n' 'core web python native go rust java database mcp llama' ;;
  install) [ "$#" -eq 2 ] || { usage; exit 2; }; install_profile "$2" ;;
  update) apk update && apk upgrade --available; npm update -g ;;
  help|-h|--help) usage ;;
  *) usage; exit 2 ;;
esac
}p"; done ;;
    *) echo "Unknown profile: ${'1" >&2; usage; exit 2 ;;
  esac
}
case "\${1:-help}" in
  list) printf '%s\n' 'core web python native go rust java database mcp llama' ;;
  install) [ "$#" -eq 2 ] || { usage; exit 2; }; install_profile "$2" ;;
  update) apk update && apk upgrade --available; npm update -g ;;
  help|-h|--help) usage ;;
  *) usage; exit 2 ;;
esac
}1" >&2; usage; exit 2 ;;
  esac
}
case "\${'{1:-help}" in
  list) printf '%s\n' 'core web python native go rust java database mcp llama' ;;
  install) [ "$#" -eq 2 ] || { usage; exit 2; }; install_profile "$2" ;;
  update) apk update && apk upgrade --available; npm update -g ;;
  help|-h|--help) usage ;;
  *) usage; exit 2 ;;
esac
}{1:-help}" in
  list) printf '%s\n' 'core web python native go rust java database mcp llama' ;;
  install) [ "${'#" -eq 2 ] || { usage; exit 2; }; install_profile "$2" ;;
  update) apk update && apk upgrade --available; npm update -g ;;
  help|-h|--help) usage ;;
  *) usage; exit 2 ;;
esac
}#" -eq 2 ] || { usage; exit 2; }; install_profile "${'2" ;;
  update) apk update && apk upgrade --available; npm update -g ;;
  help|-h|--help) usage ;;
  *) usage; exit 2 ;;
esac
}2" ;;
  update) apk update && apk upgrade --available; npm update -g ;;
  help|-h|--help) usage ;;
  *) usage; exit 2 ;;
esac
""".trimIndent()

    val llm = """
#!/bin/sh
set -eu
case "\${'{1:-help}" in
  status)
    echo "OpenAI-compatible endpoint: \${AGENTTERM_LLM_BASE_URL:-not configured}"
    command -v llama-server >/dev/null 2>&1 && echo "llama.cpp server: installed" || echo "llama.cpp server: not installed"
    if [ -n "\${AGENTTERM_LLM_BASE_URL:-}" ]; then curl -fsS "\${AGENTTERM_LLM_BASE_URL%/}/models" -H "Authorization: Bearer \${AGENTTERM_LLM_API_KEY:-lm-studio}" || true; fi
    ;;
  connect)
    [ "$#" -ge 2 ] || { echo "Usage: agentterm-llm connect http://HOST:1234/v1 [API_KEY]"; exit 2; }
    case "$2" in http://*|https://*) ;; *) echo "Endpoint must use http(s)"; exit 2;; esac
    mkdir -p /root/.agentterm; umask 077
    printf "export AGENTTERM_LLM_BASE_URL='%s'\n" "$2" > /root/.agentterm/llm.env
    [ -z "\${3:-}" ] || printf "export AGENTTERM_LLM_API_KEY='%s'\n" "$3" >> /root/.agentterm/llm.env
    echo "Saved endpoint settings in /root/.agentterm/llm.env; load with: . /root/.agentterm/llm.env"
    echo "Configure OpenCode/Codex with this OpenAI-compatible base URL and API key."
    ;;
  serve)
    command -v llama-server >/dev/null 2>&1 || { echo "Run: agentterm-tools install llama"; exit 127; }
    [ "$#" -ge 2 ] || { echo "Usage: agentterm-llm serve MODEL.gguf [PORT]"; exit 2; }
    [ -r "$2" ] || { echo "Model file is not readable: $2"; exit 1; }
    echo "Starting CPU inference on 127.0.0.1:\${3:-8080}; model size/context must fit available RAM."
    exec llama-server -m "$2" --host 127.0.0.1 --port "\${3:-8080}" -c 2048
    ;;
  help|-h|--help)
    echo "agentterm-llm status"
    echo "agentterm-llm connect http://HOST:1234/v1 [API_KEY]  # LM Studio or compatible server"
    echo "agentterm-llm serve MODEL.gguf [PORT]                # local llama.cpp CPU inference"
    echo "LM Studio runs on a desktop; enable its LAN server and use that computer's network IP."
    echo "Never expose unauthenticated inference endpoints to the public internet."
    ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}{1:-help}" in
  status)
    echo "OpenAI-compatible endpoint: \${'{AGENTTERM_LLM_BASE_URL:-not configured}"
    command -v llama-server >/dev/null 2>&1 && echo "llama.cpp server: installed" || echo "llama.cpp server: not installed"
    if [ -n "\${AGENTTERM_LLM_BASE_URL:-}" ]; then curl -fsS "\${AGENTTERM_LLM_BASE_URL%/}/models" -H "Authorization: Bearer \${AGENTTERM_LLM_API_KEY:-lm-studio}" || true; fi
    ;;
  connect)
    [ "$#" -ge 2 ] || { echo "Usage: agentterm-llm connect http://HOST:1234/v1 [API_KEY]"; exit 2; }
    case "$2" in http://*|https://*) ;; *) echo "Endpoint must use http(s)"; exit 2;; esac
    mkdir -p /root/.agentterm; umask 077
    printf "export AGENTTERM_LLM_BASE_URL='%s'\n" "$2" > /root/.agentterm/llm.env
    [ -z "\${3:-}" ] || printf "export AGENTTERM_LLM_API_KEY='%s'\n" "$3" >> /root/.agentterm/llm.env
    echo "Saved endpoint settings in /root/.agentterm/llm.env; load with: . /root/.agentterm/llm.env"
    echo "Configure OpenCode/Codex with this OpenAI-compatible base URL and API key."
    ;;
  serve)
    command -v llama-server >/dev/null 2>&1 || { echo "Run: agentterm-tools install llama"; exit 127; }
    [ "$#" -ge 2 ] || { echo "Usage: agentterm-llm serve MODEL.gguf [PORT]"; exit 2; }
    [ -r "$2" ] || { echo "Model file is not readable: $2"; exit 1; }
    echo "Starting CPU inference on 127.0.0.1:\${3:-8080}; model size/context must fit available RAM."
    exec llama-server -m "$2" --host 127.0.0.1 --port "\${3:-8080}" -c 2048
    ;;
  help|-h|--help)
    echo "agentterm-llm status"
    echo "agentterm-llm connect http://HOST:1234/v1 [API_KEY]  # LM Studio or compatible server"
    echo "agentterm-llm serve MODEL.gguf [PORT]                # local llama.cpp CPU inference"
    echo "LM Studio runs on a desktop; enable its LAN server and use that computer's network IP."
    echo "Never expose unauthenticated inference endpoints to the public internet."
    ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}{AGENTTERM_LLM_BASE_URL:-not configured}"
    command -v llama-server >/dev/null 2>&1 && echo "llama.cpp server: installed" || echo "llama.cpp server: not installed"
    if [ -n "\${'{AGENTTERM_LLM_BASE_URL:-}" ]; then curl -fsS "\${AGENTTERM_LLM_BASE_URL%/}/models" -H "Authorization: Bearer \${AGENTTERM_LLM_API_KEY:-lm-studio}" || true; fi
    ;;
  connect)
    [ "$#" -ge 2 ] || { echo "Usage: agentterm-llm connect http://HOST:1234/v1 [API_KEY]"; exit 2; }
    case "$2" in http://*|https://*) ;; *) echo "Endpoint must use http(s)"; exit 2;; esac
    mkdir -p /root/.agentterm; umask 077
    printf "export AGENTTERM_LLM_BASE_URL='%s'\n" "$2" > /root/.agentterm/llm.env
    [ -z "\${3:-}" ] || printf "export AGENTTERM_LLM_API_KEY='%s'\n" "$3" >> /root/.agentterm/llm.env
    echo "Saved endpoint settings in /root/.agentterm/llm.env; load with: . /root/.agentterm/llm.env"
    echo "Configure OpenCode/Codex with this OpenAI-compatible base URL and API key."
    ;;
  serve)
    command -v llama-server >/dev/null 2>&1 || { echo "Run: agentterm-tools install llama"; exit 127; }
    [ "$#" -ge 2 ] || { echo "Usage: agentterm-llm serve MODEL.gguf [PORT]"; exit 2; }
    [ -r "$2" ] || { echo "Model file is not readable: $2"; exit 1; }
    echo "Starting CPU inference on 127.0.0.1:\${3:-8080}; model size/context must fit available RAM."
    exec llama-server -m "$2" --host 127.0.0.1 --port "\${3:-8080}" -c 2048
    ;;
  help|-h|--help)
    echo "agentterm-llm status"
    echo "agentterm-llm connect http://HOST:1234/v1 [API_KEY]  # LM Studio or compatible server"
    echo "agentterm-llm serve MODEL.gguf [PORT]                # local llama.cpp CPU inference"
    echo "LM Studio runs on a desktop; enable its LAN server and use that computer's network IP."
    echo "Never expose unauthenticated inference endpoints to the public internet."
    ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}{AGENTTERM_LLM_BASE_URL:-}" ]; then curl -fsS "\${'{AGENTTERM_LLM_BASE_URL%/}/models" -H "Authorization: Bearer \${AGENTTERM_LLM_API_KEY:-lm-studio}" || true; fi
    ;;
  connect)
    [ "$#" -ge 2 ] || { echo "Usage: agentterm-llm connect http://HOST:1234/v1 [API_KEY]"; exit 2; }
    case "$2" in http://*|https://*) ;; *) echo "Endpoint must use http(s)"; exit 2;; esac
    mkdir -p /root/.agentterm; umask 077
    printf "export AGENTTERM_LLM_BASE_URL='%s'\n" "$2" > /root/.agentterm/llm.env
    [ -z "\${3:-}" ] || printf "export AGENTTERM_LLM_API_KEY='%s'\n" "$3" >> /root/.agentterm/llm.env
    echo "Saved endpoint settings in /root/.agentterm/llm.env; load with: . /root/.agentterm/llm.env"
    echo "Configure OpenCode/Codex with this OpenAI-compatible base URL and API key."
    ;;
  serve)
    command -v llama-server >/dev/null 2>&1 || { echo "Run: agentterm-tools install llama"; exit 127; }
    [ "$#" -ge 2 ] || { echo "Usage: agentterm-llm serve MODEL.gguf [PORT]"; exit 2; }
    [ -r "$2" ] || { echo "Model file is not readable: $2"; exit 1; }
    echo "Starting CPU inference on 127.0.0.1:\${3:-8080}; model size/context must fit available RAM."
    exec llama-server -m "$2" --host 127.0.0.1 --port "\${3:-8080}" -c 2048
    ;;
  help|-h|--help)
    echo "agentterm-llm status"
    echo "agentterm-llm connect http://HOST:1234/v1 [API_KEY]  # LM Studio or compatible server"
    echo "agentterm-llm serve MODEL.gguf [PORT]                # local llama.cpp CPU inference"
    echo "LM Studio runs on a desktop; enable its LAN server and use that computer's network IP."
    echo "Never expose unauthenticated inference endpoints to the public internet."
    ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}{AGENTTERM_LLM_BASE_URL%/}/models" -H "Authorization: Bearer \${'{AGENTTERM_LLM_API_KEY:-lm-studio}" || true; fi
    ;;
  connect)
    [ "$#" -ge 2 ] || { echo "Usage: agentterm-llm connect http://HOST:1234/v1 [API_KEY]"; exit 2; }
    case "$2" in http://*|https://*) ;; *) echo "Endpoint must use http(s)"; exit 2;; esac
    mkdir -p /root/.agentterm; umask 077
    printf "export AGENTTERM_LLM_BASE_URL='%s'\n" "$2" > /root/.agentterm/llm.env
    [ -z "\${3:-}" ] || printf "export AGENTTERM_LLM_API_KEY='%s'\n" "$3" >> /root/.agentterm/llm.env
    echo "Saved endpoint settings in /root/.agentterm/llm.env; load with: . /root/.agentterm/llm.env"
    echo "Configure OpenCode/Codex with this OpenAI-compatible base URL and API key."
    ;;
  serve)
    command -v llama-server >/dev/null 2>&1 || { echo "Run: agentterm-tools install llama"; exit 127; }
    [ "$#" -ge 2 ] || { echo "Usage: agentterm-llm serve MODEL.gguf [PORT]"; exit 2; }
    [ -r "$2" ] || { echo "Model file is not readable: $2"; exit 1; }
    echo "Starting CPU inference on 127.0.0.1:\${3:-8080}; model size/context must fit available RAM."
    exec llama-server -m "$2" --host 127.0.0.1 --port "\${3:-8080}" -c 2048
    ;;
  help|-h|--help)
    echo "agentterm-llm status"
    echo "agentterm-llm connect http://HOST:1234/v1 [API_KEY]  # LM Studio or compatible server"
    echo "agentterm-llm serve MODEL.gguf [PORT]                # local llama.cpp CPU inference"
    echo "LM Studio runs on a desktop; enable its LAN server and use that computer's network IP."
    echo "Never expose unauthenticated inference endpoints to the public internet."
    ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}{AGENTTERM_LLM_API_KEY:-lm-studio}" || true; fi
    ;;
  connect)
    [ "${'#" -ge 2 ] || { echo "Usage: agentterm-llm connect http://HOST:1234/v1 [API_KEY]"; exit 2; }
    case "$2" in http://*|https://*) ;; *) echo "Endpoint must use http(s)"; exit 2;; esac
    mkdir -p /root/.agentterm; umask 077
    printf "export AGENTTERM_LLM_BASE_URL='%s'\n" "$2" > /root/.agentterm/llm.env
    [ -z "\${3:-}" ] || printf "export AGENTTERM_LLM_API_KEY='%s'\n" "$3" >> /root/.agentterm/llm.env
    echo "Saved endpoint settings in /root/.agentterm/llm.env; load with: . /root/.agentterm/llm.env"
    echo "Configure OpenCode/Codex with this OpenAI-compatible base URL and API key."
    ;;
  serve)
    command -v llama-server >/dev/null 2>&1 || { echo "Run: agentterm-tools install llama"; exit 127; }
    [ "$#" -ge 2 ] || { echo "Usage: agentterm-llm serve MODEL.gguf [PORT]"; exit 2; }
    [ -r "$2" ] || { echo "Model file is not readable: $2"; exit 1; }
    echo "Starting CPU inference on 127.0.0.1:\${3:-8080}; model size/context must fit available RAM."
    exec llama-server -m "$2" --host 127.0.0.1 --port "\${3:-8080}" -c 2048
    ;;
  help|-h|--help)
    echo "agentterm-llm status"
    echo "agentterm-llm connect http://HOST:1234/v1 [API_KEY]  # LM Studio or compatible server"
    echo "agentterm-llm serve MODEL.gguf [PORT]                # local llama.cpp CPU inference"
    echo "LM Studio runs on a desktop; enable its LAN server and use that computer's network IP."
    echo "Never expose unauthenticated inference endpoints to the public internet."
    ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}#" -ge 2 ] || { echo "Usage: agentterm-llm connect http://HOST:1234/v1 [API_KEY]"; exit 2; }
    case "${'2" in http://*|https://*) ;; *) echo "Endpoint must use http(s)"; exit 2;; esac
    mkdir -p /root/.agentterm; umask 077
    printf "export AGENTTERM_LLM_BASE_URL='%s'\n" "$2" > /root/.agentterm/llm.env
    [ -z "\${3:-}" ] || printf "export AGENTTERM_LLM_API_KEY='%s'\n" "$3" >> /root/.agentterm/llm.env
    echo "Saved endpoint settings in /root/.agentterm/llm.env; load with: . /root/.agentterm/llm.env"
    echo "Configure OpenCode/Codex with this OpenAI-compatible base URL and API key."
    ;;
  serve)
    command -v llama-server >/dev/null 2>&1 || { echo "Run: agentterm-tools install llama"; exit 127; }
    [ "$#" -ge 2 ] || { echo "Usage: agentterm-llm serve MODEL.gguf [PORT]"; exit 2; }
    [ -r "$2" ] || { echo "Model file is not readable: $2"; exit 1; }
    echo "Starting CPU inference on 127.0.0.1:\${3:-8080}; model size/context must fit available RAM."
    exec llama-server -m "$2" --host 127.0.0.1 --port "\${3:-8080}" -c 2048
    ;;
  help|-h|--help)
    echo "agentterm-llm status"
    echo "agentterm-llm connect http://HOST:1234/v1 [API_KEY]  # LM Studio or compatible server"
    echo "agentterm-llm serve MODEL.gguf [PORT]                # local llama.cpp CPU inference"
    echo "LM Studio runs on a desktop; enable its LAN server and use that computer's network IP."
    echo "Never expose unauthenticated inference endpoints to the public internet."
    ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}2" in http://*|https://*) ;; *) echo "Endpoint must use http(s)"; exit 2;; esac
    mkdir -p /root/.agentterm; umask 077
    printf "export AGENTTERM_LLM_BASE_URL='%s'\n" "${'2" > /root/.agentterm/llm.env
    [ -z "\${3:-}" ] || printf "export AGENTTERM_LLM_API_KEY='%s'\n" "$3" >> /root/.agentterm/llm.env
    echo "Saved endpoint settings in /root/.agentterm/llm.env; load with: . /root/.agentterm/llm.env"
    echo "Configure OpenCode/Codex with this OpenAI-compatible base URL and API key."
    ;;
  serve)
    command -v llama-server >/dev/null 2>&1 || { echo "Run: agentterm-tools install llama"; exit 127; }
    [ "$#" -ge 2 ] || { echo "Usage: agentterm-llm serve MODEL.gguf [PORT]"; exit 2; }
    [ -r "$2" ] || { echo "Model file is not readable: $2"; exit 1; }
    echo "Starting CPU inference on 127.0.0.1:\${3:-8080}; model size/context must fit available RAM."
    exec llama-server -m "$2" --host 127.0.0.1 --port "\${3:-8080}" -c 2048
    ;;
  help|-h|--help)
    echo "agentterm-llm status"
    echo "agentterm-llm connect http://HOST:1234/v1 [API_KEY]  # LM Studio or compatible server"
    echo "agentterm-llm serve MODEL.gguf [PORT]                # local llama.cpp CPU inference"
    echo "LM Studio runs on a desktop; enable its LAN server and use that computer's network IP."
    echo "Never expose unauthenticated inference endpoints to the public internet."
    ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}2" > /root/.agentterm/llm.env
    [ -z "\${'{3:-}" ] || printf "export AGENTTERM_LLM_API_KEY='%s'\n" "$3" >> /root/.agentterm/llm.env
    echo "Saved endpoint settings in /root/.agentterm/llm.env; load with: . /root/.agentterm/llm.env"
    echo "Configure OpenCode/Codex with this OpenAI-compatible base URL and API key."
    ;;
  serve)
    command -v llama-server >/dev/null 2>&1 || { echo "Run: agentterm-tools install llama"; exit 127; }
    [ "$#" -ge 2 ] || { echo "Usage: agentterm-llm serve MODEL.gguf [PORT]"; exit 2; }
    [ -r "$2" ] || { echo "Model file is not readable: $2"; exit 1; }
    echo "Starting CPU inference on 127.0.0.1:\${3:-8080}; model size/context must fit available RAM."
    exec llama-server -m "$2" --host 127.0.0.1 --port "\${3:-8080}" -c 2048
    ;;
  help|-h|--help)
    echo "agentterm-llm status"
    echo "agentterm-llm connect http://HOST:1234/v1 [API_KEY]  # LM Studio or compatible server"
    echo "agentterm-llm serve MODEL.gguf [PORT]                # local llama.cpp CPU inference"
    echo "LM Studio runs on a desktop; enable its LAN server and use that computer's network IP."
    echo "Never expose unauthenticated inference endpoints to the public internet."
    ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}{3:-}" ] || printf "export AGENTTERM_LLM_API_KEY='%s'\n" "${'3" >> /root/.agentterm/llm.env
    echo "Saved endpoint settings in /root/.agentterm/llm.env; load with: . /root/.agentterm/llm.env"
    echo "Configure OpenCode/Codex with this OpenAI-compatible base URL and API key."
    ;;
  serve)
    command -v llama-server >/dev/null 2>&1 || { echo "Run: agentterm-tools install llama"; exit 127; }
    [ "$#" -ge 2 ] || { echo "Usage: agentterm-llm serve MODEL.gguf [PORT]"; exit 2; }
    [ -r "$2" ] || { echo "Model file is not readable: $2"; exit 1; }
    echo "Starting CPU inference on 127.0.0.1:\${3:-8080}; model size/context must fit available RAM."
    exec llama-server -m "$2" --host 127.0.0.1 --port "\${3:-8080}" -c 2048
    ;;
  help|-h|--help)
    echo "agentterm-llm status"
    echo "agentterm-llm connect http://HOST:1234/v1 [API_KEY]  # LM Studio or compatible server"
    echo "agentterm-llm serve MODEL.gguf [PORT]                # local llama.cpp CPU inference"
    echo "LM Studio runs on a desktop; enable its LAN server and use that computer's network IP."
    echo "Never expose unauthenticated inference endpoints to the public internet."
    ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}3" >> /root/.agentterm/llm.env
    echo "Saved endpoint settings in /root/.agentterm/llm.env; load with: . /root/.agentterm/llm.env"
    echo "Configure OpenCode/Codex with this OpenAI-compatible base URL and API key."
    ;;
  serve)
    command -v llama-server >/dev/null 2>&1 || { echo "Run: agentterm-tools install llama"; exit 127; }
    [ "${'#" -ge 2 ] || { echo "Usage: agentterm-llm serve MODEL.gguf [PORT]"; exit 2; }
    [ -r "$2" ] || { echo "Model file is not readable: $2"; exit 1; }
    echo "Starting CPU inference on 127.0.0.1:\${3:-8080}; model size/context must fit available RAM."
    exec llama-server -m "$2" --host 127.0.0.1 --port "\${3:-8080}" -c 2048
    ;;
  help|-h|--help)
    echo "agentterm-llm status"
    echo "agentterm-llm connect http://HOST:1234/v1 [API_KEY]  # LM Studio or compatible server"
    echo "agentterm-llm serve MODEL.gguf [PORT]                # local llama.cpp CPU inference"
    echo "LM Studio runs on a desktop; enable its LAN server and use that computer's network IP."
    echo "Never expose unauthenticated inference endpoints to the public internet."
    ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}#" -ge 2 ] || { echo "Usage: agentterm-llm serve MODEL.gguf [PORT]"; exit 2; }
    [ -r "${'2" ] || { echo "Model file is not readable: $2"; exit 1; }
    echo "Starting CPU inference on 127.0.0.1:\${3:-8080}; model size/context must fit available RAM."
    exec llama-server -m "$2" --host 127.0.0.1 --port "\${3:-8080}" -c 2048
    ;;
  help|-h|--help)
    echo "agentterm-llm status"
    echo "agentterm-llm connect http://HOST:1234/v1 [API_KEY]  # LM Studio or compatible server"
    echo "agentterm-llm serve MODEL.gguf [PORT]                # local llama.cpp CPU inference"
    echo "LM Studio runs on a desktop; enable its LAN server and use that computer's network IP."
    echo "Never expose unauthenticated inference endpoints to the public internet."
    ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}2" ] || { echo "Model file is not readable: ${'2"; exit 1; }
    echo "Starting CPU inference on 127.0.0.1:\${3:-8080}; model size/context must fit available RAM."
    exec llama-server -m "$2" --host 127.0.0.1 --port "\${3:-8080}" -c 2048
    ;;
  help|-h|--help)
    echo "agentterm-llm status"
    echo "agentterm-llm connect http://HOST:1234/v1 [API_KEY]  # LM Studio or compatible server"
    echo "agentterm-llm serve MODEL.gguf [PORT]                # local llama.cpp CPU inference"
    echo "LM Studio runs on a desktop; enable its LAN server and use that computer's network IP."
    echo "Never expose unauthenticated inference endpoints to the public internet."
    ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}2"; exit 1; }
    echo "Starting CPU inference on 127.0.0.1:\${'{3:-8080}; model size/context must fit available RAM."
    exec llama-server -m "$2" --host 127.0.0.1 --port "\${3:-8080}" -c 2048
    ;;
  help|-h|--help)
    echo "agentterm-llm status"
    echo "agentterm-llm connect http://HOST:1234/v1 [API_KEY]  # LM Studio or compatible server"
    echo "agentterm-llm serve MODEL.gguf [PORT]                # local llama.cpp CPU inference"
    echo "LM Studio runs on a desktop; enable its LAN server and use that computer's network IP."
    echo "Never expose unauthenticated inference endpoints to the public internet."
    ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}{3:-8080}; model size/context must fit available RAM."
    exec llama-server -m "${'2" --host 127.0.0.1 --port "\${3:-8080}" -c 2048
    ;;
  help|-h|--help)
    echo "agentterm-llm status"
    echo "agentterm-llm connect http://HOST:1234/v1 [API_KEY]  # LM Studio or compatible server"
    echo "agentterm-llm serve MODEL.gguf [PORT]                # local llama.cpp CPU inference"
    echo "LM Studio runs on a desktop; enable its LAN server and use that computer's network IP."
    echo "Never expose unauthenticated inference endpoints to the public internet."
    ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}2" --host 127.0.0.1 --port "\${'{3:-8080}" -c 2048
    ;;
  help|-h|--help)
    echo "agentterm-llm status"
    echo "agentterm-llm connect http://HOST:1234/v1 [API_KEY]  # LM Studio or compatible server"
    echo "agentterm-llm serve MODEL.gguf [PORT]                # local llama.cpp CPU inference"
    echo "LM Studio runs on a desktop; enable its LAN server and use that computer's network IP."
    echo "Never expose unauthenticated inference endpoints to the public internet."
    ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}{3:-8080}" -c 2048
    ;;
  help|-h|--help)
    echo "agentterm-llm status"
    echo "agentterm-llm connect http://HOST:1234/v1 [API_KEY]  # LM Studio or compatible server"
    echo "agentterm-llm serve MODEL.gguf [PORT]                # local llama.cpp CPU inference"
    echo "LM Studio runs on a desktop; enable its LAN server and use that computer's network IP."
    echo "Never expose unauthenticated inference endpoints to the public internet."
    ;;
  *) echo "Unknown command"; exit 2 ;;
esac
""".trimIndent()

    val mcp = """
#!/bin/sh
set -eu
case "\${'{1:-help}" in
  init)
    mkdir -p .opencode /root/.config/opencode /root/.agents/skills
    if [ ! -f .opencode/README-MCP.md ]; then
      cat > .opencode/README-MCP.md <<'HELP'
AgentTerm MCP notes:
- OpenCode: add MCP servers to opencode.json under the mcp object.
- Codex: use codex mcp add NAME -- COMMAND ARG... or [mcp_servers.NAME] in ~/.codex/config.toml.
- Node servers can run with npx; Python servers can run with /opt/agentterm/mcp/bin/uvx.
- Store credentials in environment variables; never commit tokens.
- Review server code and permissions before enabling tools.
HELP
    fi
    echo "Created .opencode/README-MCP.md. Use agentterm-mcp list to inspect servers."
    ;;
  list)
    codex mcp list 2>/dev/null || true
    echo "OpenCode MCP servers are configured in opencode.json (project or user config)."
    ;;
  help|-h|--help) echo "Usage: agentterm-mcp init|list" ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}{1:-help}" in
  init)
    mkdir -p .opencode /root/.config/opencode /root/.agents/skills
    if [ ! -f .opencode/README-MCP.md ]; then
      cat > .opencode/README-MCP.md <<'HELP'
AgentTerm MCP notes:
- OpenCode: add MCP servers to opencode.json under the mcp object.
- Codex: use codex mcp add NAME -- COMMAND ARG... or [mcp_servers.NAME] in ~/.codex/config.toml.
- Node servers can run with npx; Python servers can run with /opt/agentterm/mcp/bin/uvx.
- Store credentials in environment variables; never commit tokens.
- Review server code and permissions before enabling tools.
HELP
    fi
    echo "Created .opencode/README-MCP.md. Use agentterm-mcp list to inspect servers."
    ;;
  list)
    codex mcp list 2>/dev/null || true
    echo "OpenCode MCP servers are configured in opencode.json (project or user config)."
    ;;
  help|-h|--help) echo "Usage: agentterm-mcp init|list" ;;
  *) echo "Unknown command"; exit 2 ;;
esac
""".trimIndent()

    val migrate = """
#!/bin/sh
# One-time, non-destructive upgrade for existing AgentTerm Alpine homes.
set -eu
MARKER=/root/.agentterm/workspace-v1.done
[ -f "${'MARKER" ] && exit 0
echo "AgentTerm: upgrading your developer workspace (existing projects and home are preserved)."
apk update
apk add --no-cache bash bash-completion micro neovim tmux git-lfs openssh-client curl wget \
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
date > "$MARKER"
echo "AgentTerm developer workspace upgrade complete."
}MARKER" ] && exit 0
echo "AgentTerm: upgrading your developer workspace (existing projects and home are preserved)."
apk update
apk add --no-cache bash bash-completion micro neovim tmux git-lfs openssh-client curl wget \
  ripgrep fd fzf jq yq bat tree htop python3 py3-pip py3-virtualenv build-base clang cmake ninja \
  make pkgconf file zip unzip sqlite shellcheck shfmt netcat-openbsd
npm config set update-notifier false
npm uninstall -g opencode-ai 2>/dev/null || true
npm install -g --no-audit --no-fund @openai/codex@latest @opencode/cli@^2.0.0
if [ -f "${'(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
  node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed; migration will retry next launch." >&2; exit 1; }
mkdir -p /root/.agents/skills /root/.config/opencode
date > "$MARKER"
echo "AgentTerm developer workspace upgrade complete."
}(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
  node "${'(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed; migration will retry next launch." >&2; exit 1; }
mkdir -p /root/.agents/skills /root/.config/opencode
date > "$MARKER"
echo "AgentTerm developer workspace upgrade complete."
}(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed; migration will retry next launch." >&2; exit 1; }
mkdir -p /root/.agents/skills /root/.config/opencode
date > "${'MARKER"
echo "AgentTerm developer workspace upgrade complete."
}MARKER"
echo "AgentTerm developer workspace upgrade complete."
""".trimIndent()

    val skill = """
#!/bin/sh
set -eu
case "\${'{1:-help}" in
  create)
    [ "$#" -eq 2 ] || { echo "Usage: agentterm-skill create NAME"; exit 2; }
    name="$2"
    case "$name" in *[!a-zA-Z0-9_-]*|'') echo "Use letters, numbers, _ or -"; exit 2;; esac
    dir="$PWD/.agents/skills/$name"; mkdir -p "$dir"
    if [ ! -f "$dir/SKILL.md" ]; then
      cat > "$dir/SKILL.md" <<'SKILL'
---
name: SKILL_NAME
description: Describe when this skill should be used.
---
# SKILL_NAME

## Instructions
- Describe the repeatable workflow.
- Include constraints, examples, and verification steps.
SKILL
      sed -i "s/SKILL_NAME/$name/g" "$dir/SKILL.md"
    fi
    echo "Created $dir/SKILL.md (Codex-compatible .agents/skills layout)."
    ;;
  list) find .agents/skills .opencode/skills -name SKILL.md -print 2>/dev/null || true ;;
  help|-h|--help) echo "Usage: agentterm-skill create NAME | list" ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}{1:-help}" in
  create)
    [ "${'#" -eq 2 ] || { echo "Usage: agentterm-skill create NAME"; exit 2; }
    name="$2"
    case "$name" in *[!a-zA-Z0-9_-]*|'') echo "Use letters, numbers, _ or -"; exit 2;; esac
    dir="$PWD/.agents/skills/$name"; mkdir -p "$dir"
    if [ ! -f "$dir/SKILL.md" ]; then
      cat > "$dir/SKILL.md" <<'SKILL'
---
name: SKILL_NAME
description: Describe when this skill should be used.
---
# SKILL_NAME

## Instructions
- Describe the repeatable workflow.
- Include constraints, examples, and verification steps.
SKILL
      sed -i "s/SKILL_NAME/$name/g" "$dir/SKILL.md"
    fi
    echo "Created $dir/SKILL.md (Codex-compatible .agents/skills layout)."
    ;;
  list) find .agents/skills .opencode/skills -name SKILL.md -print 2>/dev/null || true ;;
  help|-h|--help) echo "Usage: agentterm-skill create NAME | list" ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}#" -eq 2 ] || { echo "Usage: agentterm-skill create NAME"; exit 2; }
    name="${'2"
    case "$name" in *[!a-zA-Z0-9_-]*|'') echo "Use letters, numbers, _ or -"; exit 2;; esac
    dir="$PWD/.agents/skills/$name"; mkdir -p "$dir"
    if [ ! -f "$dir/SKILL.md" ]; then
      cat > "$dir/SKILL.md" <<'SKILL'
---
name: SKILL_NAME
description: Describe when this skill should be used.
---
# SKILL_NAME

## Instructions
- Describe the repeatable workflow.
- Include constraints, examples, and verification steps.
SKILL
      sed -i "s/SKILL_NAME/$name/g" "$dir/SKILL.md"
    fi
    echo "Created $dir/SKILL.md (Codex-compatible .agents/skills layout)."
    ;;
  list) find .agents/skills .opencode/skills -name SKILL.md -print 2>/dev/null || true ;;
  help|-h|--help) echo "Usage: agentterm-skill create NAME | list" ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}2"
    case "${'name" in *[!a-zA-Z0-9_-]*|'') echo "Use letters, numbers, _ or -"; exit 2;; esac
    dir="$PWD/.agents/skills/$name"; mkdir -p "$dir"
    if [ ! -f "$dir/SKILL.md" ]; then
      cat > "$dir/SKILL.md" <<'SKILL'
---
name: SKILL_NAME
description: Describe when this skill should be used.
---
# SKILL_NAME

## Instructions
- Describe the repeatable workflow.
- Include constraints, examples, and verification steps.
SKILL
      sed -i "s/SKILL_NAME/$name/g" "$dir/SKILL.md"
    fi
    echo "Created $dir/SKILL.md (Codex-compatible .agents/skills layout)."
    ;;
  list) find .agents/skills .opencode/skills -name SKILL.md -print 2>/dev/null || true ;;
  help|-h|--help) echo "Usage: agentterm-skill create NAME | list" ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}name" in *[!a-zA-Z0-9_-]*|'') echo "Use letters, numbers, _ or -"; exit 2;; esac
    dir="${'PWD/.agents/skills/$name"; mkdir -p "$dir"
    if [ ! -f "$dir/SKILL.md" ]; then
      cat > "$dir/SKILL.md" <<'SKILL'
---
name: SKILL_NAME
description: Describe when this skill should be used.
---
# SKILL_NAME

## Instructions
- Describe the repeatable workflow.
- Include constraints, examples, and verification steps.
SKILL
      sed -i "s/SKILL_NAME/$name/g" "$dir/SKILL.md"
    fi
    echo "Created $dir/SKILL.md (Codex-compatible .agents/skills layout)."
    ;;
  list) find .agents/skills .opencode/skills -name SKILL.md -print 2>/dev/null || true ;;
  help|-h|--help) echo "Usage: agentterm-skill create NAME | list" ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}PWD/.agents/skills/${'name"; mkdir -p "$dir"
    if [ ! -f "$dir/SKILL.md" ]; then
      cat > "$dir/SKILL.md" <<'SKILL'
---
name: SKILL_NAME
description: Describe when this skill should be used.
---
# SKILL_NAME

## Instructions
- Describe the repeatable workflow.
- Include constraints, examples, and verification steps.
SKILL
      sed -i "s/SKILL_NAME/$name/g" "$dir/SKILL.md"
    fi
    echo "Created $dir/SKILL.md (Codex-compatible .agents/skills layout)."
    ;;
  list) find .agents/skills .opencode/skills -name SKILL.md -print 2>/dev/null || true ;;
  help|-h|--help) echo "Usage: agentterm-skill create NAME | list" ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}name"; mkdir -p "${'dir"
    if [ ! -f "$dir/SKILL.md" ]; then
      cat > "$dir/SKILL.md" <<'SKILL'
---
name: SKILL_NAME
description: Describe when this skill should be used.
---
# SKILL_NAME

## Instructions
- Describe the repeatable workflow.
- Include constraints, examples, and verification steps.
SKILL
      sed -i "s/SKILL_NAME/$name/g" "$dir/SKILL.md"
    fi
    echo "Created $dir/SKILL.md (Codex-compatible .agents/skills layout)."
    ;;
  list) find .agents/skills .opencode/skills -name SKILL.md -print 2>/dev/null || true ;;
  help|-h|--help) echo "Usage: agentterm-skill create NAME | list" ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}dir"
    if [ ! -f "${'dir/SKILL.md" ]; then
      cat > "$dir/SKILL.md" <<'SKILL'
---
name: SKILL_NAME
description: Describe when this skill should be used.
---
# SKILL_NAME

## Instructions
- Describe the repeatable workflow.
- Include constraints, examples, and verification steps.
SKILL
      sed -i "s/SKILL_NAME/$name/g" "$dir/SKILL.md"
    fi
    echo "Created $dir/SKILL.md (Codex-compatible .agents/skills layout)."
    ;;
  list) find .agents/skills .opencode/skills -name SKILL.md -print 2>/dev/null || true ;;
  help|-h|--help) echo "Usage: agentterm-skill create NAME | list" ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}dir/SKILL.md" ]; then
      cat > "${'dir/SKILL.md" <<'SKILL'
---
name: SKILL_NAME
description: Describe when this skill should be used.
---
# SKILL_NAME

## Instructions
- Describe the repeatable workflow.
- Include constraints, examples, and verification steps.
SKILL
      sed -i "s/SKILL_NAME/$name/g" "$dir/SKILL.md"
    fi
    echo "Created $dir/SKILL.md (Codex-compatible .agents/skills layout)."
    ;;
  list) find .agents/skills .opencode/skills -name SKILL.md -print 2>/dev/null || true ;;
  help|-h|--help) echo "Usage: agentterm-skill create NAME | list" ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}dir/SKILL.md" <<'SKILL'
---
name: SKILL_NAME
description: Describe when this skill should be used.
---
# SKILL_NAME

## Instructions
- Describe the repeatable workflow.
- Include constraints, examples, and verification steps.
SKILL
      sed -i "s/SKILL_NAME/${'name/g" "$dir/SKILL.md"
    fi
    echo "Created $dir/SKILL.md (Codex-compatible .agents/skills layout)."
    ;;
  list) find .agents/skills .opencode/skills -name SKILL.md -print 2>/dev/null || true ;;
  help|-h|--help) echo "Usage: agentterm-skill create NAME | list" ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}name/g" "${'dir/SKILL.md"
    fi
    echo "Created $dir/SKILL.md (Codex-compatible .agents/skills layout)."
    ;;
  list) find .agents/skills .opencode/skills -name SKILL.md -print 2>/dev/null || true ;;
  help|-h|--help) echo "Usage: agentterm-skill create NAME | list" ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}dir/SKILL.md"
    fi
    echo "Created ${'dir/SKILL.md (Codex-compatible .agents/skills layout)."
    ;;
  list) find .agents/skills .opencode/skills -name SKILL.md -print 2>/dev/null || true ;;
  help|-h|--help) echo "Usage: agentterm-skill create NAME | list" ;;
  *) echo "Unknown command"; exit 2 ;;
esac
}dir/SKILL.md (Codex-compatible .agents/skills layout)."
    ;;
  list) find .agents/skills .opencode/skills -name SKILL.md -print 2>/dev/null || true ;;
  help|-h|--help) echo "Usage: agentterm-skill create NAME | list" ;;
  *) echo "Unknown command"; exit 2 ;;
esac
""".trimIndent()
}
