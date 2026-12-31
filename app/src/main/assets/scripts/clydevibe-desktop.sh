#!/bin/sh
# Managed by ClydeVibe: LXQt desktop, TigerVNC/noVNC bridge and SSH/RDP launchers.
set -eu
ROOT="${CLYDEVIBE_DESKTOP_ROOT:-}"
SOURCES="$ROOT/etc/apt/sources.list.d/ubuntu.sources"
BIN="$ROOT/usr/local/bin"
DESKTOP="$ROOT/root/Desktop"
PACKAGES="lxqt-core openbox pcmanfm-qt qterminal dbus-x11 tigervnc-standalone-server novnc websockify xterm x11-utils fonts-dejavu-core xdg-utils openssh-client freerdp2-x11 util-linux procps"

usage() {
  cat <<'HELP'
ClydeVibe LXQt desktop
  clydevibe-desktop install   Install LXQt, loopback VNC/noVNC and SSH/RDP launchers
  clydevibe-desktop doctor    Check desktop packages, binaries and launchers
  clydevibe-desktop start     Run the supervised LXQt/VNC/noVNC desktop session
  clydevibe-desktop resize WxH  Apply a bounded live framebuffer resize without restarting LXQt

The viewer and VNC server bind to loopback only. No VNC password is stored.
HELP
}

root_path() { printf '%s%s' "$ROOT" "$1"; }

desktop_doctor() {
  missing=0
  for path in /usr/bin/Xtigervnc /usr/bin/startlxqt /usr/bin/xdpyinfo /usr/bin/dbus-run-session /usr/bin/setsid /usr/bin/websockify /usr/bin/curl /usr/bin/python3 /usr/share/novnc/vnc.html /usr/bin/ssh /usr/local/bin/clydevibe-vnc-resize; do
    if [ -x "$(root_path "$path")" ] || [ -r "$(root_path "$path")" ]; then
      printf '[ok] %s\n' "$path"
    else
      printf '[missing] %s\n' "$path"
      missing=1
    fi
  done
  if [ -x "$(root_path /usr/bin/xfreerdp)" ] || [ -x "$(root_path /usr/bin/xfreerdp3)" ]; then
    echo '[ok] FreeRDP client'
  else
    echo '[missing] FreeRDP client (xfreerdp or xfreerdp3)'
    missing=1
  fi
  for path in /usr/local/bin/clydevibe-ssh-connect /usr/local/bin/clydevibe-rdp-connect; do
    if [ -x "$(root_path "$path")" ]; then printf '[ok] %s\n' "$path"
    else printf '[missing] %s\n' "$path"; missing=1; fi
  done
  [ "$missing" -eq 0 ] || return 1
  echo 'LXQt desktop dependencies are ready.'
}

