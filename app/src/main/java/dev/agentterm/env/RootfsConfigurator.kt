package dev.agentterm.env

import java.io.File

/**
 * Writes the small amount of glue the Linux environment needs: DNS, fake /proc files,
 * login-shell hooks that run first-time setup, an xdg-open shim, and default tool config.
 * Files marked "managed" are rewritten on every app update; user-owned files are only
 * created if missing.
 */
object RootfsConfigurator {
    const val CONFIG_VERSION = 1

    fun apply(env: AppEnv) {
        env.tmpDir.mkdirs()
        env.fakeProc.mkdirs()
        File(env.rootfs, "usr/local/bin").mkdirs()
        File(env.rootfs, "etc/profile.d").mkdirs()
        File(env.rootfs, "root").mkdirs()

        // Managed files
        write(env, "etc/hosts", "127.0.0.1 localhost\n::1 localhost ip6-localhost ip6-loopback\n")
        write(env, "etc/profile.d/00-agentterm.sh", PROFILE_SETUP)
        write(env, "etc/profile.d/90-agentterm-init.sh", PROFILE_INIT)
        write(env, "usr/local/bin/agentterm-setup", SETUP_SCRIPT, executable = true)
        write(env, "usr/local/bin/agentterm-update", UPDATE_SCRIPT, executable = true)
        write(env, "usr/local/bin/xdg-open", XDG_OPEN, executable = true)
        write(env, "usr/local/bin/agentterm-device", DEVICE_BRIDGE, executable = true)
        write(env, "usr/local/bin/agentterm-obd", OBD_QUERY, executable = true)
        writeAsset(env, "usr/local/bin/agentterm-tools", "scripts/agentterm-tools.sh")
        writeAsset(env, "usr/local/bin/agentterm-llm", "scripts/agentterm-llm.sh")
        writeAsset(env, "usr/local/bin/agentterm-mcp", "scripts/agentterm-mcp.sh")
        writeAsset(env, "usr/local/bin/agentterm-skill", "scripts/agentterm-skill.sh")
        writeAsset(env, "usr/local/bin/agentterm-migrate", "scripts/agentterm-migrate.sh")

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
        File(env.fakeProc, "version").writeText("Linux version 6.1.0-agentterm (proot) #1 SMP PREEMPT\n")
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

    private val PROFILE_SETUP = """
# Managed by AgentTerm - first-run provisioning for login shells.
export AGENTTERM=1
if [ ! -f /root/.agentterm/setup.done ] && [ -z "${'$'}AGENTTERM_SETUP_RUNNING" ]; then
    export AGENTTERM_SETUP_RUNNING=1
    agentterm-setup || echo "agentterm: setup did not finish - run 'agentterm-setup' to retry."
    unset AGENTTERM_SETUP_RUNNING
    if [ -f /root/.agentterm/setup.done ] && [ -x /bin/bash ] && [ -z "${'$'}BASH_VERSION" ]; then
        export SHELL=/bin/bash
        exec /bin/bash -l
    fi
fi
# Upgrade existing Alpine homes once, without touching projects, credentials, or rootfs data.
if [ -f /root/.agentterm/setup.done ] && [ ! -f /root/.agentterm/workspace-v1.done ] && [ -z "${'$'}AGENTTERM_MIGRATION_RUNNING" ]; then
    export AGENTTERM_MIGRATION_RUNNING=1
    agentterm-migrate || echo "agentterm: workspace migration failed; retry with 'agentterm-migrate'."
    unset AGENTTERM_MIGRATION_RUNNING
fi
""".trimStart()

    private val PROFILE_INIT = """
# Managed by AgentTerm - runs the command a tab was opened with (e.g. codex).
if [ -n "${'$'}AGENTTERM_INIT_CMD" ] && [ -f /root/.agentterm/setup.done ]; then
    _agentterm_cmd="${'$'}AGENTTERM_INIT_CMD"
    unset AGENTTERM_INIT_CMD
    eval "${'$'}_agentterm_cmd"
fi
""".trimStart()

    private val DEVICE_BRIDGE = """
#!/bin/sh
# Raw TCP bridge to one USB or Bluetooth serial/OBDII device selected in the Android app.
if ! command -v nc >/dev/null 2>&1; then
    echo "agentterm-device: netcat is not installed; run agentterm-setup first." >&2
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
    console.error("\nagentterm-obd: adapter response timed out");
    process.exitCode = 1;
    socket.destroy();
});
socket.on("error", err => {
    console.error("agentterm-obd:", err.message);
    process.exitCode = 1;
});
'
""".trimStart()

    private val SETUP_SCRIPT = """
#!/bin/sh
# Managed by AgentTerm. Base workstation provisioning; optional packs remain opt-in.
B=$(printf '\033[1m'); N=$(printf '\033[0m')
say() { printf '%s==> %s%s\n' "${'$'}B" "${'$'}1" "${'$'}N"; }
retry() {
    n=0
    until "${'$'}@"; do
        n=$((n + 1))
        if [ "${'$'}n" -ge 3 ]; then return 1; fi
        echo "(attempt ${'$'}n failed, retrying in 3s)"; sleep 3
    done
}
say "Setting up AgentTerm's mobile development environment"
set -e
retry apk update
retry apk upgrade --available
retry apk add --no-cache bash bash-completion coreutils findutils grep less nano micro neovim tmux \
    git git-lfs github-cli lazygit openssh-client curl wget ripgrep fd fzf jq yq bat tree htop \
    ca-certificates tzdata nodejs npm python3 py3-pip py3-virtualenv \
    build-base clang cmake ninja make pkgconf file zip unzip sqlite \
    shellcheck shfmt netcat-openbsd
say "Installing Codex CLI and OpenCode 2"
npm config set update-notifier false
retry npm install -g --no-audit --no-fund @openai/codex @opencode/cli@^2.0.0
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
mkdir -p /root/.agentterm /root/.agents/skills /root/.config/opencode
date > /root/.agentterm/setup.done
date > /root/.agentterm/workspace-v1.done
say "Base workstation ready. Optional profiles: agentterm-tools list"
say "LLM: agentterm-llm help | MCP: agentterm-mcp init | Skills: agentterm-skill create NAME"
""".trimStart()

    private val UPDATE_SCRIPT = """
#!/bin/sh
# Managed by AgentTerm: update Alpine packages and supported coding agents.
set -e
npm config set update-notifier false
apk update
apk upgrade --available
npm uninstall -g opencode-ai 2>/dev/null || true
npm install -g --no-audit --no-fund @openai/codex@latest @opencode/cli@latest
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
echo "codex:    $(codex --version 2>/dev/null || echo '?')"
echo "opencode: $(opencode --version 2>/dev/null || echo '?')"
""".trimStart()

    private val XDG_OPEN = """
#!/bin/sh
# Managed by AgentTerm: asks the app to open a URL in the Android browser (the app asks you to confirm).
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
# ~/.bashrc - created by AgentTerm; yours to edit.
case ${'$'}- in *i*) ;; *) return ;; esac
export PS1='\[\e[38;5;75m\]\u@agentterm\[\e[0m\]:\[\e[38;5;114m\]\w\[\e[0m\] \${'$'} '
alias ls='ls --color=auto'
alias ll='ls -lah --color=auto'
alias grep='grep --color=auto'
export HISTSIZE=5000
export EDITOR=nvim
[ -f /root/.agentterm/llm.env ] && . /root/.agentterm/llm.env
""".trimStart()

    private val CODEX_CONFIG = """
# Written once by AgentTerm; edit freely.
# Codex's own Linux sandbox (Landlock/seccomp) cannot run inside proot, and Android already
# sandboxes this app, so it is switched off. Command approvals still follow approval_policy
# (the default asks before running commands).
sandbox_mode = "danger-full-access"
""".trimStart()
}}B" "$1" "$N"; }
retry() {
    n=0
    until "$@"; do
        n=$((n + 1))
        if [ "$n" -ge 3 ]; then return 1; fi
        echo "(attempt $n failed, retrying in 3s)"; sleep 3
    done
}
say "Setting up AgentTerm's mobile development environment"
set -e
retry apk update
retry apk upgrade --available
retry apk add --no-cache bash bash-completion coreutils findutils grep less nano micro neovim tmux \
    git git-lfs github-cli lazygit openssh-client curl wget ripgrep fd fzf jq yq bat tree htop \
    ca-certificates tzdata nodejs npm python3 py3-pip py3-virtualenv \
    build-base clang cmake ninja make pkgconf file zip unzip sqlite \
    shellcheck shfmt netcat-openbsd
