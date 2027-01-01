# Remote development over SSH

ClydeVibe can open a remote Linux shell as a separate terminal session while keeping the local Ubuntu/PRoot workspace available. Remote profiles are saved locally in Android app preferences and contain only host, username, port, and remote project path.

## Setup

1. Open **Ubuntu environment & toolchains**.
2. Install the **Remote SSH** toolchain profile if the OpenSSH client is not installed.
3. Generate a key in the local Ubuntu terminal if needed:

   `ssh-keygen -t ed25519 -C clydevibe`

4. Add the public key (`~/.ssh/id_ed25519.pub`) to the remote account using the server's approved access method.
5. Save a profile with host, username, port, and an absolute remote project path, then choose **Connect SSH**.

The SSH session appears as its own terminal tab named `SSH user@host` in the **Remote** workspace. Existing local shell and agent sessions remain running. Choosing a remote profile again opens a new connection. Use **Preview push** or **Preview pull** to inspect the transfer plan in an interactive terminal. After reviewing the output, **Apply push** or **Apply pull** requires a separate confirmation.

## Security

- ClydeVibe never stores SSH passwords, private keys, or key passphrases in a remote profile.
- Private keys remain in the app's Ubuntu filesystem. Use a passphrase and keep the private key private.
- SSH uses interactive `StrictHostKeyChecking=ask`; verify the server fingerprint before accepting it.
- Key passphrases and first-connection host-key prompts are handled inside the interactive terminal.
- Host, username, port, and remote path are validated and shell-quoted before the SSH command is started.
- Remote connection profiles are stored in Android app-private preferences, not in project files or Git.
- Apply is bound to the exact dry-run command and preview session identity. The preview must finish successfully and be no more than five minutes old; changing the host, user, port, remote path, local project, direction, or options requires a new preview.
- A completed preview remains verifiable after its terminal tab closes, but a restarted/missing session, failed exit, or expired preview fails closed and cannot authorize a transfer.
- Local Ubuntu/PRoot sessions continue to work without a network connection; remote sessions require network access.

## Read-only remote browser

Choose **Browse remote** in Ubuntu environment & toolchains. It uses a separate, time-bounded SSH read runner with `BatchMode=yes`, `StrictHostKeyChecking=yes`, and no agent forwarding. First verify the host key through interactive SSH; browsing requires noninteractive key authentication and never prompts for or stores credentials. A failed connection offers the interactive SSH route.

