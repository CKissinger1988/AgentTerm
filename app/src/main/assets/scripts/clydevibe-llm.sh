#!/bin/sh
# OpenAI-compatible remote endpoint setup and local llama.cpp server.
set -e
cmd="$1"; [ -n "$cmd" ] || cmd=help
case "$cmd" in
  status)
    [ -n "$CLYDEVIBE_LLM_BASE_URL" ] && echo "Endpoint: $CLYDEVIBE_LLM_BASE_URL" || echo "Endpoint: not configured"
    command -v llama-server >/dev/null 2>&1 && echo "llama.cpp server: installed" || echo "llama.cpp server: not installed"
    if [ -n "$CLYDEVIBE_LLM_BASE_URL" ]; then
      base=$(printf '%s' "$CLYDEVIBE_LLM_BASE_URL" | sed 's:/*$::')
      curl -fsS "$base/models" -H "Authorization: Bearer $CLYDEVIBE_LLM_API_KEY" || true
    fi
    ;;
  connect)
    [ "$#" -ge 2 ] || { echo "Usage: clydevibe-llm connect http://HOST:1234/v1 [API_KEY]"; exit 2; }
    case "$2" in http://*|https://*) ;; *) echo "Endpoint must use http(s)"; exit 2;; esac
    mkdir -p /root/.clydevibe; umask 077
    url64=$(printf '%s' "$2" | base64 | tr -d '\n')
    {
      printf 'export CLYDEVIBE_LLM_BASE_URL="$(printf %%s %s | base64 -d)"\n' "$url64"
      if [ "$#" -ge 3 ]; then
        key64=$(printf '%s' "$3" | base64 | tr -d '\n')
        printf 'export CLYDEVIBE_LLM_API_KEY="$(printf %%s %s | base64 -d)"\n' "$key64"
      fi
    } > /root/.clydevibe/llm.env
    echo "Saved endpoint settings in /root/.clydevibe/llm.env; loaded automatically by new shells."
    echo "Configure OpenCode/Codex with this OpenAI-compatible base URL and API key."
    ;;
  serve)
    command -v llama-server >/dev/null 2>&1 || { echo "Run: clydevibe-tools install llama"; exit 127; }
    [ "$#" -ge 2 ] || { echo "Usage: clydevibe-llm serve MODEL.gguf [PORT]"; exit 2; }
    [ -r "$2" ] || { echo "Model file is not readable: $2"; exit 1; }
    port="$3"; [ -n "$port" ] || port=8080
    echo "Starting CPU inference on 127.0.0.1:$port; model size/context must fit available RAM."
    exec llama-server -m "$2" --host 127.0.0.1 --port "$port" -c 2048
    ;;
  help|-h|--help)
    echo "clydevibe-llm status"
    echo "clydevibe-llm connect http://HOST:1234/v1 [API_KEY]  # LM Studio or compatible server"
    echo "clydevibe-llm serve MODEL.gguf [PORT]                # local llama.cpp CPU inference"
    echo "LM Studio runs on a desktop; enable its LAN server and use that computer's network IP."
    echo "Never expose unauthenticated inference endpoints to the public internet."
    ;;
  *) echo "Unknown command"; exit 2 ;;
esac