say "Installing Codex CLI and OpenCode 2"
npm config set update-notifier false
retry npm install -g --no-audit --no-fund @openai/codex @opencode/cli@^2.0.0
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
mkdir -p /root/.agentterm /root/.agents/skills /root/.config/opencode
date > /root/.agentterm/setup.done
date > /root/.agentterm/workspace-v1.done
say "Base workstation ready. Optional profiles: agentterm-tools list"
say "LLM: agentterm-llm help | MCP: agentterm-mcp init | Skills: agentterm-skill create NAME"
""".trimStart()

    private val UPDATE_SCRIPT = """
#!/bin/sh
# Managed by AgentTerm: update Alpine packages and supported coding agents.
set -e
npm config set update-notifier false
apk update
apk upgrade --available
npm uninstall -g opencode-ai 2>/dev/null || true
npm install -g --no-audit --no-fund @openai/codex@latest @opencode/cli@latest
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
echo "codex:    $(codex --version 2>/dev/null || echo '?')"
echo "opencode: $(opencode --version 2>/dev/null || echo '?')"
""".trimStart()

    private val XDG_OPEN = """
#!/bin/sh
# Managed by AgentTerm: asks the app to open a URL in the Android browser (the app asks you to confirm).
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
# ~/.bashrc - created by AgentTerm; yours to edit.
case ${'$'}- in *i*) ;; *) return ;; esac
export PS1='\[\e[38;5;75m\]\u@agentterm\[\e[0m\]:\[\e[38;5;114m\]\w\[\e[0m\] \${'$'} '
alias ls='ls --color=auto'
alias ll='ls -lah --color=auto'
alias grep='grep --color=auto'
export HISTSIZE=5000
export EDITOR=nvim
[ -f /root/.agentterm/llm.env ] && . /root/.agentterm/llm.env
""".trimStart()

    private val CODEX_CONFIG = """
# Written once by AgentTerm; edit freely.
# Codex's own Linux sandbox (Landlock/seccomp) cannot run inside proot, and Android already
# sandboxes this app, so it is switched off. Command approvals still follow approval_policy
# (the default asks before running commands).
sandbox_mode = "danger-full-access"
""".trimStart()
}}N"; }
retry() {
    n=0
    until "$@"; do
        n=$((n + 1))
        if [ "$n" -ge 3 ]; then return 1; fi
        echo "(attempt $n failed, retrying in 3s)"; sleep 3
    done
}
say "Setting up AgentTerm's mobile development environment"
set -e
retry apk update
retry apk upgrade --available
retry apk add --no-cache bash bash-completion coreutils findutils grep less nano micro neovim tmux \
    git git-lfs github-cli lazygit openssh-client curl wget ripgrep fd fzf jq yq bat tree htop \
    ca-certificates tzdata nodejs npm python3 py3-pip py3-virtualenv \
    build-base clang cmake ninja make pkgconf file zip unzip sqlite \
    shellcheck shfmt netcat-openbsd
say "Installing Codex CLI and OpenCode 2"
npm config set update-notifier false
retry npm install -g --no-audit --no-fund @openai/codex @opencode/cli@^2.0.0
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
mkdir -p /root/.agentterm /root/.agents/skills /root/.config/opencode
date > /root/.agentterm/setup.done
date > /root/.agentterm/workspace-v1.done
say "Base workstation ready. Optional profiles: agentterm-tools list"
say "LLM: agentterm-llm help | MCP: agentterm-mcp init | Skills: agentterm-skill create NAME"
""".trimStart()

    private val UPDATE_SCRIPT = """
#!/bin/sh
# Managed by AgentTerm: update Alpine packages and supported coding agents.
set -e
npm config set update-notifier false
apk update
apk upgrade --available
npm uninstall -g opencode-ai 2>/dev/null || true
npm install -g --no-audit --no-fund @openai/codex@latest @opencode/cli@latest
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
echo "codex:    $(codex --version 2>/dev/null || echo '?')"
echo "opencode: $(opencode --version 2>/dev/null || echo '?')"
""".trimStart()

    private val XDG_OPEN = """
#!/bin/sh
# Managed by AgentTerm: asks the app to open a URL in the Android browser (the app asks you to confirm).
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
# ~/.bashrc - created by AgentTerm; yours to edit.
case ${'$'}- in *i*) ;; *) return ;; esac
export PS1='\[\e[38;5;75m\]\u@agentterm\[\e[0m\]:\[\e[38;5;114m\]\w\[\e[0m\] \${'$'} '
alias ls='ls --color=auto'
alias ll='ls -lah --color=auto'
alias grep='grep --color=auto'
export HISTSIZE=5000
export EDITOR=nvim
[ -f /root/.agentterm/llm.env ] && . /root/.agentterm/llm.env
""".trimStart()

    private val CODEX_CONFIG = """
# Written once by AgentTerm; edit freely.
# Codex's own Linux sandbox (Landlock/seccomp) cannot run inside proot, and Android already
# sandboxes this app, so it is switched off. Command approvals still follow approval_policy
# (the default asks before running commands).
sandbox_mode = "danger-full-access"
""".trimStart()
}}B" "$1" "$N"; }
retry() {
    n=0
    until "$@"; do
        n=$((n + 1))
        if [ "$n" -ge 3 ]; then return 1; fi
        echo "(attempt $n failed, retrying in 3s)"; sleep 3
    done
}
say "Setting up AgentTerm's mobile development environment"
set -e
retry apk update
retry apk upgrade --available
retry apk add --no-cache bash bash-completion coreutils findutils grep less nano micro neovim tmux \
    git git-lfs github-cli lazygit openssh-client curl wget ripgrep fd fzf jq yq bat tree htop \
    ca-certificates tzdata nodejs npm python3 py3-pip py3-virtualenv \
    build-base clang cmake ninja make pkgconf file zip unzip sqlite \
    shellcheck shfmt netcat-openbsd
