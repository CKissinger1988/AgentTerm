#!/bin/sh
# Deterministically replace legacy OpenCode v1 and provision the v2 CLI.
set -eu
cmd="${1:-install}"
case "$cmd" in install|verify) ;; *) echo "Usage: agentterm-opencode install|verify" >&2; exit 2;; esac
npm config set ignore-scripts false
npm config set update-notifier false
if [ "$cmd" = install ]; then
  npm uninstall -g opencode-ai @opencode/cli >/dev/null 2>&1 || true
  prefix="$(npm prefix -g)"
  rm -f "$prefix/bin/opencode" "$prefix/bin/opencode-ai"
  npm install -g --ignore-scripts=false --no-audit --no-fund '@opencode/cli@^2.0.0'
  package_root="$(npm root -g)/@opencode/cli"
  postinstall="$package_root/postinstall.mjs"
  if [ ! -f "$postinstall" ]; then
    echo "OpenCode v2 package is incomplete: missing $postinstall" >&2
    exit 1
  fi
  node "$postinstall"
  hash -r 2>/dev/null || true
fi
package_root="$(npm root -g)/@opencode/cli"
[ -d "$package_root" ] || { echo "OpenCode v2 package is not installed" >&2; exit 1; }
version="$(node -p "require('$package_root/package.json').version")"
case "$version" in 2.*) ;; *) echo "Expected @opencode/cli v2, found $version" >&2; exit 1;; esac
binary="$(command -v opencode || true)"
[ -n "$binary" ] || { echo "OpenCode executable was not linked by its installer" >&2; exit 1; }
actual="$(opencode --version 2>&1)" || { echo "OpenCode launch failed: $actual" >&2; exit 1; }
printf '%s\n' "$actual" | grep -Eq '(^|[^0-9])2\.' || {
  echo "OpenCode executable is not v2 (package $version, binary $binary): $actual" >&2
  exit 1
}
echo "OpenCode v2 verified: package $version; $binary; $actual"
