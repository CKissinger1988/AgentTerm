#!/bin/sh
set -eu
usage() {
  echo "agentterm-profile save NAME [tool,tool,...] | apply NAME | show | list | delete NAME"
  echo "Supported: core,web,python,native,go,rust,java,database,mcp,llama"
}
valid_name() { case "$1" in ''|*[!a-zA-Z0-9_-]*) return 1;; *) return 0;; esac; }
profile_dir="$HOME/.agentterm/profiles"
project_file="$PWD/.agentterm/profile"
cmd="\${1:-help}"
case "$cmd" in
  save)
    [ "$#" -ge 2 ] || { usage; exit 2; }
    name="$2"; valid_name "$name" || { echo "Invalid profile name" >&2; exit 2; }
    tools="\${3:-core}"
    old_ifs="$IFS"; IFS=,
    for tool in $tools; do
      case "$tool" in core|web|python|native|go|rust|java|database|mcp|llama) ;; *) echo "Unknown tool profile: $tool" >&2; exit 2;; esac
    done
    IFS="$old_ifs"
    mkdir -p "$profile_dir" "$(dirname "$project_file")"
    umask 077
    printf 'NAME=%s\nTOOLS=%s\n' "$name" "$tools" > "$profile_dir/$name.tmp"
    mv "$profile_dir/$name.tmp" "$profile_dir/$name"
    printf '%s\n' "$name" > "$project_file"
    echo "Saved '$name' and linked this project. Credentials are never stored."
    ;;
  apply)
    [ "$#" -eq 2 ] || { usage; exit 2; }
    name="$2"; valid_name "$name" || { echo "Invalid profile name" >&2; exit 2; }
    file="$profile_dir/$name"
    [ -f "$file" ] || { echo "Profile not found: $name" >&2; exit 1; }
    tools="$(sed -n 's/^TOOLS=//p' "$file" | head -n 1)"
    [ -n "$tools" ] || { echo "Profile has no tool list" >&2; exit 1; }
    old_ifs="$IFS"; IFS=,
    for tool in $tools; do agentterm-tools install "$tool"; done
    IFS="$old_ifs"
    mkdir -p "$(dirname "$project_file")"
    printf '%s\n' "$name" > "$project_file"
    echo "Applied '$name' to $PWD."
    ;;
  show)
    if [ -f "$project_file" ]; then
      name="$(cat "$project_file")"
      echo "Project profile: $name"
      [ ! -f "$profile_dir/$name" ] || cat "$profile_dir/$name"
    else echo "No profile selected for $PWD."; fi
    ;;
  list)
    mkdir -p "$profile_dir"
    for file in "$profile_dir"/*; do [ ! -f "$file" ] || basename "$file"; done
    ;;
  delete)
    [ "$#" -eq 2 ] || { usage; exit 2; }
    name="$2"; valid_name "$name" || { echo "Invalid profile name" >&2; exit 2; }
    rm -f "$profile_dir/$name"
    echo "Deleted profile template '$name'. Project links are unchanged."
    ;;
  help|-h|--help) usage ;;
  *) usage; exit 2 ;;
esac