say "Installing Codex CLI and OpenCode 2"
npm config set update-notifier false
retry npm install -g --no-audit --no-fund @openai/codex @opencode/cli@^2.0.0
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
mkdir -p /root/.agentterm /root/.agents/skills /root/.config/opencode
date > /root/.agentterm/setup.done
date > /root/.agentterm/workspace-v1.done
say "Base workstation ready. Optional profiles: agentterm-tools list"
say "LLM: agentterm-llm help | MCP: agentterm-mcp init | Skills: agentterm-skill create NAME"
""".trimStart()

    private val UPDATE_SCRIPT = """
#!/bin/sh
# Managed by AgentTerm: update Alpine packages and supported coding agents.
set -e
npm config set update-notifier false
apk update
apk upgrade --available
npm uninstall -g opencode-ai 2>/dev/null || true
npm install -g --no-audit --no-fund @openai/codex@latest @opencode/cli@latest
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
echo "codex:    $(codex --version 2>/dev/null || echo '?')"
echo "opencode: $(opencode --version 2>/dev/null || echo '?')"
""".trimStart()

    private val XDG_OPEN = """
#!/bin/sh
# Managed by AgentTerm: asks the app to open a URL in the Android browser (the app asks you to confirm).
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
# ~/.bashrc - created by AgentTerm; yours to edit.
case ${'$'}- in *i*) ;; *) return ;; esac
export PS1='\[\e[38;5;75m\]\u@agentterm\[\e[0m\]:\[\e[38;5;114m\]\w\[\e[0m\] \${'$'} '
alias ls='ls --color=auto'
alias ll='ls -lah --color=auto'
alias grep='grep --color=auto'
export HISTSIZE=5000
export EDITOR=nvim
[ -f /root/.agentterm/llm.env ] && . /root/.agentterm/llm.env
""".trimStart()

    private val CODEX_CONFIG = """
# Written once by AgentTerm; edit freely.
# Codex's own Linux sandbox (Landlock/seccomp) cannot run inside proot, and Android already
# sandboxes this app, so it is switched off. Command approvals still follow approval_policy
# (the default asks before running commands).
sandbox_mode = "danger-full-access"
""".trimStart()
}}@"; do
        n=$((n + 1))
        if [ "$n" -ge 3 ]; then return 1; fi
        echo "(attempt $n failed, retrying in 3s)"; sleep 3
    done
}
say "Setting up AgentTerm's mobile development environment"
set -e
retry apk update
retry apk upgrade --available
retry apk add --no-cache bash bash-completion coreutils findutils grep less nano micro neovim tmux \
    git git-lfs github-cli lazygit openssh-client curl wget ripgrep fd fzf jq yq bat tree htop \
    ca-certificates tzdata nodejs npm python3 py3-pip py3-virtualenv \
    build-base clang cmake ninja make pkgconf file zip unzip sqlite \
    shellcheck shfmt netcat-openbsd
say "Installing Codex CLI and OpenCode 2"
npm config set update-notifier false
retry npm install -g --no-audit --no-fund @openai/codex @opencode/cli@^2.0.0
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
mkdir -p /root/.agentterm /root/.agents/skills /root/.config/opencode
date > /root/.agentterm/setup.done
date > /root/.agentterm/workspace-v1.done
say "Base workstation ready. Optional profiles: agentterm-tools list"
say "LLM: agentterm-llm help | MCP: agentterm-mcp init | Skills: agentterm-skill create NAME"
""".trimStart()

    private val UPDATE_SCRIPT = """
#!/bin/sh
# Managed by AgentTerm: update Alpine packages and supported coding agents.
set -e
npm config set update-notifier false
apk update
apk upgrade --available
npm uninstall -g opencode-ai 2>/dev/null || true
npm install -g --no-audit --no-fund @openai/codex@latest @opencode/cli@latest
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
echo "codex:    $(codex --version 2>/dev/null || echo '?')"
echo "opencode: $(opencode --version 2>/dev/null || echo '?')"
""".trimStart()

    private val XDG_OPEN = """
#!/bin/sh
# Managed by AgentTerm: asks the app to open a URL in the Android browser (the app asks you to confirm).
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
# ~/.bashrc - created by AgentTerm; yours to edit.
case ${'$'}- in *i*) ;; *) return ;; esac
export PS1='\[\e[38;5;75m\]\u@agentterm\[\e[0m\]:\[\e[38;5;114m\]\w\[\e[0m\] \${'$'} '
alias ls='ls --color=auto'
alias ll='ls -lah --color=auto'
alias grep='grep --color=auto'
export HISTSIZE=5000
export EDITOR=nvim
[ -f /root/.agentterm/llm.env ] && . /root/.agentterm/llm.env
""".trimStart()

    private val CODEX_CONFIG = """
# Written once by AgentTerm; edit freely.
# Codex's own Linux sandbox (Landlock/seccomp) cannot run inside proot, and Android already
# sandboxes this app, so it is switched off. Command approvals still follow approval_policy
# (the default asks before running commands).
sandbox_mode = "danger-full-access"
""".trimStart()
}}B" "$1" "$N"; }
retry() {
    n=0
    until "$@"; do
        n=$((n + 1))
        if [ "$n" -ge 3 ]; then return 1; fi
        echo "(attempt $n failed, retrying in 3s)"; sleep 3
    done
}
say "Setting up AgentTerm's mobile development environment"
set -e
retry apk update
retry apk upgrade --available
retry apk add --no-cache bash bash-completion coreutils findutils grep less nano micro neovim tmux \
    git git-lfs github-cli lazygit openssh-client curl wget ripgrep fd fzf jq yq bat tree htop \
    ca-certificates tzdata nodejs npm python3 py3-pip py3-virtualenv \
    build-base clang cmake ninja make pkgconf file zip unzip sqlite \
    shellcheck shfmt netcat-openbsd
