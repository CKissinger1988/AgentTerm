package dev.clydevibe.env

import java.io.File

/** APT settings required for package installs inside Android's PRoot container. */
object AptConfig {
    const val PROOT_CONF = "APT::Sandbox::User \"root\";\nAPT::Sandbox::Verify \"0\";\n"
    const val POLICY_RC = "#!/bin/sh\nexit 101\n"

    /** Ubuntu Base ships with main only; desktop and developer tools need universe. */
    fun withUniverse(sources: String): String =
        sources.replace(Regex("(?m)^Components:.*"), "Components: main universe restricted multiverse")
}

/**
 * Writes the small amount of glue the Linux environment needs: DNS, fake /proc files,
 * login-shell hooks that run first-time setup, an xdg-open shim, and default tool config.
 * Files marked "managed" are rewritten on every app update; user-owned files are only
 * created if missing.
 */
object RootfsConfigurator {
    const val CONFIG_VERSION = 5

    fun apply(env: AppEnv) {
        env.tmpDir.mkdirs()
        env.fakeProc.mkdirs()
        File(env.rootfs, "usr/local/bin").mkdirs()
        File(env.rootfs, "etc/profile.d").mkdirs()
        File(env.rootfs, "root/projects").mkdirs()

        // Managed files
        write(env, "etc/hosts", "127.0.0.1 localhost\n::1 localhost ip6-localhost ip6-loopback\n")
        write(env, "etc/profile.d/00-clydevibe.sh", PROFILE_SETUP)
        write(env, "etc/profile.d/90-clydevibe-init.sh", PROFILE_INIT)
        write(env, "usr/local/bin/clydevibe-setup", SETUP_SCRIPT, executable = true)
        write(env, "usr/local/bin/clydevibe-update", UPDATE_SCRIPT, executable = true)
        write(env, "usr/local/bin/xdg-open", XDG_OPEN, executable = true)
        write(env, "usr/local/bin/clydevibe-device", DEVICE_BRIDGE, executable = true)
        write(env, "usr/local/bin/clydevibe-obd", OBD_QUERY, executable = true)
        writeAsset(env, "usr/local/bin/clydevibe-pkg", "scripts/clydevibe-pkg.sh")
        writeAsset(env, "usr/local/bin/clydevibe-tools", "scripts/clydevibe-tools.sh")
        writeAsset(env, "usr/local/bin/clydevibe-cloud", "scripts/clydevibe-cloud.sh")
        writeAsset(env, "usr/local/bin/clydevibe-git", "scripts/clydevibe-git.sh")
        writeAsset(env, "usr/local/bin/clydevibe-llm", "scripts/clydevibe-llm.sh")
        writeAsset(env, "usr/local/bin/clydevibe-mcp", "scripts/clydevibe-mcp.sh")
        writeAsset(env, "usr/local/bin/clydevibe-skill", "scripts/clydevibe-skill.sh")
        writeAsset(env, "usr/local/bin/clydevibe-test", "scripts/clydevibe-test.sh")
        writeAsset(env, "usr/local/bin/clydevibe-android", "scripts/clydevibe-android.sh")
        writeAsset(env, "usr/local/bin/clydevibe-android-app-status", "scripts/clydevibe-android-app-status.py")
        writeAsset(env, "usr/local/bin/clydevibe-usb", "scripts/clydevibe-usb.sh")
        writeAsset(env, "usr/local/share/clydevibe/android-build.yml", "scripts/android-build.yml")
        writeAsset(env, "usr/local/bin/clydevibe-plugin", "scripts/clydevibe-plugin.sh")
        writeAsset(env, "usr/local/bin/clydevibe-profile", "scripts/clydevibe-profile.sh")
        writeAsset(env, "usr/local/bin/clydevibe-profile-instructions", "scripts/clydevibe-profile-instructions.py")
        writeAsset(env, "usr/local/bin/clydevibe-handoff-snapshot", "scripts/clydevibe-handoff-snapshot.py")
        writeAsset(env, "usr/local/bin/clydevibe-provider-status", "scripts/clydevibe-provider-status.py")
        writeAsset(env, "usr/local/bin/clydevibe-desktop", "scripts/clydevibe-desktop.sh")
        writeAsset(env, "usr/local/bin/clydevibe-vnc-resize", "scripts/clydevibe-vnc-resize.py")
        writeAsset(env, "usr/local/bin/clydevibe-migrate", "scripts/clydevibe-migrate.sh")
        writeAsset(env, "usr/local/bin/clydevibe-opencode", "scripts/clydevibe-opencode.sh")

        // PRoot's unprivileged user translation breaks APT's _apt download sandbox,
        // and migrated workspaces may still lack universe or the service-start guard.
        write(env, "etc/apt/apt.conf.d/99-clydevibe-proot", AptConfig.PROOT_CONF)
        write(env, "usr/sbin/policy-rc.d", AptConfig.POLICY_RC, executable = true)
        val sources = File(env.rootfs, "etc/apt/sources.list.d/ubuntu.sources")
        if (sources.isFile) {
            val original = sources.readText()
            val updated = AptConfig.withUniverse(original)
            if (updated != original) sources.writeText(updated)
        }

        // User-owned files: create once.
        writeIfMissing(env, "root/.bashrc", BASHRC)
        writeIfMissing(env, "root/.bash_profile", "[ -f \"\$HOME/.bashrc\" ] && . \"\$HOME/.bashrc\"\n")
        writeIfMissing(env, "root/.codex/config.toml", CODEX_CONFIG)

        refreshDynamic(env)
    }

