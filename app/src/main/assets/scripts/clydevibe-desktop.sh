#!/bin/sh
# Managed by ClydeVibe: optional LXQt desktop, TigerVNC/noVNC bridge and SSH/RDP launchers.
set -eu
ROOT="${CLYDEVIBE_DESKTOP_ROOT:-}"
SOURCES="$ROOT/etc/apt/sources.list.d/ubuntu.sources"
BIN="$ROOT/usr/local/bin"
DESKTOP="$ROOT/root/Desktop"
PACKAGES="lxqt-core openbox pcmanfm-qt qterminal dbus-x11 tigervnc-standalone-server novnc websockify xterm x11-utils fonts-dejavu-core xdg-utils openssh-client freerdp2-x11"

usage() {
  cat <<'HELP'
ClydeVibe LXQt desktop
  clydevibe-desktop install   Install LXQt, loopback VNC/noVNC and SSH/RDP launchers

Profiles and credentials are never stored; the desktop runs inside Ubuntu/PRoot.
HELP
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
exec xterm -title 'RDP connection' -e bash -lc 'read -r -p "Server (host[:port]): " host; [ -n "$host" ] || exit 0; read -r -p "Username: " user; [ -n "$user" ] || exit 0; exec xfreerdp /v:"$host" /u:"$user" /dynamic-resolution /cert:tofu'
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
  echo "ClydeVibe: LXQt desktop installed."
}

cmd="${1:-help}"
case "$cmd" in
  install) [ "$#" -eq 1 ] || { usage >&2; exit 2; }; install_desktop ;;
  help|-h|--help) usage ;;
  *) usage >&2; exit 2 ;;
esac