say "Installing Codex CLI and OpenCode 2"
npm config set update-notifier false
retry npm install -g --no-audit --no-fund @openai/codex @opencode/cli@^2.0.0
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
mkdir -p /root/.agentterm /root/.agents/skills /root/.config/opencode
date > /root/.agentterm/setup.done
date > /root/.agentterm/workspace-v1.done
say "Base workstation ready. Optional profiles: agentterm-tools list"
say "LLM: agentterm-llm help | MCP: agentterm-mcp init | Skills: agentterm-skill create NAME"
""".trimStart()

    private val UPDATE_SCRIPT = """
#!/bin/sh
# Managed by AgentTerm: update Alpine packages and supported coding agents.
set -e
npm config set update-notifier false
apk update
apk upgrade --available
npm uninstall -g opencode-ai 2>/dev/null || true
npm install -g --no-audit --no-fund @openai/codex@latest @opencode/cli@latest
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
echo "codex:    $(codex --version 2>/dev/null || echo '?')"
echo "opencode: $(opencode --version 2>/dev/null || echo '?')"
""".trimStart()

    private val XDG_OPEN = """
#!/bin/sh
# Managed by AgentTerm: asks the app to open a URL in the Android browser (the app asks you to confirm).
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
# ~/.bashrc - created by AgentTerm; yours to edit.
case ${'$'}- in *i*) ;; *) return ;; esac
export PS1='\[\e[38;5;75m\]\u@agentterm\[\e[0m\]:\[\e[38;5;114m\]\w\[\e[0m\] \${'$'} '
alias ls='ls --color=auto'
alias ll='ls -lah --color=auto'
alias grep='grep --color=auto'
export HISTSIZE=5000
export EDITOR=nvim
[ -f /root/.agentterm/llm.env ] && . /root/.agentterm/llm.env
""".trimStart()

    private val CODEX_CONFIG = """
# Written once by AgentTerm; edit freely.
# Codex's own Linux sandbox (Landlock/seccomp) cannot run inside proot, and Android already
# sandboxes this app, so it is switched off. Command approvals still follow approval_policy
# (the default asks before running commands).
sandbox_mode = "danger-full-access"
""".trimStart()
}}N"; }
retry() {
    n=0
    until "$@"; do
        n=$((n + 1))
        if [ "$n" -ge 3 ]; then return 1; fi
        echo "(attempt $n failed, retrying in 3s)"; sleep 3
    done
}
say "Setting up AgentTerm's mobile development environment"
set -e
retry apk update
retry apk upgrade --available
retry apk add --no-cache bash bash-completion coreutils findutils grep less nano micro neovim tmux \
    git git-lfs github-cli lazygit openssh-client curl wget ripgrep fd fzf jq yq bat tree htop \
    ca-certificates tzdata nodejs npm python3 py3-pip py3-virtualenv \
    build-base clang cmake ninja make pkgconf file zip unzip sqlite \
    shellcheck shfmt netcat-openbsd
say "Installing Codex CLI and OpenCode 2"
npm config set update-notifier false
retry npm install -g --no-audit --no-fund @openai/codex @opencode/cli@^2.0.0
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
mkdir -p /root/.agentterm /root/.agents/skills /root/.config/opencode
date > /root/.agentterm/setup.done
date > /root/.agentterm/workspace-v1.done
say "Base workstation ready. Optional profiles: agentterm-tools list"
say "LLM: agentterm-llm help | MCP: agentterm-mcp init | Skills: agentterm-skill create NAME"
""".trimStart()

    private val UPDATE_SCRIPT = """
#!/bin/sh
# Managed by AgentTerm: update Alpine packages and supported coding agents.
set -e
npm config set update-notifier false
apk update
apk upgrade --available
npm uninstall -g opencode-ai 2>/dev/null || true
npm install -g --no-audit --no-fund @openai/codex@latest @opencode/cli@latest
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
echo "codex:    $(codex --version 2>/dev/null || echo '?')"
echo "opencode: $(opencode --version 2>/dev/null || echo '?')"
""".trimStart()

    private val XDG_OPEN = """
#!/bin/sh
# Managed by AgentTerm: asks the app to open a URL in the Android browser (the app asks you to confirm).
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
# ~/.bashrc - created by AgentTerm; yours to edit.
case ${'$'}- in *i*) ;; *) return ;; esac
export PS1='\[\e[38;5;75m\]\u@agentterm\[\e[0m\]:\[\e[38;5;114m\]\w\[\e[0m\] \${'$'} '
alias ls='ls --color=auto'
alias ll='ls -lah --color=auto'
alias grep='grep --color=auto'
export HISTSIZE=5000
export EDITOR=nvim
[ -f /root/.agentterm/llm.env ] && . /root/.agentterm/llm.env
""".trimStart()

    private val CODEX_CONFIG = """
# Written once by AgentTerm; edit freely.
# Codex's own Linux sandbox (Landlock/seccomp) cannot run inside proot, and Android already
# sandboxes this app, so it is switched off. Command approvals still follow approval_policy
# (the default asks before running commands).
sandbox_mode = "danger-full-access"
""".trimStart()
}}B" "$1" "$N"; }
retry() {
    n=0
    until "$@"; do
        n=$((n + 1))
        if [ "$n" -ge 3 ]; then return 1; fi
        echo "(attempt $n failed, retrying in 3s)"; sleep 3
    done
}
say "Setting up AgentTerm's mobile development environment"
set -e
retry apk update
retry apk upgrade --available
retry apk add --no-cache bash bash-completion coreutils findutils grep less nano micro neovim tmux \
    git git-lfs github-cli lazygit openssh-client curl wget ripgrep fd fzf jq yq bat tree htop \
    ca-certificates tzdata nodejs npm python3 py3-pip py3-virtualenv \
    build-base clang cmake ninja make pkgconf file zip unzip sqlite \
    shellcheck shfmt netcat-openbsd