    /** Things that change between launches: DNS and the fake /proc files. */
    fun refreshDynamic(env: AppEnv) {
        File(env.rootfs, "etc").mkdirs()
        write(env, "etc/resolv.conf", env.dnsServers().joinToString("\n", postfix = "\n") { "nameserver $it" })

        env.fakeProc.mkdirs()
        val cpus = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val stat = StringBuilder("cpu  2500 0 2500 250000 0 0 0 0 0 0\n")
        for (i in 0 until cpus) stat.append("cpu$i 250 0 250 25000 0 0 0 0 0 0\n")
        stat.append("intr 0\nctxt 0\nbtime ${System.currentTimeMillis() / 1000 - 10000}\nprocesses 1\nprocs_running 1\nprocs_blocked 0\n")
        File(env.fakeProc, "stat").writeText(stat.toString())
        File(env.fakeProc, "loadavg").writeText("0.00 0.00 0.00 1/100 1\n")
        File(env.fakeProc, "uptime").writeText("10000.00 10000.00\n")
        File(env.fakeProc, "version").writeText("Linux version 6.1.0-clydevibe (proot) #1 SMP PREEMPT\n")
    }

    private fun write(env: AppEnv, rel: String, content: String, executable: Boolean = false) {
        val f = File(env.rootfs, rel)
        f.parentFile?.mkdirs()
        if (f.exists()) f.delete() // may be a symlink or read-only
        f.writeText(content)
        f.setReadable(true, false)
        if (executable) f.setExecutable(true, false)
    }

    private fun writeAsset(env: AppEnv, rel: String, assetPath: String) {
        val content = env.context.assets.open(assetPath).bufferedReader().use { it.readText() }
        write(env, rel, content, executable = true)
    }

    private fun writeIfMissing(env: AppEnv, rel: String, content: String) {
        if (!File(env.rootfs, rel).exists()) write(env, rel, content)
    }

    // ------------------------------------------------------------------------------------
    // ------------------------------------------------------------------------------------

