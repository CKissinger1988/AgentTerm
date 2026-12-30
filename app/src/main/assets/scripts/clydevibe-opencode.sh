#!/bin/sh
# Managed OpenCode v2 installer/verifier for the Ubuntu/PRoot workstation.
# Separates installer download from execution, retries transient network failures,
# and verifies both the v2 CLI version and the native ELF architecture.
set -eu

INSTALL_URL="${CLYDEVIBE_OPENCODE_INSTALL_URL:-https://opencode.ai/v2/install}"
BIN_DIR="${CLYDEVIBE_OPENCODE_BIN_DIR:-$HOME/.opencode/bin}"
BINARY="$BIN_DIR/opencode"
MAX_ATTEMPTS="${CLYDEVIBE_OPENCODE_ATTEMPTS:-3}"
RETRY_DELAY="${CLYDEVIBE_OPENCODE_RETRY_DELAY:-3}"
TMP_DIR="${TMPDIR:-/tmp}"

say() { printf '==> %s\n' "$*"; }
fail() { printf 'clydevibe-opencode: %s\n' "$*" >&2; exit 1; }

expected_machine() {
    case "$(uname -m)" in
        aarch64|arm64) printf '183' ;;   # EM_AARCH64
        x86_64|amd64)  printf '62' ;;    # EM_X86_64
        *) fail "Unsupported architecture: $(uname -m)" ;;
    esac
}

machine() {
    # Validate ELF64 little-endian magic/class/data and machine before execution.
    od -An -v -tu1 -N20 "$BINARY" | awk '
      { for (i=1; i<=NF; i++) b[++n]=$i }
      END {
        if (n != 20 || b[1] != 127 || b[2] != 69 || b[3] != 76 ||
            b[4] != 70 || b[5] != 2 || b[6] != 1 || b[7] != 1) exit 1
        printf "%d", b[19] + 256 * b[20]
      }'
}

verify() {
    [ -f "$BINARY" ] || fail "OpenCode binary not found at $BINARY"
    [ -x "$BINARY" ] || fail "OpenCode binary is not executable at $BINARY"
    expected="$(expected_machine)"
    actual="$(machine)" || fail "OpenCode is not a valid ELF64 little-endian executable."
    [ "$actual" = "$expected" ] || fail "OpenCode architecture mismatch: expected ELF machine $expected for $(uname -m), found $actual. Remove $BINARY and reinstall."
    version="$(timeout 20 "$BINARY" --version 2>/dev/null)" || fail "OpenCode failed to execute its version check."
    printf '%s\n' "$version" | grep -Eq '^(opencode[[:blank:]]+)?v?2\.[0-9]+\.[0-9]+([+-][0-9A-Za-z.-]+)?$' ||
        fail "OpenCode is not v2 (reported: ${version:-unknown}). Run clydevibe-opencode install."
    resolved="$(command -v opencode || true)"
    if [ -n "$resolved" ] && [ "$(readlink -f "$resolved")" != "$(readlink -f "$BINARY")" ]; then
        fail "PATH resolves a different OpenCode ($resolved). Put $BIN_DIR first in PATH and verify again."
    fi
    say "OpenCode ${version:-v2} verified for $(uname -m)."
}

install() {
    case "$MAX_ATTEMPTS" in ''|*[!0-9]*|0*) fail "Invalid retry count" ;; esac
    case "$RETRY_DELAY" in ''|*[!0-9]*) fail "Invalid retry delay" ;; esac
    [ "$MAX_ATTEMPTS" -le 5 ] && [ "$RETRY_DELAY" -le 60 ] || fail "Retry settings are outside supported bounds"
    expected="$(expected_machine)"
    installer="$(mktemp "$TMP_DIR/clydevibe-opencode-installer.XXXXXX")"
    trap 'rm -f "$installer"' EXIT HUP INT TERM

    attempt=1
    while :; do
        if curl -fsSL --connect-timeout 15 --max-time 120 "$INSTALL_URL" -o "$installer" && [ -s "$installer" ]; then
            break
        fi
        if [ "$attempt" -ge "$MAX_ATTEMPTS" ]; then
            fail "Could not download the OpenCode v2 installer from $INSTALL_URL after $MAX_ATTEMPTS attempts. Check network/DNS and run clydevibe-opencode install."
        fi
        printf 'OpenCode installer download failed (attempt %d/%d); retrying in %ss\n' "$attempt" "$MAX_ATTEMPTS" "$RETRY_DELAY"
        sleep "$RETRY_DELAY"
        attempt=$((attempt + 1))
    done

    attempt=1
    while :; do
        if timeout -k 10 600 bash "$installer" --no-modify-path; then
            break
        fi
        if [ "$attempt" -ge "$MAX_ATTEMPTS" ]; then
            fail "OpenCode v2 installer failed after $MAX_ATTEMPTS attempts (url=$INSTALL_URL, $(uname -m)). Inspect the installer output above and run clydevibe-opencode install."
        fi
        printf 'OpenCode installer execution failed (attempt %d/%d); retrying in %ss\n' "$attempt" "$MAX_ATTEMPTS" "$RETRY_DELAY"
        sleep "$RETRY_DELAY"
        attempt=$((attempt + 1))
    done

    [ "$expected" = "$(expected_machine)" ] || fail "Architecture changed during installation."
    verify
}

case "${1:-install}" in
    install|upgrade) install ;;
    verify) verify ;;
    help|-h|--help)
        sed -n '2,5p' "$0"
        echo "Usage: clydevibe-opencode [install|upgrade|verify]"
        ;;
    *) fail "Usage: clydevibe-opencode [install|upgrade|verify]" ;;
esac