say "Installing Codex CLI and OpenCode 2"
npm config set update-notifier false
retry npm install -g --no-audit --no-fund @openai/codex @opencode/cli@^2.0.0
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
mkdir -p /root/.agentterm /root/.agents/skills /root/.config/opencode
date > /root/.agentterm/setup.done
date > /root/.agentterm/workspace-v1.done
say "Base workstation ready. Optional profiles: agentterm-tools list"
say "LLM: agentterm-llm help | MCP: agentterm-mcp init | Skills: agentterm-skill create NAME"
""".trimStart()

    private val UPDATE_SCRIPT = """
#!/bin/sh
# Managed by AgentTerm: update Alpine packages and supported coding agents.
set -e
npm config set update-notifier false
apk update
apk upgrade --available
npm uninstall -g opencode-ai 2>/dev/null || true
npm install -g --no-audit --no-fund @openai/codex@latest @opencode/cli@latest
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
echo "codex:    $(codex --version 2>/dev/null || echo '?')"
echo "opencode: $(opencode --version 2>/dev/null || echo '?')"
""".trimStart()

    private val XDG_OPEN = """
#!/bin/sh
# Managed by AgentTerm: asks the app to open a URL in the Android browser (the app asks you to confirm).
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
# ~/.bashrc - created by AgentTerm; yours to edit.
case ${'$'}- in *i*) ;; *) return ;; esac
export PS1='\[\e[38;5;75m\]\u@agentterm\[\e[0m\]:\[\e[38;5;114m\]\w\[\e[0m\] \${'$'} '
alias ls='ls --color=auto'
alias ll='ls -lah --color=auto'
alias grep='grep --color=auto'
export HISTSIZE=5000
export EDITOR=nvim
[ -f /root/.agentterm/llm.env ] && . /root/.agentterm/llm.env
""".trimStart()

    private val CODEX_CONFIG = """
# Written once by AgentTerm; edit freely.
# Codex's own Linux sandbox (Landlock/seccomp) cannot run inside proot, and Android already
# sandboxes this app, so it is switched off. Command approvals still follow approval_policy
# (the default asks before running commands).
sandbox_mode = "danger-full-access"
""".trimStart()
}}n" -ge 3 ]; then return 1; fi
        echo "(attempt $n failed, retrying in 3s)"; sleep 3
    done
}
say "Setting up AgentTerm's mobile development environment"
set -e
retry apk update
retry apk upgrade --available
retry apk add --no-cache bash bash-completion coreutils findutils grep less nano micro neovim tmux \
    git git-lfs github-cli lazygit openssh-client curl wget ripgrep fd fzf jq yq bat tree htop \
    ca-certificates tzdata nodejs npm python3 py3-pip py3-virtualenv \
    build-base clang cmake ninja make pkgconf file zip unzip sqlite \
    shellcheck shfmt netcat-openbsd
say "Installing Codex CLI and OpenCode 2"
npm config set update-notifier false
retry npm install -g --no-audit --no-fund @openai/codex @opencode/cli@^2.0.0
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
mkdir -p /root/.agentterm /root/.agents/skills /root/.config/opencode
date > /root/.agentterm/setup.done
date > /root/.agentterm/workspace-v1.done
say "Base workstation ready. Optional profiles: agentterm-tools list"
say "LLM: agentterm-llm help | MCP: agentterm-mcp init | Skills: agentterm-skill create NAME"
""".trimStart()

    private val UPDATE_SCRIPT = """
#!/bin/sh
# Managed by AgentTerm: update Alpine packages and supported coding agents.
set -e
npm config set update-notifier false
apk update
apk upgrade --available
npm uninstall -g opencode-ai 2>/dev/null || true
npm install -g --no-audit --no-fund @openai/codex@latest @opencode/cli@latest
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
echo "codex:    $(codex --version 2>/dev/null || echo '?')"
echo "opencode: $(opencode --version 2>/dev/null || echo '?')"
""".trimStart()

    private val XDG_OPEN = """
#!/bin/sh
# Managed by AgentTerm: asks the app to open a URL in the Android browser (the app asks you to confirm).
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
# ~/.bashrc - created by AgentTerm; yours to edit.
case ${'$'}- in *i*) ;; *) return ;; esac
export PS1='\[\e[38;5;75m\]\u@agentterm\[\e[0m\]:\[\e[38;5;114m\]\w\[\e[0m\] \${'$'} '
alias ls='ls --color=auto'
alias ll='ls -lah --color=auto'
alias grep='grep --color=auto'
export HISTSIZE=5000
export EDITOR=nvim
[ -f /root/.agentterm/llm.env ] && . /root/.agentterm/llm.env
""".trimStart()

    private val CODEX_CONFIG = """
# Written once by AgentTerm; edit freely.
# Codex's own Linux sandbox (Landlock/seccomp) cannot run inside proot, and Android already
# sandboxes this app, so it is switched off. Command approvals still follow approval_policy
# (the default asks before running commands).
sandbox_mode = "danger-full-access"
""".trimStart()
}}B" "$1" "$N"; }
retry() {
    n=0
    until "$@"; do
        n=$((n + 1))
        if [ "$n" -ge 3 ]; then return 1; fi
        echo "(attempt $n failed, retrying in 3s)"; sleep 3
    done
}
say "Setting up AgentTerm's mobile development environment"
set -e
retry apk update
retry apk upgrade --available
retry apk add --no-cache bash bash-completion coreutils findutils grep less nano micro neovim tmux \
    git git-lfs github-cli lazygit openssh-client curl wget ripgrep fd fzf jq yq bat tree htop \
    ca-certificates tzdata nodejs npm python3 py3-pip py3-virtualenv \
    build-base clang cmake ninja make pkgconf file zip unzip sqlite \
    shellcheck shfmt netcat-openbsd
say "Installing Codex CLI and OpenCode 2"
npm config set update-notifier false
retry npm install -g --no-audit --no-fund @openai/codex @opencode/cli@^2.0.0
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
mkdir -p /root/.agentterm /root/.agents/skills /root/.config/opencode
date > /root/.agentterm/setup.done
date > /root/.agentterm/workspace-v1.done
say "Base workstation ready. Optional profiles: agentterm-tools list"
say "LLM: agentterm-llm help | MCP: agentterm-mcp init | Skills: agentterm-skill create NAME"
""".trimStart()

    private val UPDATE_SCRIPT = """
