package dev.clydevibe.env

import java.io.File
import java.util.TimeZone

/** Everything needed to exec a process on a PTY. */
data class LaunchSpec(val cmd: String, val args: List<String>, val env: List<String>, val cwd: String)

object LaunchBuilder {
    internal fun loginCommand(kind: SessionKind, profileCommand: String?): String? {
        val command = profileCommand ?: kind.initCmd?.let { "exec $it" } ?: return null
        return "[ -f /root/.clydevibe/setup.done ] || { echo 'Ubuntu setup incomplete. Open a shell to retry.'; exit 1; }; $command"
    }

    internal const val PATH = "/root/.opencode/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"

    /** Builds the proot command line that drops the user into a login shell inside the Ubuntu rootfs. */
    fun build(env: AppEnv, kind: SessionKind, workingDirectory: String = "/root", profileCommand: String? = null): LaunchSpec {
        RootfsConfigurator.refreshDynamic(env)

        val shell = if (env.hasBash()) "/bin/bash" else "/bin/sh"
        val rootfs = env.rootfs.absolutePath

        val a = ArrayList<String>()
        a += listOf("proot", "--kill-on-exit", "--link2symlink", "-0", "-r", rootfs)
        a += listOf("-b", "/dev", "-b", "/proc", "-b", "/sys")
        for (f in listOf("stat", "loadavg", "uptime", "version")) {
            a += listOf("-b", "${env.fakeProc.absolutePath}/$f:/proc/$f")
        }
        a += listOf("-b", "$rootfs/tmp:/dev/shm")
        if (env.storageAccessible()) a += listOf("-b", "/storage/emulated/0:/sdcard")
        a += listOf("-w", LinuxWorkingDirectory.resolve(env.rootfs, workingDirectory))

        val inner = ArrayList<String>()
        inner += listOf(
            "HOME=/root", "USER=root", "LOGNAME=root", "SHELL=$shell", "PATH=$PATH",
            "TERM=xterm-256color", "COLORTERM=truecolor", "LANG=C.UTF-8", "TMPDIR=/tmp",
            "BROWSER=/usr/local/bin/xdg-open", "TZ=${TimeZone.getDefault().id}", "CLYDEVIBE=1",
        )


        // First-run provisioning must return to this login command after installing bash.
        val command = loginCommand(kind, profileCommand)
        if (command != null) inner += "CLYDEVIBE_DIRECT_LAUNCH=1"
        a += "/usr/bin/env"
        a += "-i"
        a += inner
        a += shell
        a += "-l"
        // Start exactly one CLI. A missing or exited agent must never receive tasks in a shell.
        command?.let { a += listOf("-c", it) }

        val e = ArrayList<String>()
        e += "PROOT_TMP_DIR=${env.tmpDir.absolutePath}"
        e += "PROOT_LOADER=${env.loader.absolutePath}"
        if (env.loader32.exists()) e += "PROOT_LOADER_32=${env.loader32.absolutePath}"
        if (!env.useSeccomp) e += "PROOT_NO_SECCOMP=1"

        return LaunchSpec(env.prootBin.absolutePath, a, e, env.home.absolutePath)
    }
}


/** Canonicalizes a Linux path and rejects missing or rootfs-escaping working directories. */
internal object LinuxWorkingDirectory {
    fun resolve(rootfs: File, requested: String): String {
        val canonicalRoot = rootfs.canonicalFile
        val requestedDirectory = File(canonicalRoot, requested.trimStart('/')).canonicalFile
        require(requestedDirectory == canonicalRoot ||
            requestedDirectory.path.startsWith(canonicalRoot.path + File.separator)) {
            "Working directory must be inside the Ubuntu rootfs"
        }
        require(requestedDirectory.isDirectory) { "Working directory does not exist: $requested" }
        val relative = requestedDirectory.relativeTo(canonicalRoot).path
        return if (relative == ".") "/" else "/$relative"
    }
}