    private val PROFILE_SETUP = """
# Managed by ClydeVibe - first-run provisioning for login shells.
export CLYDEVIBE=1
# The first-run workspace path must exist before Git or an agent starts.
mkdir -p /root/projects
_previous_state="/root/.a""genterm"
if [ -f "${'$'}_previous_state/setup.done" ] && [ ! -f /root/.clydevibe/setup.done ]; then
    mkdir -p /root/.clydevibe
    cp "${'$'}_previous_state/setup.done" /root/.clydevibe/setup.done
    [ ! -f "${'$'}_previous_state/workspace-v3.done" ] || cp "${'$'}_previous_state/workspace-v3.done" /root/.clydevibe/workspace-v3.done
fi
for old_command in /usr/local/bin/agent""term-*; do
    [ ! -e "${'$'}old_command" ] || rm -f "${'$'}old_command"
done
if [ ! -f /root/.clydevibe/setup.done ] && [ -z "${'$'}CLYDEVIBE_SETUP_RUNNING" ]; then
    export CLYDEVIBE_SETUP_RUNNING=1
    clydevibe-setup || echo "clydevibe: setup did not finish - run 'clydevibe-setup' to retry."
    unset CLYDEVIBE_SETUP_RUNNING
    if [ -f /root/.clydevibe/setup.done ] && [ -x /bin/bash ] && [ -z "${'$'}BASH_VERSION" ] && [ -z "${'$'}CLYDEVIBE_DIRECT_LAUNCH" ]; then
        export SHELL=/bin/bash
        exec /bin/bash -l
    fi
fi
# Upgrade existing developer homes as needed, preserving projects, credentials, and user configuration.
if [ -f /root/.clydevibe/setup.done ] && [ ! -f /root/.clydevibe/workspace-v4.done ] && [ -z "${'$'}CLYDEVIBE_MIGRATION_RUNNING" ]; then
    export CLYDEVIBE_MIGRATION_RUNNING=1
    clydevibe-migrate || echo "clydevibe: workspace migration failed; retry with clydevibe-migrate."
    unset CLYDEVIBE_MIGRATION_RUNNING
fi
# OpenCode 2's default managed-service port (49374) falls inside the ephemeral loopback
# port range shared with Android and other apps, so another client can hold it and make
# 'opencode' exit with EADDRINUSE. Pin ClydeVibe to a dedicated port once; keep any
# port the user chose themselves.
if [ -f /root/.clydevibe/setup.done ] && [ ! -f /root/.clydevibe/opencode-port.done ] && command -v opencode >/dev/null 2>&1; then
    if grep -q '"port"' /root/.config/opencode/service.json 2>/dev/null; then
        date > /root/.clydevibe/opencode-port.done
    elif opencode service set port 19474 >/dev/null 2>&1; then
        date > /root/.clydevibe/opencode-port.done
    fi
fi
""".trimStart()

    private val PROFILE_INIT = """
# Managed by ClydeVibe - runs the command a tab was opened with (e.g. codex).
if [ -n "${'$'}CLYDEVIBE_INIT_CMD" ] && [ -f /root/.clydevibe/setup.done ]; then
    _clydevibe_cmd="${'$'}CLYDEVIBE_INIT_CMD"
    unset CLYDEVIBE_INIT_CMD
    eval "${'$'}_clydevibe_cmd"
fi
""".trimStart()

    private val DEVICE_BRIDGE = """
#!/bin/sh
# Raw TCP bridge to one USB or Bluetooth serial/OBDII device selected in the Android app.
if ! command -v nc >/dev/null 2>&1; then
    echo "clydevibe-device: netcat is not installed; run clydevibe-setup first." >&2
    exit 127
fi
exec nc 127.0.0.1 35001
""".trimStart()

    private val OBD_QUERY = """
#!/bin/sh
# Send only standard adapter setup and the read-only supported-PID query.
exec node -e '
const net = require("net");
const socket = net.createConnection({ host: "127.0.0.1", port: 35001 });
let quiet;
socket.setTimeout(30000);
socket.on("connect", () => socket.write("ATE0\rATL0\rATSP0\r0100\r"));
socket.on("data", data => {
    process.stdout.write(data);
    clearTimeout(quiet);
    quiet = setTimeout(() => socket.end(), 2500);
});
socket.on("timeout", () => {
    console.error("\nclydevibe-obd: adapter response timed out");
    process.exitCode = 1;
    socket.destroy();
});
socket.on("error", err => {
    console.error("clydevibe-obd:", err.message);
    process.exitCode = 1;
});
'
""".trimStart()