#!/bin/sh
# Managed by AgentTerm: update Alpine packages and supported coding agents.
set -e
npm config set update-notifier false
apk update
apk upgrade --available
npm uninstall -g opencode-ai 2>/dev/null || true
npm install -g --no-audit --no-fund @openai/codex@latest @opencode/cli@latest
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
echo "codex:    $(codex --version 2>/dev/null || echo '?')"
echo "opencode: $(opencode --version 2>/dev/null || echo '?')"
""".trimStart()

    private val XDG_OPEN = """
#!/bin/sh
# Managed by AgentTerm: asks the app to open a URL in the Android browser (the app asks you to confirm).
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
# ~/.bashrc - created by AgentTerm; yours to edit.
case ${'$'}- in *i*) ;; *) return ;; esac
export PS1='\[\e[38;5;75m\]\u@agentterm\[\e[0m\]:\[\e[38;5;114m\]\w\[\e[0m\] \${'$'} '
alias ls='ls --color=auto'
alias ll='ls -lah --color=auto'
alias grep='grep --color=auto'
export HISTSIZE=5000
export EDITOR=nvim
[ -f /root/.agentterm/llm.env ] && . /root/.agentterm/llm.env
""".trimStart()

    private val CODEX_CONFIG = """
# Written once by AgentTerm; edit freely.
# Codex's own Linux sandbox (Landlock/seccomp) cannot run inside proot, and Android already
# sandboxes this app, so it is switched off. Command approvals still follow approval_policy
# (the default asks before running commands).
sandbox_mode = "danger-full-access"
""".trimStart()
}}N"; }
retry() {
    n=0
    until "$@"; do
        n=$((n + 1))
        if [ "$n" -ge 3 ]; then return 1; fi
        echo "(attempt $n failed, retrying in 3s)"; sleep 3
    done
}
say "Setting up AgentTerm's mobile development environment"
set -e
retry apk update
retry apk upgrade --available
retry apk add --no-cache bash bash-completion coreutils findutils grep less nano micro neovim tmux \
    git git-lfs github-cli lazygit openssh-client curl wget ripgrep fd fzf jq yq bat tree htop \
    ca-certificates tzdata nodejs npm python3 py3-pip py3-virtualenv \
    build-base clang cmake ninja make pkgconf file zip unzip sqlite \
    shellcheck shfmt netcat-openbsd
say "Installing Codex CLI and OpenCode 2"
npm config set update-notifier false
retry npm install -g --no-audit --no-fund @openai/codex @opencode/cli@^2.0.0
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
mkdir -p /root/.agentterm /root/.agents/skills /root/.config/opencode
date > /root/.agentterm/setup.done
date > /root/.agentterm/workspace-v1.done
say "Base workstation ready. Optional profiles: agentterm-tools list"
say "LLM: agentterm-llm help | MCP: agentterm-mcp init | Skills: agentterm-skill create NAME"
""".trimStart()

    private val UPDATE_SCRIPT = """
#!/bin/sh
# Managed by AgentTerm: update Alpine packages and supported coding agents.
set -e
npm config set update-notifier false
apk update
apk upgrade --available
npm uninstall -g opencode-ai 2>/dev/null || true
npm install -g --no-audit --no-fund @openai/codex@latest @opencode/cli@latest
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
echo "codex:    $(codex --version 2>/dev/null || echo '?')"
echo "opencode: $(opencode --version 2>/dev/null || echo '?')"
""".trimStart()

    private val XDG_OPEN = """
#!/bin/sh
# Managed by AgentTerm: asks the app to open a URL in the Android browser (the app asks you to confirm).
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
# ~/.bashrc - created by AgentTerm; yours to edit.
case ${'$'}- in *i*) ;; *) return ;; esac
export PS1='\[\e[38;5;75m\]\u@agentterm\[\e[0m\]:\[\e[38;5;114m\]\w\[\e[0m\] \${'$'} '
alias ls='ls --color=auto'
alias ll='ls -lah --color=auto'
alias grep='grep --color=auto'
export HISTSIZE=5000
export EDITOR=nvim
[ -f /root/.agentterm/llm.env ] && . /root/.agentterm/llm.env
""".trimStart()

    private val CODEX_CONFIG = """
# Written once by AgentTerm; edit freely.
# Codex's own Linux sandbox (Landlock/seccomp) cannot run inside proot, and Android already
# sandboxes this app, so it is switched off. Command approvals still follow approval_policy
# (the default asks before running commands).
sandbox_mode = "danger-full-access"
""".trimStart()
}}B" "$1" "$N"; }
retry() {
    n=0
    until "$@"; do
        n=$((n + 1))
        if [ "$n" -ge 3 ]; then return 1; fi
        echo "(attempt $n failed, retrying in 3s)"; sleep 3
    done
}
say "Setting up AgentTerm's mobile development environment"
set -e
retry apk update
retry apk upgrade --available
retry apk add --no-cache bash bash-completion coreutils findutils grep less nano micro neovim tmux \
    git git-lfs github-cli lazygit openssh-client curl wget ripgrep fd fzf jq yq bat tree htop \
    ca-certificates tzdata nodejs npm python3 py3-pip py3-virtualenv \
    build-base clang cmake ninja make pkgconf file zip unzip sqlite \
    shellcheck shfmt netcat-openbsd
say "Installing Codex CLI and OpenCode 2"
npm config set update-notifier false
retry npm install -g --no-audit --no-fund @openai/codex @opencode/cli@^2.0.0
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
mkdir -p /root/.agentterm /root/.agents/skills /root/.config/opencode
date > /root/.agentterm/setup.done
date > /root/.agentterm/workspace-v1.done
say "Base workstation ready. Optional profiles: agentterm-tools list"
say "LLM: agentterm-llm help | MCP: agentterm-mcp init | Skills: agentterm-skill create NAME"
""".trimStart()

    private val UPDATE_SCRIPT = """
#!/bin/sh
# Managed by AgentTerm: update Alpine packages and supported coding agents.
set -e
npm config set update-notifier false
apk update
apk upgrade --available
npm uninstall -g opencode-ai 2>/dev/null || true
npm install -g --no-audit --no-fund @openai/codex@latest @opencode/cli@latest
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
echo "codex:    $(codex --version 2>/dev/null || echo '?')"
echo "opencode: $(opencode --version 2>/dev/null || echo '?')"
""".trimStart()

    private val XDG_OPEN = """
