#!/bin/sh
# AgentTerm cloud storage helper backed by rclone.
# Credentials remain in rclone's private config under /root/.config/rclone.
set -eu

usage() {
  cat <<'EOF'
AgentTerm Cloud Storage (rclone)

  agentterm-cloud setup                 Install/update rclone
  agentterm-cloud connect                Add or edit a cloud connection
  agentterm-cloud remotes                List saved connections
  agentterm-cloud ls REMOTE[:PATH]       List files and folders
  agentterm-cloud copy SOURCE DEST       Copy files (local or cloud)
  agentterm-cloud sync SOURCE DEST       Mirror source to destination (asks first)
  agentterm-cloud mkdir REMOTE:PATH      Create a cloud folder
  agentterm-cloud about REMOTE:          Show storage quota when supported
  agentterm-cloud check SOURCE DEST      Compare source and destination
  agentterm-cloud encrypt-config         Set/change the rclone config password
  agentterm-cloud help                   Show this help

Examples:
  agentterm-cloud connect
  agentterm-cloud ls gdrive:
  agentterm-cloud copy /root/projects/app gdrive:Backups/app
  agentterm-cloud copy gdrive:Shared /sdcard/Shared

Supported providers are those available in rclone, including Google Drive,
OneDrive, Dropbox, S3-compatible storage, Backblaze B2, WebDAV, SFTP and more.

Use 'rclone config' for the full provider wizard and advanced settings.
Use 'rclone config password' to encrypt the saved connection file. Encrypted
configs prompt for their password when used. Do not put passwords or API keys
in shell commands, project files, or Git repositories.

Sync can delete destination files. Review the destination carefully.
Android shared storage must first be granted from AgentTerm's storage menu.
EOF
}

need_rclone() {
  if ! command -v rclone >/dev/null 2>&1; then
    echo "rclone is not installed. Run: agentterm-cloud setup" >&2
    exit 127
  fi
}

cmd="${1:-help}"
case "$cmd" in
  setup)
    apk add --no-cache rclone
    rclone version
    ;;
  connect|config)
    need_rclone
    exec rclone config
    ;;
  remotes|list)
    need_rclone
    exec rclone listremotes
    ;;
  ls|list-files)
    need_rclone
    [ "$#" -ge 2 ] || { echo "Usage: agentterm-cloud ls REMOTE[:PATH]" >&2; exit 2; }
    exec rclone lsf --dirs-only "$2" 
    ;;
  copy)
    need_rclone
    [ "$#" -eq 3 ] || { echo "Usage: agentterm-cloud copy SOURCE DEST" >&2; exit 2; }
    exec rclone copy "$2" "$3" --progress --create-empty-src-dirs
    ;;
  sync)
    need_rclone
    [ "$#" -eq 3 ] || { echo "Usage: agentterm-cloud sync SOURCE DEST" >&2; exit 2; }
    printf 'WARNING: sync may delete files in the destination.\nSource: %s\nDestination: %s\nType SYNC to continue: ' "$2" "$3"
    IFS= read -r answer
    [ "$answer" = "SYNC" ] || { echo "Cancelled."; exit 1; }
    exec rclone sync "$2" "$3" --progress --create-empty-src-dirs
    ;;
  mkdir)
    need_rclone
    [ "$#" -eq 2 ] || { echo "Usage: agentterm-cloud mkdir REMOTE:PATH" >&2; exit 2; }
    exec rclone mkdir "$2"
    ;;
  about)
    need_rclone
    [ "$#" -eq 2 ] || { echo "Usage: agentterm-cloud about REMOTE:" >&2; exit 2; }
    exec rclone about "$2"
    ;;
  check)
    need_rclone
    [ "$#" -eq 3 ] || { echo "Usage: agentterm-cloud check SOURCE DEST" >&2; exit 2; }
    exec rclone check "$2" "$3" --one-way
    ;;
  encrypt-config)
    need_rclone
    echo "Set a strong config password. Rclone will prompt without echoing it."
    exec rclone config password
    ;;
  help|-h|--help) usage ;;
  *)
    usage >&2
    exit 2
    ;;
esac
