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
    # ELF e_machine is a 16-bit little-endian field at byte offset 18.
    od -An -tu1 -j18 -N2 "$BINARY" | awk '{ printf "%d", $1 + 256 * $2 }'
}

verify() {
    [ -f "$BINARY" ] || fail "OpenCode binary not found at $BINARY"
    [ -x "$BINARY" ] || fail "OpenCode binary is not executable at $BINARY"
    expected="$(expected_machine)"
    actual="$(machine)"
    [ "$actual" = "$expected" ] || fail "OpenCode architecture mismatch: expected ELF machine $expected for $(uname -m), found $actual. Remove $BINARY and reinstall."
    version="$("$BINARY" --version 2>/dev/null || true)"
    printf '%s\n' "$version" | grep -Eq '(^|[[:space:]])v?2\.' ||
        fail "OpenCode is not v2 (reported: ${version:-unknown}). Run clydevibe-opencode install."
    say "OpenCode ${version:-v2} verified for $(uname -m)."
}

install() {
    expected="$(expected_machine)"
    installer="$(mktemp "$TMP_DIR/clydevibe-opencode-installer.XXXXXX")"
    trap 'rm -f "$installer"' EXIT HUP INT TERM

    attempt=1
    while :; do
        if curl -fsSL "$INSTALL_URL" -o "$installer" && [ -s "$installer" ]; then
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
        if bash "$installer" --no-modify-path; then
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
