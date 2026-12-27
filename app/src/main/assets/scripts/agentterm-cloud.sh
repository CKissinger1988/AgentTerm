#!/bin/sh
# AgentTerm cloud storage helper backed by rclone.
# Credentials remain in rclone's private config under /root/.config/rclone.
set -eu

usage() {
  cat <<'EOF'
AgentTerm Cloud Storage

  agentterm-cloud wizard                  Guided first-time setup and connection test
  agentterm-cloud setup                   Install/update rclone
  agentterm-cloud connect                 Add or edit a cloud connection
  agentterm-cloud remotes                 List saved connections
  agentterm-cloud status                  Check saved connections
  agentterm-cloud ls REMOTE[:PATH]        List files and folders
  agentterm-cloud backup REMOTE[:PATH]    Copy the current project to cloud storage
  agentterm-cloud restore REMOTE[:PATH]   Copy cloud files into the current folder
  agentterm-cloud copy SOURCE DEST        Copy files (local or cloud)
  agentterm-cloud sync SOURCE DEST        Mirror source to destination (asks first)
  agentterm-cloud mkdir REMOTE:PATH       Create a cloud folder
  agentterm-cloud about REMOTE:           Show storage quota when supported
  agentterm-cloud check SOURCE DEST       Compare source and destination
  agentterm-cloud encrypt-config          Set/change the rclone config password

The wizard uses rclone's secure interactive provider setup. It supports Google
Drive, OneDrive, Dropbox, S3, Backblaze B2, WebDAV, SFTP and other rclone backends.
EOF
}

install_rclone() {
  if ! command -v rclone >/dev/null 2>&1; then
    echo "Installing cloud storage support..."
    agentterm-pkg install rclone
  fi
  command -v rclone >/dev/null 2>&1 || { echo "rclone installation failed." >&2; exit 1; }
}

need_rclone() {
  command -v rclone >/dev/null 2>&1 || {
    echo "Cloud tools are not installed. Run: agentterm-cloud setup" >&2
    exit 127
  }
}

wizard() {
  install_rclone
  echo
  echo "AGENTTERM CLOUD SETUP"
  echo "1. Choose 'n' to create a new remote in the rclone menu."
  echo "2. Enter a short name such as drive, work or backup."
  echo "3. Select your provider and follow its authorization prompts."
  echo "4. For Google Drive/OneDrive/Dropbox, complete the browser sign-in."
  echo "5. Return here after rclone saves the connection."
  echo
  rclone config
  echo
  echo "Saved cloud connections:"
  rclone listremotes
  printf "Remote name to test (without trailing colon; blank to finish): "
  IFS= read -r remote
  [ -n "$remote" ] || { echo "Setup saved. Run 'agentterm-cloud wizard' later to test or back up a project."; return; }
  remote=$(printf '%s' "$remote" | sed 's/:$//')
  case "$remote" in *[!A-Za-z0-9_.-]*|'') echo "Invalid remote name."; return 2 ;; esac
  echo "Checking $remote..."
  rclone lsd "$remote:"
  printf "Back up the current project to $remote now? [y/N] "
  IFS= read -r answer
  case "$answer" in
    y|Y|yes|YES)
      default_folder="AgentTerm/$(basename "$PWD")"
      printf "Cloud folder [%s]: " "$default_folder"
      IFS= read -r folder
      [ -n "$folder" ] || folder="$default_folder"
      echo "Copying project files. Existing cloud files are not deleted."
      rclone copy "$PWD" "$remote:$folder" --progress --create-empty-src-dirs
      ;;
    *) echo "Connection verified. Back up any project with: agentterm-cloud backup $remote:Backups/PROJECT" ;;
  esac
}

cmd="${1:-help}"
case "$cmd" in
  setup)
    agentterm-pkg install rclone
    rclone version
    ;;
  wizard) wizard ;;
  connect|config)
    install_rclone
    exec rclone config
    ;;
  remotes|list)
    need_rclone
    exec rclone listremotes
    ;;
  status)
    need_rclone
    echo "rclone: $(rclone version | head -n 1)"
    echo "Config: $(rclone config file | tail -n 1)"
    echo "Connections:"
    rclone listremotes
    ;;
  ls|list-files)
    need_rclone
    [ "$#" -ge 2 ] || { echo "Usage: agentterm-cloud ls REMOTE[:PATH]" >&2; exit 2; }
    exec rclone lsf "$2"
    ;;
  backup)
    need_rclone
    [ "$#" -eq 2 ] || { echo "Usage: agentterm-cloud backup REMOTE[:PATH]" >&2; exit 2; }
    echo "Copying current project: $PWD -> $2"
    echo "This does not delete files from the cloud destination."
    exec rclone copy "$PWD" "$2" --progress --create-empty-src-dirs
    ;;
  restore)
    need_rclone
    [ "$#" -eq 2 ] || { echo "Usage: agentterm-cloud restore REMOTE[:PATH]" >&2; exit 2; }
    echo "Copying cloud files into $PWD. Same-named local files may be overwritten; no local files are deleted."
    printf "Type RESTORE to continue: "
    IFS= read -r answer
    [ "$answer" = "RESTORE" ] || { echo "Cancelled."; exit 1; }
    exec rclone copy "$2" "$PWD" --progress --create-empty-src-dirs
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