    private val SETUP_SCRIPT = """
#!/bin/sh
# Managed by ClydeVibe. Ubuntu 24.04 LTS developer workstation provisioning.
B=${'$'}(printf '\033[1m'); N=${'$'}(printf '\033[0m')
say() { printf '%s==> %s%s\n' "${'$'}B" "${'$'}1" "${'$'}N"; }
retry() {
    n=0
    until "${'$'}@"; do
        n=${'$'}((n + 1))
        if [ "${'$'}n" -ge 3 ]; then return 1; fi
        echo "(attempt ${'$'}n failed, retrying in 3s)"; sleep 3
    done
}
set -e
say "Setting up Ubuntu 24.04 LTS developer environment"
export DEBIAN_FRONTEND=noninteractive
# PRoot cannot run systemd services; prevent package maintainer scripts starting daemons.
printf '#!/bin/sh\nexit 101\n' > /usr/sbin/policy-rc.d
chmod 755 /usr/sbin/policy-rc.d
# Ensure Universe packages used by the integrated developer toolchain are enabled.
if [ -f /etc/apt/sources.list.d/ubuntu.sources ]; then
    sed -i 's/^Components:.*/Components: main universe restricted multiverse/' /etc/apt/sources.list.d/ubuntu.sources
fi
retry apt-get update
retry apt-get upgrade -y
retry apt-get install -y --no-install-recommends bash bash-completion coreutils findutils grep less nano micro neovim tmux \
    git git-lfs gh openssh-client curl wget ripgrep fd-find fzf jq yq bat tree htop \
    ca-certificates tzdata python3 python3-pip python3-venv python3-dev build-essential clang cmake ninja-build \
    make pkg-config file zip unzip sqlite3 shellcheck shfmt netcat-openbsd gnupg
# Node 22 is required by current coding-agent CLIs; Ubuntu 24.04's stock Node is older.
install -d -m 0755 /etc/apt/keyrings
curl -fsSL https://deb.nodesource.com/gpgkey/nodesource-repo.gpg.key | gpg --dearmor --yes -o /etc/apt/keyrings/nodesource.gpg
echo "deb [arch=${'$'}(dpkg --print-architecture) signed-by=/etc/apt/keyrings/nodesource.gpg] https://deb.nodesource.com/node_22.x nodistro main" > /etc/apt/sources.list.d/nodesource.list
retry apt-get update
retry apt-get install -y nodejs
clydevibe-tools install lazygit
ln -sf /usr/bin/fdfind /usr/local/bin/fd 2>/dev/null || true
ln -sf /usr/bin/batcat /usr/local/bin/bat 2>/dev/null || true
say "Installing Codex CLI, Claude Code and OpenCode 2"
npm config set update-notifier false
npm uninstall -g opencode-ai @opencode/cli 2>/dev/null || true
retry npm install -g --no-audit --no-fund @openai/codex@latest
retry npm install -g --no-audit --no-fund @anthropic-ai/claude-code@latest
command -v claude >/dev/null 2>&1 || { echo "Claude Code verification failed" >&2; exit 1; }
# Optional providers: Ubuntu/PRoot runtime support is unverified.
# Install or missing-binary failures must not abort the existing bootstrap.
if [ "${'$'}{CLYDEVIBE_INSTALL_OPTIONAL_PROVIDERS:-0}" = 1 ]; then
    say "Optional Grok and FreeBuff CLIs (optional Linux ARM64 builds)"
    if retry npm install -g --no-audit --no-fund @xai-official/grok@1.0.122; then
        if command -v grok >/dev/null 2>&1; then
            say "Grok CLI is available"
        else
            echo "Grok CLI install finished but the grok binary is missing; optional provider skipped." >&2
        fi
    else
        echo "Grok CLI install failed; optional provider skipped. Existing bootstrap continues." >&2
    fi
    if retry npm install -g --no-audit --no-fund freebuff@0.2.40; then
        if command -v freebuff >/dev/null 2>&1; then
            say "FreeBuff CLI is available"
        else
            echo "FreeBuff CLI install finished but the freebuff binary is missing; optional provider skipped." >&2
        fi
    else
        echo "FreeBuff CLI install failed; optional provider skipped. Existing bootstrap continues." >&2
    fi
else
    say "Skipping optional Grok and FreeBuff packages"
fi
clydevibe-opencode install
mkdir -p /root/.clydevibe /root/.agents/skills /root/.config/opencode
date > /root/.clydevibe/setup.done
date > /root/.clydevibe/workspace-v4.done
say "Ubuntu workstation ready. Optional profiles: clydevibe-tools list"
say "LLM: clydevibe-llm help | MCP: clydevibe-mcp init | Skills: clydevibe-skill create NAME"
""".trimStart()

