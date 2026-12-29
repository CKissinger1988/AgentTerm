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

## Current boundary

This feature provides a secure, independently managed remote SSH terminal and saved connection profiles. The project editor, local build/test runner, and local file browser still operate on the selected local PRoot project; remote file browsing, remote build orchestration, and bidirectional project synchronization are separate roadmap work and are not implied by an SSH shell connection.