#!/bin/sh
# Managed by AgentTerm: asks the app to open a URL in the Android browser (the app asks you to confirm).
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
# ~/.bashrc - created by AgentTerm; yours to edit.
case ${'$'}- in *i*) ;; *) return ;; esac
export PS1='\[\e[38;5;75m\]\u@agentterm\[\e[0m\]:\[\e[38;5;114m\]\w\[\e[0m\] \${'$'} '
alias ls='ls --color=auto'
alias ll='ls -lah --color=auto'
alias grep='grep --color=auto'
export HISTSIZE=5000
export EDITOR=nvim
[ -f /root/.agentterm/llm.env ] && . /root/.agentterm/llm.env
""".trimStart()

    private val CODEX_CONFIG = """
# Written once by AgentTerm; edit freely.
# Codex's own Linux sandbox (Landlock/seccomp) cannot run inside proot, and Android already
# sandboxes this app, so it is switched off. Command approvals still follow approval_policy
# (the default asks before running commands).
sandbox_mode = "danger-full-access"
""".trimStart()
}}@"; do
        n=$((n + 1))
        if [ "$n" -ge 3 ]; then return 1; fi
        echo "(attempt $n failed, retrying in 3s)"; sleep 3
    done
}
say "Setting up AgentTerm's mobile development environment"
set -e
retry apk update
retry apk upgrade --available
retry apk add --no-cache bash bash-completion coreutils findutils grep less nano micro neovim tmux \
    git git-lfs github-cli lazygit openssh-client curl wget ripgrep fd fzf jq yq bat tree htop \
    ca-certificates tzdata nodejs npm python3 py3-pip py3-virtualenv \
    build-base clang cmake ninja make pkgconf file zip unzip sqlite \
    shellcheck shfmt netcat-openbsd
say "Installing Codex CLI and OpenCode 2"
npm config set update-notifier false
retry npm install -g --no-audit --no-fund @openai/codex @opencode/cli@^2.0.0
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
mkdir -p /root/.agentterm /root/.agents/skills /root/.config/opencode
date > /root/.agentterm/setup.done
date > /root/.agentterm/workspace-v1.done
say "Base workstation ready. Optional profiles: agentterm-tools list"
say "LLM: agentterm-llm help | MCP: agentterm-mcp init | Skills: agentterm-skill create NAME"
""".trimStart()

    private val UPDATE_SCRIPT = """
#!/bin/sh
# Managed by AgentTerm: update Alpine packages and supported coding agents.
set -e
npm config set update-notifier false
apk update
apk upgrade --available
npm uninstall -g opencode-ai 2>/dev/null || true
npm install -g --no-audit --no-fund @openai/codex@latest @opencode/cli@latest
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
echo "codex:    $(codex --version 2>/dev/null || echo '?')"
echo "opencode: $(opencode --version 2>/dev/null || echo '?')"
""".trimStart()

    private val XDG_OPEN = """
#!/bin/sh
# Managed by AgentTerm: asks the app to open a URL in the Android browser (the app asks you to confirm).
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
# ~/.bashrc - created by AgentTerm; yours to edit.
case ${'$'}- in *i*) ;; *) return ;; esac
export PS1='\[\e[38;5;75m\]\u@agentterm\[\e[0m\]:\[\e[38;5;114m\]\w\[\e[0m\] \${'$'} '
alias ls='ls --color=auto'
alias ll='ls -lah --color=auto'
alias grep='grep --color=auto'
export HISTSIZE=5000
export EDITOR=nvim
[ -f /root/.agentterm/llm.env ] && . /root/.agentterm/llm.env
""".trimStart()

    private val CODEX_CONFIG = """
# Written once by AgentTerm; edit freely.
# Codex's own Linux sandbox (Landlock/seccomp) cannot run inside proot, and Android already
# sandboxes this app, so it is switched off. Command approvals still follow approval_policy
# (the default asks before running commands).
sandbox_mode = "danger-full-access"
""".trimStart()
}}B" "$1" "$N"; }
retry() {
    n=0
    until "$@"; do
        n=$((n + 1))
        if [ "$n" -ge 3 ]; then return 1; fi
        echo "(attempt $n failed, retrying in 3s)"; sleep 3
    done
}
say "Setting up AgentTerm's mobile development environment"
set -e
retry apk update
retry apk upgrade --available
retry apk add --no-cache bash bash-completion coreutils findutils grep less nano micro neovim tmux \
    git git-lfs github-cli lazygit openssh-client curl wget ripgrep fd fzf jq yq bat tree htop \
    ca-certificates tzdata nodejs npm python3 py3-pip py3-virtualenv \
    build-base clang cmake ninja make pkgconf file zip unzip sqlite \
    shellcheck shfmt netcat-openbsd
say "Installing Codex CLI and OpenCode 2"
npm config set update-notifier false
retry npm install -g --no-audit --no-fund @openai/codex @opencode/cli@^2.0.0
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
mkdir -p /root/.agentterm /root/.agents/skills /root/.config/opencode
date > /root/.agentterm/setup.done
date > /root/.agentterm/workspace-v1.done
say "Base workstation ready. Optional profiles: agentterm-tools list"
say "LLM: agentterm-llm help | MCP: agentterm-mcp init | Skills: agentterm-skill create NAME"
""".trimStart()

    private val UPDATE_SCRIPT = """
#!/bin/sh
# Managed by AgentTerm: update Alpine packages and supported coding agents.
set -e
npm config set update-notifier false
apk update
apk upgrade --available
npm uninstall -g opencode-ai 2>/dev/null || true
npm install -g --no-audit --no-fund @openai/codex@latest @opencode/cli@latest
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
echo "codex:    $(codex --version 2>/dev/null || echo '?')"
echo "opencode: $(opencode --version 2>/dev/null || echo '?')"
""".trimStart()

    private val XDG_OPEN = """
#!/bin/sh
# Managed by AgentTerm: asks the app to open a URL in the Android browser (the app asks you to confirm).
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
# ~/.bashrc - created by AgentTerm; yours to edit.
case ${'$'}- in *i*) ;; *) return ;; esac
export PS1='\[\e[38;5;75m\]\u@agentterm\[\e[0m\]:\[\e[38;5;114m\]\w\[\e[0m\] \${'$'} '
alias ls='ls --color=auto'
alias ll='ls -lah --color=auto'
alias grep='grep --color=auto'
export HISTSIZE=5000
export EDITOR=nvim
[ -f /root/.agentterm/llm.env ] && . /root/.agentterm/llm.env
""".trimStart()

    private val CODEX_CONFIG = """
