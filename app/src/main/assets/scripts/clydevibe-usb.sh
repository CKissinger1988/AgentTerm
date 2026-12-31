#!/bin/sh
# Forward Android USB permission status and requests into the Ubuntu/PRoot shell.
# Android's system permission dialog is always required; no authorization is bypassed.
set -eu

HOST=127.0.0.1
PORT=35002
ID_PATTERN='^[0-9a-fA-F]{4}:[0-9a-fA-F]{4}$'

usage() {
  cat <<'EOF'
Usage: clydevibe-usb [list | status VID:PID | request VID:PID | help]

Queries the Android USB host permission bridge on 127.0.0.1:35002.
  list                  Show attached USB serial devices and permission state
  status VID:PID        Show permission state for one device
  request VID:PID       Ask Android for USB permission (system dialog appears)
  help                  Show bridge help

After permission is granted, serial data is available on localhost:35001
(e.g. `nc 127.0.0.1 35001`). Raw /dev/bus/usb nodes are not exposed inside
PRoot; this bridge forwards the Android permission decision and serial stream.
EOF
}

case "${1:-help}" in
  list|help)
    [ "$#" -eq 1 ] || { usage >&2; exit 2; }
    command="$1"
    ;;
  status|request)
    [ "$#" -eq 2 ] || { usage >&2; exit 2; }
    printf '%s\n' "$2" | grep -Eq "$ID_PATTERN" || {
      echo "Expected VID:PID in hexadecimal (for example 0403:6001)." >&2
      exit 2
    }
    command="$1 $2"
    ;;
  *)
    usage >&2
    exit 2
    ;;
esac

if [ "$command" = "help" ]; then
  usage
  exit 0
fi
if ! command -v nc >/dev/null 2>&1; then
  echo "netcat (nc) is required: sudo apt install netcat-openbsd" >&2
  exit 3
fi

printf '%s\n' "$command" | nc -w 5 "$HOST" "$PORT" || {
  echo "USB permission bridge is unavailable on $HOST:$PORT. Open ClydeVibe's external device service and connect a USB serial adapter." >&2
  exit 4
}