    private val UPDATE_SCRIPT = """
#!/bin/sh
# Managed by ClydeVibe: update Ubuntu packages and newer coding-agent releases.
set -e
export DEBIAN_FRONTEND=noninteractive
apt-get update
apt-get upgrade -y
npm config set update-notifier false
if command -v codex >/dev/null 2>&1 && npm list -g --depth=0 --json @openai/codex >/dev/null 2>&1; then
    installed_codex="${'$'}(npm list -g --depth=0 --json @openai/codex 2>/dev/null | node -e 'let s="";process.stdin.on("data",d=>s+=d).on("end",()=>{try{process.stdout.write(JSON.parse(s).dependencies["@openai/codex"].version)}catch{process.exit(1)}})')"
    latest_codex="${'$'}(npm view @openai/codex version 2>/dev/null || true)"
    if [ -n "${'$'}latest_codex" ] && dpkg --compare-versions "${'$'}latest_codex" gt "${'$'}installed_codex"; then
        echo "Updating Codex ${'$'}installed_codex -> ${'$'}latest_codex"
        npm install -g --no-audit --no-fund "@openai/codex@${'$'}latest_codex"
    else
        echo "Codex ${'$'}installed_codex is current; no reinstall needed."
    fi
else
    echo "Codex is not installed with npm; skipping its update."
fi
if command -v claude >/dev/null 2>&1; then
    echo "Checking Claude Code for a newer release…"
    npm install -g --no-audit --no-fund @anthropic-ai/claude-code@latest
else
    echo "Claude Code is not installed; skipping its update."
fi
if command -v opencode >/dev/null 2>&1; then
    echo "Checking OpenCode for a newer release…"
    clydevibe-opencode install
else
    echo "OpenCode is not installed; skipping its update."
fi
echo "codex:    ${'$'}(codex --version 2>/dev/null || echo '?')"
echo "opencode: ${'$'}(opencode --version 2>/dev/null || echo '?')"
""".trimStart()

    private val XDG_OPEN = """
#!/bin/sh
# Managed by ClydeVibe: asks the app to open a URL in the Android browser (the app asks you to confirm).
url="${'$'}1"
if [ -z "${'$'}url" ]; then echo "usage: xdg-open URL" >&2; exit 1; fi
case "${'$'}url" in
    http://*|https://*) ;;
    *) echo "xdg-open: only http(s) URLs are supported" >&2; exit 1 ;;
esac
case "${'$'}url" in
    *[![:print:]]*) echo "xdg-open: refusing URL with control characters" >&2; exit 1 ;;
esac
{ printf '\033]9999;open;%s\007' "${'$'}url" > /dev/tty; } 2>/dev/null || printf '\033]9999;open;%s\007' "${'$'}url" >&2
""".trimStart()

    private val BASHRC = """
# ~/.bashrc - created by ClydeVibe; yours to edit.
case ${'$'}- in *i*) ;; *) return ;; esac
export PS1='\[\e[38;5;75m\]\u@clydevibe\[\e[0m\]:\[\e[38;5;114m\]\w\[\e[0m\] \${'$'} '
alias ls='ls --color=auto'
alias ll='ls -lah --color=auto'
alias grep='grep --color=auto'
export HISTSIZE=5000
export EDITOR=nvim
[ -f /root/.clydevibe/llm.env ] && . /root/.clydevibe/llm.env
""".trimStart()

    private val CODEX_CONFIG = """
# Written once by ClydeVibe; edit freely.
# Codex's own Linux sandbox (Landlock/seccomp) cannot run inside proot, and Android already
# sandboxes this app, so it is switched off. Command approvals still follow approval_policy
# (the default asks before running commands).
sandbox_mode = "danger-full-access"
""".trimStart()
}