start_session() {
  for tool in Xtigervnc xdpyinfo dbus-run-session startlxqt setsid websockify curl; do
    command -v "$tool" >/dev/null 2>&1 || { echo "Missing desktop command: $tool. Run clydevibe-desktop install."; return 127; }
  done
  # Never chmod or reuse an inherited/shared runtime directory. Allocate a
  # private session directory under an available parent instead.
  runtime_dir=''
  for parent in "${XDG_RUNTIME_DIR:-}" "${TMPDIR:-/tmp}" "$HOME"; do
    [ -n "$parent" ] && [ -d "$parent" ] && [ ! -L "$parent" ] && [ -w "$parent" ] || continue
    runtime_dir="$(umask 077; mktemp -d "$parent/clydevibe-xdg-runtime.XXXXXX")" || continue
    break
  done
  [ -n "$runtime_dir" ] || { echo "No writable XDG_RUNTIME_DIR available for the LXQt desktop." >&2; return 1; }
  export XDG_RUNTIME_DIR="$runtime_dir"
  export DISPLAY=:1
  vnc_pid=''
  desktop_pid=''
  desktop_pgid=''
  proxy_pid=''
  stop_desktop_group() {
    pgid="$1"
    case "$pgid" in ''|*[!0-9]*) return 0 ;; esac
    [ "$pgid" -gt 1 ] || return 0
    # Do not signal the supervisor's process group, even if startup raced setsid.
    own_pgid="$(ps -o pgid= -p "$$" 2>/dev/null | tr -d '[:space:]')"
    case "$own_pgid" in ''|*[!0-9]*) return 0 ;; esac
    [ "$pgid" != "$own_pgid" ] || return 0
    # Only a group confirmed as the dedicated LXQt session reaches this function.
    /bin/kill -TERM -- "-$pgid" 2>/dev/null || true
    n=0
    while [ "$n" -lt 5 ]; do
      if ! /bin/kill -0 -- "-$pgid" 2>/dev/null; then return 0; fi
      sleep 1
      n=$((n + 1))
    done
    /bin/kill -KILL -- "-$pgid" 2>/dev/null || true
  }
  cleanup() {
    trap - EXIT HUP INT TERM
    [ -z "$proxy_pid" ] || kill -TERM "$proxy_pid" 2>/dev/null || true
    if [ -n "$desktop_pgid" ]; then
      stop_desktop_group "$desktop_pgid"
    elif [ -n "$desktop_pid" ]; then
      kill -TERM "$desktop_pid" 2>/dev/null || true
    fi
    [ -z "$vnc_pid" ] || kill -TERM "$vnc_pid" 2>/dev/null || true
    for pid in "$proxy_pid" "$desktop_pid" "$vnc_pid"; do
      [ -n "$pid" ] || continue
      wait "$pid" 2>/dev/null || true
    done
    rm -rf -- "$runtime_dir"
  }
  trap cleanup EXIT
  trap 'exit 0' HUP INT TERM

  geometry="${CLYDEVIBE_DESKTOP_GEOMETRY:-1440x900}"
  parse_geometry "$geometry" || return 2
  Xtigervnc :1 -localhost -SecurityTypes None -ac -geometry "$geometry" -depth 24 -rfbport 5901 -desktop "ClydeVibe LXQt" &
  vnc_pid=$!
  ready=0
  n=0
  while [ "$n" -lt 30 ]; do
    if ! kill -0 "$vnc_pid" 2>/dev/null; then
      wait "$vnc_pid" || true
      echo 'TigerVNC exited before the X display became ready.'
      return 1
    fi
    if xdpyinfo -display :1 >/dev/null 2>&1; then ready=1; break; fi
    n=$((n + 1))
    sleep 1
  done
  if [ "$ready" -ne 1 ]; then
    echo 'Timed out waiting for the LXQt X display (:1).'
    return 1
  fi

  setsid sh -c 'exec dbus-run-session -- startlxqt' &
  desktop_pid=$!
  # The child initially inherits our process group. Never use that group ID:
  # setsid must complete and establish a new session/group whose ID is the child PID.
  n=0
  while [ "$n" -lt 30 ]; do
    if ! kill -0 "$desktop_pid" 2>/dev/null; then break; fi
    group_session="$(ps -o pgid=,sid= -p "$desktop_pid" 2>/dev/null | awk '{print $1 ":" $2}')"
    if [ "$group_session" = "$desktop_pid:$desktop_pid" ]; then
      desktop_pgid="$desktop_pid"
      break
    fi
    n=$((n + 1))
    sleep 0.1
  done
  if [ -z "$desktop_pgid" ]; then
    echo 'LXQt could not establish an isolated process group; refusing unsafe group cleanup.'
    return 1
  fi
  echo "LXQt session supervisor PID $desktop_pid (process group $desktop_pgid)."
  sleep 2
  if ! kill -0 "$desktop_pid" 2>/dev/null; then
    wait "$desktop_pid" || true
    echo 'LXQt session exited during startup.'
    return 1
  fi

  websockify --web=/usr/share/novnc 127.0.0.1:6080 127.0.0.1:5901 &
  proxy_pid=$!
  ready=0
  n=0
  while [ "$n" -lt 20 ]; do
    if ! kill -0 "$proxy_pid" 2>/dev/null; then
      wait "$proxy_pid" || true
      echo 'noVNC websockify exited during startup.'
      return 1
    fi
    if curl -fsS --max-time 2 http://127.0.0.1:6080/vnc.html >/dev/null 2>&1; then
      ready=1
      break
    fi
    n=$((n + 1))
    sleep 1
  done
  if [ "$ready" -ne 1 ]; then
    echo 'Timed out waiting for the noVNC viewer on 127.0.0.1:6080.'
    return 1
  fi
  echo 'LXQt desktop ready at http://127.0.0.1:6080/vnc.html'
  wait "$proxy_pid"
}

parse_geometry() {
  geometry="$1"
  case "$geometry" in *[!0-9x]*|*x*x*|x*|*x) echo "Invalid desktop geometry: $geometry"; return 2 ;; esac
  width=${geometry%x*}; height=${geometry#*x}
  [ "$width" -ge 1024 ] && [ "$width" -le 2560 ] && [ "$height" -ge 720 ] && [ "$height" -le 1440 ] || {
    echo "Desktop geometry is outside supported bounds: $geometry"
    return 2
  }
}