# Written once by AgentTerm; edit freely.
# Codex's own Linux sandbox (Landlock/seccomp) cannot run inside proot, and Android already
# sandboxes this app, so it is switched off. Command approvals still follow approval_policy
# (the default asks before running commands).
sandbox_mode = "danger-full-access"
""".trimStart()
}}N"; }
retry() {
    n=0
    until "$@"; do
        n=$((n + 1))
        if [ "$n" -ge 3 ]; then return 1; fi
        echo "(attempt $n failed, retrying in 3s)"; sleep 3
    done
}
say "Setting up AgentTerm's mobile development environment"
set -e
retry apk update
retry apk upgrade --available
retry apk add --no-cache bash bash-completion coreutils findutils grep less nano micro neovim tmux \
    git git-lfs github-cli lazygit openssh-client curl wget ripgrep fd fzf jq yq bat tree htop \
    ca-certificates tzdata nodejs npm python3 py3-pip py3-virtualenv \
    build-base clang cmake ninja make pkgconf file zip unzip sqlite \
    shellcheck shfmt netcat-openbsd
say "Installing Codex CLI and OpenCode 2"
npm config set update-notifier false
retry npm install -g --no-audit --no-fund @openai/codex @opencode/cli@^2.0.0
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
mkdir -p /root/.agentterm /root/.agents/skills /root/.config/opencode
date > /root/.agentterm/setup.done
date > /root/.agentterm/workspace-v1.done
say "Base workstation ready. Optional profiles: agentterm-tools list"
say "LLM: agentterm-llm help | MCP: agentterm-mcp init | Skills: agentterm-skill create NAME"
""".trimStart()

    private val UPDATE_SCRIPT = """
#!/bin/sh
# Managed by AgentTerm: update Alpine packages and supported coding agents.
set -e
npm config set update-notifier false
apk update
apk upgrade --available
npm uninstall -g opencode-ai 2>/dev/null || true
npm install -g --no-audit --no-fund @openai/codex@latest @opencode/cli@latest
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
echo "codex:    $(codex --version 2>/dev/null || echo '?')"
echo "opencode: $(opencode --version 2>/dev/null || echo '?')"
""".trimStart()

    private val XDG_OPEN = """
#!/bin/sh
# Managed by AgentTerm: asks the app to open a URL in the Android browser (the app asks you to confirm).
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
# ~/.bashrc - created by AgentTerm; yours to edit.
case ${'$'}- in *i*) ;; *) return ;; esac
export PS1='\[\e[38;5;75m\]\u@agentterm\[\e[0m\]:\[\e[38;5;114m\]\w\[\e[0m\] \${'$'} '
alias ls='ls --color=auto'
alias ll='ls -lah --color=auto'
alias grep='grep --color=auto'
export HISTSIZE=5000
export EDITOR=nvim
[ -f /root/.agentterm/llm.env ] && . /root/.agentterm/llm.env
""".trimStart()

    private val CODEX_CONFIG = """
# Written once by AgentTerm; edit freely.
# Codex's own Linux sandbox (Landlock/seccomp) cannot run inside proot, and Android already
# sandboxes this app, so it is switched off. Command approvals still follow approval_policy
# (the default asks before running commands).
sandbox_mode = "danger-full-access"
""".trimStart()
}}B" "$1" "$N"; }
retry() {
    n=0
    until "$@"; do
        n=$((n + 1))
        if [ "$n" -ge 3 ]; then return 1; fi
        echo "(attempt $n failed, retrying in 3s)"; sleep 3
    done
}
say "Setting up AgentTerm's mobile development environment"
set -e
retry apk update
retry apk upgrade --available
retry apk add --no-cache bash bash-completion coreutils findutils grep less nano micro neovim tmux \
    git git-lfs github-cli lazygit openssh-client curl wget ripgrep fd fzf jq yq bat tree htop \
    ca-certificates tzdata nodejs npm python3 py3-pip py3-virtualenv \
    build-base clang cmake ninja make pkgconf file zip unzip sqlite \
    shellcheck shfmt netcat-openbsd
say "Installing Codex CLI and OpenCode 2"
npm config set update-notifier false
retry npm install -g --no-audit --no-fund @openai/codex @opencode/cli@^2.0.0
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
mkdir -p /root/.agentterm /root/.agents/skills /root/.config/opencode
date > /root/.agentterm/setup.done
date > /root/.agentterm/workspace-v1.done
say "Base workstation ready. Optional profiles: agentterm-tools list"
say "LLM: agentterm-llm help | MCP: agentterm-mcp init | Skills: agentterm-skill create NAME"
""".trimStart()

    private val UPDATE_SCRIPT = """
#!/bin/sh
# Managed by AgentTerm: update Alpine packages and supported coding agents.
set -e
npm config set update-notifier false
apk update
apk upgrade --available
npm uninstall -g opencode-ai 2>/dev/null || true
npm install -g --no-audit --no-fund @openai/codex@latest @opencode/cli@latest
if [ -f "$(npm root -g)/@opencode/cli/postinstall.mjs" ]; then
    node "$(npm root -g)/@opencode/cli/postinstall.mjs"
fi
opencode --version | grep -Eq '^2\.' || { echo "OpenCode 2 verification failed" >&2; exit 1; }
echo "codex:    $(codex --version 2>/dev/null || echo '?')"
echo "opencode: $(opencode --version 2>/dev/null || echo '?')"
""".trimStart()

    private val XDG_OPEN = """
#!/bin/sh
# Managed by AgentTerm: asks the app to open a URL in the Android browser (the app asks you to confirm).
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
# ~/.bashrc - created by AgentTerm; yours to edit.
case ${'$'}- in *i*) ;; *) return ;; esac
export PS1='\[\e[38;5;75m\]\u@agentterm\[\e[0m\]:\[\e[38;5;114m\]\w\[\e[0m\] \${'$'} '
alias ls='ls --color=auto'
alias ll='ls -lah --color=auto'
alias grep='grep --color=auto'
export HISTSIZE=5000
export EDITOR=nvim
[ -f /root/.agentterm/llm.env ] && . /root/.agentterm/llm.env
""".trimStart()

    private val CODEX_CONFIG = """
# Written once by AgentTerm; edit freely.
# Codex's own Linux sandbox (Landlock/seccomp) cannot run inside proot, and Android already
# sandboxes this app, so it is switched off. Command approvals still follow approval_policy
# (the default asks before running commands).
sandbox_mode = "danger-full-access"
""".trimStart()
}