#!/bin/sh
# Reusable, opt-in project tool profiles. Credentials are never stored.
set -eu
ROOT="${CLYDEVIBE_PROFILE_HOME:-$HOME/.local/share/clydevibe/profiles}"
PROJECT_FILE="$PWD/.clydevibe/profile"
TOOLS="core lazygit web python native go rust java database mcp llama cloud"

usage() {
  cat <<'HELP'
ClydeVibe project profiles
  clydevibe-profile save NAME [tool,tool,...]   Save a tool selection and link this project
  clydevibe-profile apply NAME                  Install the profile's tools and link this project
  clydevibe-profile show                        Show the tool profile linked to this project
  clydevibe-profile list                        List saved profiles
  clydevibe-profile delete NAME                 Delete a saved profile template

Available tool packs: core lazygit web python native go rust java database mcp llama cloud
Profiles contain only tool pack names; API keys and credentials are never stored.
HELP
}

valid_name() { case "$1" in ''|*[!a-zA-Z0-9_-]*) return 1;; *) return 0;; esac; }
valid_tools() {
  old_ifs="$IFS"; IFS=,
  for tool in $1; do
    case "$tool" in
      core|lazygit|web|python|native|go|rust|java|database|mcp|llama|cloud) ;;
      *)
        IFS="$old_ifs"
        echo "Unknown tool profile: $tool" >&2
        return 1
        ;;
    esac
  done
  IFS="$old_ifs"
}

cmd="${1:-help}"
case "$cmd" in
  save)
    [ "$#" -ge 2 ] && [ "$#" -le 3 ] || { usage >&2; exit 2; }
    name="$2"; valid_name "$name" || { echo "Invalid profile name; use letters, numbers, _ or -." >&2; exit 2; }
    tools="${3:-core}"
    valid_tools "$tools" || exit 2
    mkdir -p "$ROOT" "$PWD/.clydevibe"
    umask 077
    printf 'NAME=%s\nTOOLS=%s\n' "$name" "$tools" > "$ROOT/$name.tmp"
    mv "$ROOT/$name.tmp" "$ROOT/$name"
    printf '%s\n' "$name" > "$PROJECT_FILE"
    echo "Saved '$name' ($tools) and linked this project. Credentials are never stored."
    ;;
  apply)
    [ "$#" -eq 2 ] || { usage >&2; exit 2; }
    name="$2"; valid_name "$name" || { echo "Invalid profile name." >&2; exit 2; }
    file="$ROOT/$name"
    [ -f "$file" ] || { echo "Profile not found: $name" >&2; exit 1; }
    tools="$(sed -n 's/^TOOLS=//p' "$file" | head -n 1)"
    valid_tools "$tools" || exit 1
    old_ifs="$IFS"; IFS=,
    for tool in $tools; do clydevibe-tools install "$tool"; done
    IFS="$old_ifs"
    mkdir -p "$PWD/.clydevibe"
    printf '%s\n' "$name" > "$PROJECT_FILE"
    echo "Applied '$name' to $PWD."
    ;;
  show)
    if [ -f "$PROJECT_FILE" ]; then
      name="$(cat "$PROJECT_FILE")"
      echo "Project profile: $name"
      if [ -f "$ROOT/$name" ]; then cat "$ROOT/$name"; else echo "Saved template not found: $name"; fi
    else
      echo "No profile selected for $PWD."
    fi
    ;;
  list)
    mkdir -p "$ROOT"
    found=0
    linked=""
    [ ! -f "$PROJECT_FILE" ] || linked="$(cat "$PROJECT_FILE")"
    for file in "$ROOT"/*; do
      [ -f "$file" ] || continue
      found=1
      name="${file##*/}"
      tools="$(sed -n 's/^TOOLS=//p' "$file" | head -n 1)"
      marker=" "
      [ "$name" != "$linked" ] || marker="*"
      printf '%s%-20s %s\n' "$marker" "$name" "$tools"
    done
    [ "$found" -eq 1 ] || echo "No saved profiles. Create one with: clydevibe-profile save NAME [tools]"
    ;;
  delete)
    [ "$#" -eq 2 ] || { usage >&2; exit 2; }
    name="$2"; valid_name "$name" || { echo "Invalid profile name." >&2; exit 2; }
    [ -f "$ROOT/$name" ] || { echo "Profile not found: $name" >&2; exit 1; }
    rm -f "$ROOT/$name"
    echo "Deleted profile template '$name'. Project links are unchanged."
    ;;
  help|-h|--help) usage ;;
  *) usage >&2; exit 2 ;;
esac
