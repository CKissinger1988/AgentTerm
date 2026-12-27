#!/bin/sh
# Explicit, project-local AgentTerm extension manager.
set -eu
ROOT="${AGENTTERM_PLUGIN_HOME:-$HOME/.local/share/agentterm/plugins}"
usage() {
  cat <<'HELP'
AgentTerm extensions
  agentterm-plugin list
  agentterm-plugin create NAME
  agentterm-plugin install LOCAL_DIRECTORY
  agentterm-plugin enable NAME | disable NAME
  agentterm-plugin run NAME [ARGS...]
  agentterm-plugin remove NAME

Extensions are local shell programs. Install only code you trust. They run as
your Linux-environment user (root inside PRoot), with that environment's access.
Nothing runs automatically: every extension invocation requires 'run'.
HELP
}
valid_name() { case "$1" in ''|*[!a-zA-Z0-9_-]*) return 1;; *) return 0;; esac; }
plugin_dir() { printf '%s/%s' "$ROOT" "$1"; }
cmd="${1:-help}"
case "$cmd" in
  list)
    mkdir -p "$ROOT"
    found=0
    for d in "$ROOT"/*; do
      [ -d "$d" ] || continue
      found=1
      name="${d##*/}"
      state=disabled
      [ -f "$d/enabled" ] && state=enabled
      description="No description"
      [ -f "$d/description" ] && description="$(cat "$d/description")"
      printf '%-20s %-8s %s\n' "$name" "$state" "$description"
    done
    [ "$found" -eq 1 ] || echo "No extensions installed."
    ;;
  create)
    [ "$#" -eq 2 ] && valid_name "$2" || { usage; exit 2; }
    d="$(plugin_dir "$2")"
    [ ! -e "$d" ] || { echo "Extension already exists: $2" >&2; exit 1; }
    mkdir -p "$d"
    printf '%s\n' "Describe what this extension does." > "$d/description"
    cat > "$d/plugin.sh" <<'PLUGIN'
#!/bin/sh
set -eu
case "${1:-help}" in
  help|-h|--help) echo "Add extension commands here." ;;
  *) echo "Unknown extension command: $1" >&2; exit 2 ;;
esac
PLUGIN
    chmod 700 "$d/plugin.sh"
    echo "Created $d. Edit plugin.sh, review it, then enable it."
    ;;
  install)
    [ "$#" -eq 2 ] && [ -d "$2" ] || { usage; exit 2; }
    src="$(cd "$2" && pwd)"
    name="${src##*/}"
    valid_name "$name" || { echo "Invalid extension directory name." >&2; exit 2; }
    [ -f "$src/plugin.sh" ] || { echo "Source must contain plugin.sh." >&2; exit 2; }
    d="$(plugin_dir "$name")"
    [ ! -e "$d" ] || { echo "Extension already exists: $name" >&2; exit 1; }
    mkdir -p "$ROOT"
    cp -R "$src" "$d"
    chmod 700 "$d/plugin.sh"
    rm -f "$d/enabled"
    echo "Installed disabled extension '$name'. Review its files before enabling."
    ;;
  enable|disable)
    [ "$#" -eq 2 ] && valid_name "$2" || { usage; exit 2; }
    d="$(plugin_dir "$2")"
    [ -f "$d/plugin.sh" ] || { echo "Extension not found: $2" >&2; exit 1; }
    if [ "$cmd" = enable ]; then : > "$d/enabled"; echo "Enabled $2 (still runs only when explicitly invoked)."
    else rm -f "$d/enabled"; echo "Disabled $2."; fi
    ;;
  run)
    [ "$#" -ge 2 ] && valid_name "$2" || { usage; exit 2; }
    d="$(plugin_dir "$2")"
    [ -f "$d/plugin.sh" ] || { echo "Extension not found: $2" >&2; exit 1; }
    [ -f "$d/enabled" ] || { echo "Extension is disabled: $2" >&2; exit 1; }
    shift
    shift
    exec /bin/sh "$d/plugin.sh" "$@"
    ;;
  remove)
    [ "$#" -eq 2 ] && valid_name "$2" || { usage; exit 2; }
    d="$(plugin_dir "$2")"
    [ -d "$d" ] || { echo "Extension not found: $2" >&2; exit 1; }
    printf "Remove extension '%s'? Type REMOVE: " "$2"
    IFS= read -r answer
    [ "$answer" = REMOVE ] || { echo "Cancelled."; exit 1; }
    rm -rf "$d"
    echo "Removed $2."
    ;;
  help|-h|--help) usage ;;
  *) usage; exit 2 ;;
esac
