#!/bin/sh
# Record terminal session input/timing for later replay
# Usage: clydevibe-script-recorder start|stop|replay|list
set -eu

RECORDER_DIR="$HOME/.clydevibe/script-recorder"
RECORDER_FILE="$RECORDER_DIR/recording.json"
RECORDER_PID_FILE="$RECORDER_DIR/pid"

mkdir -p "$RECORDER_DIR"

case "${1:-list}" in
  start)
    if [ -f "$RECORDER_PID_FILE" ] && kill -0 "$(cat "$RECORDER_PID_FILE")" 2>/dev/null; then
      echo "Recording already in progress (PID $(cat "$RECORDER_PID_FILE"))"
      exit 1
    fi
    echo "starting" > "$RECORDER_FILE"
    echo "$$" > "$RECORDER_PID_FILE"
    echo "Recording started. Press Ctrl+C to stop."
    # Record all stdin input with timestamps
    script -q -c "cat" -f "$RECORDER_FILE" &
    RECORDER_SCRIPT_PID=$!
    trap 'stop_recording' INT TERM
    ;;
  stop)
    if [ -f "$RECORDER_PID_FILE" ]; then
      kill "$(cat "$RECORDER_PID_FILE")" 2>/dev/null
      rm -f "$RECORDER_PID_FILE" "$RECORDER_FILE"
      echo "Recording stopped."
    else
      echo "No active recording."
    fi
    ;;
  replay)
    if [ ! -f "$RECORDER_FILE" ]; then
      echo "No recording found."
      exit 1
    fi
    echo "Replaying recording..."
    # Replay with perfect timing using script command
    script -q /dev/null -c "cat < $RECORDER_FILE" &
    ;;
  list)
    if [ -f "$RECORDER_FILE" ]; then
      echo "Active recording found."
      head -3 "$RECORDER_FILE"
    else
      echo "No active recording."
    fi
    ;;
  *)
    echo "Usage: clydevibe-script-recorder start|stop|replay|list"
    exit 1
    ;;
esac

stop_recording() {
    kill "$RECORDER_SCRIPT_PID" 2>/dev/null
    rm -f "$RECORDER_PID_FILE" "$RECORDER_FILE"
    echo "Recording stopped."
    exit 0
}