The browser lists up to 120 regular files and directories per page, with up to five pages of a bounded 601-candidate scan (600 displayed, plus one overflow indicator). Use Browse options to search literal filename substrings (ASCII case-insensitive), navigate pages, refresh, or return to a parent. Folder searches are confined to the immediate directory. Use **Search nested folders** for a nonempty filename query up to eight levels deep (maximum 320-byte relative paths, common generated directories pruned). The same time and page limits apply. Changing the directory on the server may change page results. The browser navigates inside the configured project root, excludes symbolic links, and previews up to 16,000 bytes of UTF-8 text. After a text preview loads, a read-only gutter shows 1-based line numbers beside the displayed preview text (a trailing newline does not add a line or a blank numbered row; the separate `[Preview truncated]` notice is not numbered). Long lines scroll horizontally so the numbers stay aligned. Truncated previews note that line numbers cover only the shown prefix. **Find…** runs literal case-sensitive search only inside that loaded preview body (no new SSH read). Truncated previews are searched only within the shown prefix; results list up to 40 non-overlapping matches with line numbers and short excerpts. Tap a listed match or use **Next**/**Previous** on the search-results dialog to open the same bounded line-jump view as **Line…** for that match; from a line jump opened from search, **Next** and **Previous** wrap among the listed matches only. When additional matches exist beyond the cap, the UI states that navigation covers only the listed matches, not the whole file or unseen prefix. **Line…** jumps to one 1-based line in the same loaded preview (no new SSH read) without search-match navigation; line numbers beyond the shown prefix are rejected, and truncated previews show a notice that the jump covers only the displayed prefix. Browsing does not download into the local project or edit remote files. Manifest-based task suggestions populate the command field only; review the command before using Run remote task.

## Current boundary

The remote workbench provides SSH sessions, reviewed rsync push/pull, explicit remote tasks, bounded read-only browsing and manifest-based task suggestions. The native project editor and local build/test runner continue to operate on the selected local PRoot project. Remote editing and richer remote task orchestration remain separate work.

A successful **Retrieve file** save writes `<name>.provenance.json` beside the ignored artifact. The record names the reviewed remote path, size, SHA-256, retrieval time, and non-secret project and SSH profile bindings. It does not store the host, username, credentials, or file contents. The record is advisory: it does not authenticate the remote host beyond the existing SSH checks, and it does not prove build provenance or executable safety.

### Declared task discovery

Open a complete, non-truncated `package.json`, `Makefile`, or Gradle build file in the read-only remote browser and select **Declared tasks**. ClydeVibe suggests literal script/target names only, recognizes the allow-listed package-manager declaration, and never executes a manifest during discovery. Suggestions populate the remote command and manifest folder for review before **Run remote task**; tool availability and target validity are checked by the actual command, not inferred from static analysis.

### Guarded remote text editing

Open an existing, complete UTF-8 text preview (up to 16,000 bytes), choose **File actions → Edit remote text**, edit, and review the complete before/after contents and SHA-256 values. Before **Save remote file**, you may choose **Peer review** to hand off a single-line read-only prompt to a separate running OpenCode, Codex, or Claude Code agent session. The handoff binds the remote path and before/after digests; credential-like content, unsafe paths, or oversized prompts are refused. Back from the review returns to the editor with the replacement text. Two distinct running agent sessions are required; ClydeVibe pastes the prompt without sending Enter and records local PTY transport metadata only. Peer review is advisory: it does not save the remote file, does not prove reviewer origin or independent approval, and does not replace the explicit save confirmation. Confirm **Save remote file** to replace the file on the trusted Linux host. The host requires Python 3, a regular single-link user-owned writable file with no extended metadata, and non-symlink child directories. The writer rechecks the preview digest and file identity, preserves ordinary permission bits and group, and uses a private same-directory temporary file plus atomic rename. A cooperative lock protects overlapping ClydeVibe edits, but other processes may ignore locks: do not edit the same file concurrently. An interrupted connection can leave an unconfirmed save; reopen to verify before retrying. No auto-retry, new files, delete or rename operations are supported. Sensitive filename patterns are excluded. Replacement text is streamed as SSH stdin, but its encoded form is temporarily present in the local command process; do not use this editor for credentials.
Open an existing, complete UTF-8 text preview (up to 16,000 bytes), choose **File actions → Edit remote text**, edit, and review the complete before/after contents and SHA-256 values. Confirm **Save remote file** to replace the file on the trusted Linux host. The host requires Python 3, a regular single-link user-owned writable file with no extended metadata, and non-symlink child directories. The writer rechecks the preview digest and file identity, preserves ordinary permission bits and group, and uses a private same-directory temporary file plus atomic rename. A cooperative lock protects overlapping ClydeVibe edits, but other processes may ignore locks: do not edit the same file concurrently. An interrupted connection can leave an unconfirmed save; reopen to verify before retrying. No auto-retry, new files, delete or rename operations are supported. Sensitive filename patterns are excluded. Replacement text is streamed as SSH stdin, but its encoded form is temporarily present in the local command process; do not use this editor for credentials.

### Encrypted SSH task recipes, rebind, and copy

Saved remote task recipes store two to five reviewed commands per canonical local project in Android Keystore AES-GCM ciphertext bound to the recipe id, recipe name, canonical project path, and nonsecret SSH profile identity (host, user, port, remote path). Saving or loading never runs a remote command by itself. **Load and review** still decrypts only after explicit user action and keeps the existing per-step approval gate.

When a recipe’s SSH profile binding no longer matches the current form, ClydeVibe still fails closed on load and offers **Review and rebind** for the same local project. Rebind decrypts with the stored bindings, shows the command list plus the destination local project path and SSH profile display name, host identity, and remote path, requires a second explicit confirmation, revalidates project and profile identity immediately before writing, and writes a new encrypted record before removing the stale recipe from the same project store. A failed write leaves the source recipe unchanged.

When the recipe already matches the current SSH profile, **Copy to another project** decrypts on demand, requires an absolute path to an existing canonical directory under the Ubuntu rootfs (symbolic-link project roots are rejected), shows the same review surface, and writes a new encrypted recipe bound to the destination project and the current SSH profile without removing the source. Copy refuses malformed destination stores, duplicate names, or projects that already contain 20 recipes. Immediately before writing, ClydeVibe re-reads the source recipe and refuses the write if the stored record or reviewed commands changed.

Rebind and copy do not start SSH, do not replay a saved sequence, do not store passwords or private keys, and do not export recipes for use on another device.