resize_session() {
  geometry="$1"
  parse_geometry "$geometry" || return 2
  helper="$(root_path /usr/local/bin/clydevibe-vnc-resize)"
  if [ ! -x "$helper" ] && [ -z "$ROOT" ] && [ -x /usr/local/bin/clydevibe-vnc-resize ]; then
    helper=/usr/local/bin/clydevibe-vnc-resize
  fi
  [ -x "$helper" ] || { echo "Missing ClydeVibe VNC resize helper. Update the Linux environment."; return 127; }
  command -v python3 >/dev/null 2>&1 || { echo "Missing desktop command: python3. Complete Ubuntu setup."; return 127; }
  command -v xdpyinfo >/dev/null 2>&1 || { echo "Missing desktop command: xdpyinfo. Run clydevibe-desktop install."; return 127; }
  if ! xdpyinfo -display :1 >/dev/null 2>&1; then
    echo "LXQt display :1 is not running; start the desktop before resizing."
    return 1
  fi
  python3 "$helper" --apply --width "$width" --height "$height"
}

retry() {
  n=0
  until "$@"; do
    n=$((n + 1))
    if [ "$n" -ge 3 ]; then return 1; fi
    echo "(attempt $n failed, retrying in 3s)"
    sleep 3
  done
}

install_desktop() {
  export DEBIAN_FRONTEND=noninteractive
  # LXQt, TigerVNC and FreeRDP live in Ubuntu's universe component. Migrated
  # workspaces may still have the base main-only sources list.
  if [ -f "$SOURCES" ] && ! grep -q '^Components:.*universe' "$SOURCES"; then
    sed -i 's/^Components:.*/Components: main universe restricted multiverse/' "$SOURCES"
  fi
  retry apt-get update
  # shellcheck disable=SC2086
  retry apt-get install -y --no-install-recommends $PACKAGES
  install -d -m 0755 "$BIN" "$DESKTOP"
  cat > "$BIN/clydevibe-ssh-connect" <<'EOF'
#!/bin/sh
exec xterm -title 'SSH connection' -e bash -lc 'read -r -p "Host (user@host): " target; [ -n "$target" ] || exit 0; read -r -p "Port [22]: " port; [ -n "$port" ] || port=22; exec ssh -p "$port" -- "$target"'
EOF
  cat > "$BIN/clydevibe-rdp-connect" <<'EOF'
#!/bin/sh
exec xterm -title 'RDP connection' -e bash -lc 'read -r -p "Server (host[:port]): " host; [ -n "$host" ] || exit 0; read -r -p "Username: " user; [ -n "$user" ] || exit 0; if command -v xfreerdp3 >/dev/null 2>&1; then exec xfreerdp3 /v:"$host" /u:"$user" /dynamic-resolution /cert:tofu; fi
exec xfreerdp /v:"$host" /u:"$user" /dynamic-resolution /cert:tofu'
EOF
  cat > "$DESKTOP/SSH-Connect.desktop" <<'EOF'
[Desktop Entry]
Type=Application
Name=SSH connection
Comment=Connect to a host using OpenSSH
Exec=/usr/local/bin/clydevibe-ssh-connect
Icon=utilities-terminal
Terminal=false
Categories=Network;
EOF
  cat > "$DESKTOP/RDP-Connect.desktop" <<'EOF'
[Desktop Entry]
Type=Application
Name=RDP connection
Comment=Connect to a Windows or RDP host using FreeRDP
Exec=/usr/local/bin/clydevibe-rdp-connect
Icon=computer
Terminal=false
Categories=Network;
EOF
  chmod 0755 "$BIN/clydevibe-ssh-connect" "$BIN/clydevibe-rdp-connect" \
    "$DESKTOP/SSH-Connect.desktop" "$DESKTOP/RDP-Connect.desktop"
  echo "ClydeVibe: LXQt packages and launchers installed."
  desktop_doctor
}

cmd="${1:-help}"
case "$cmd" in
  install) [ "$#" -eq 1 ] || { usage >&2; exit 2; }; install_desktop ;;
  doctor) [ "$#" -eq 1 ] || { usage >&2; exit 2; }; desktop_doctor ;;
  start) [ "$#" -eq 1 ] || { usage >&2; exit 2; }; start_session ;;
  resize) [ "$#" -eq 2 ] || { usage >&2; exit 2; }; resize_session "$2" ;;
  help|-h|--help) usage ;;
  *) usage >&2; exit 2 ;;
esac
