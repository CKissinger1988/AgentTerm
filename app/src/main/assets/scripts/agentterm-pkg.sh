#!/bin/sh
# ClydeVibe package helper for the Ubuntu 24.04 Proot workspace.
set -eu
cmd="${1:-help}"
case "$cmd" in
  install)
    shift
    [ "$#" -gt 0 ] || { echo "Usage: agentterm-pkg install PACKAGE..." >&2; exit 2; }
    export DEBIAN_FRONTEND=noninteractive
    apt-get update
    apt-get install -y --no-install-recommends "$@"
    [ ! -x /usr/bin/fdfind ] || ln -sf /usr/bin/fdfind /usr/local/bin/fd
    [ ! -x /usr/bin/batcat ] || ln -sf /usr/bin/batcat /usr/local/bin/bat
    ;;
  update)
    export DEBIAN_FRONTEND=noninteractive
    apt-get update
    exec apt-get upgrade -y
    ;;
  help|-h|--help)
    echo "Usage: agentterm-pkg install PACKAGE... | update"
    ;;
  *)
    echo "Unknown package operation: $cmd" >&2
    exit 2
    ;;
esac
