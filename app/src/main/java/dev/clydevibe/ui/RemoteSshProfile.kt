package dev.clydevibe.ui

enum class RemoteSyncDirection { PUSH, PULL }

/** A write is allowed only after the exact dry-run session completed successfully. */
internal object RemoteSyncPreviewGate {
    const val MAX_PREVIEW_AGE_MS = 5 * 60 * 1000L

    fun canApply(
        expectedFingerprint: String?,
        currentFingerprint: String,
        expectedSessionId: Int?,
        actualSessionId: Int?,
        expectedStartedAtMs: Long?,
        actualStartedAtMs: Long?,
        isRunning: Boolean,
        exitCode: Int?,
        nowMs: Long,
    ): Boolean =
        expectedFingerprint == currentFingerprint &&
            expectedSessionId != null &&
            actualSessionId == expectedSessionId &&
            expectedStartedAtMs != null &&
            expectedStartedAtMs > 0L &&
            actualStartedAtMs == expectedStartedAtMs &&
            nowMs >= expectedStartedAtMs &&
            nowMs - expectedStartedAtMs <= MAX_PREVIEW_AGE_MS &&
            !isRunning &&
            exitCode == 0
}

/** Non-secret SSH connection metadata. Passwords and private keys are never stored here. */
internal data class RemoteSshProfile(
    val host: String,
    val username: String,
    val port: Int = 22,
    val remotePath: String = "/root",
) {
    val destination: String
        get() = "$username@$host"

    val displayName: String
        get() = "$destination:$port"

    fun validationError(): String? {
        if (!isValidHost(host)) return "Enter a valid DNS name, IPv4 address, or bracketed IPv6 address."
        if (!username.matches(Regex("[A-Za-z_][A-Za-z0-9_.-]{0,31}"))) {
            return "Username must contain only letters, digits, underscore, dot, and hyphen."
        }
        if (port !in 1..65535) return "Port must be between 1 and 65535."
        if (!remotePath.startsWith("/") || remotePath.length > 1024 ||
            remotePath.any { it.code < 0x20 || it.code == 0x7f } ||
            remotePath.split('/').any { it == ".." }
        ) return "Remote project path must be an absolute path without control characters or '..' segments."
        return null
    }

    /** Run a user-reviewed one-line build/test/task command on the remote project. */
    fun taskCommand(remoteTask: String): String {
        require(validationError() == null) { validationError() ?: "Invalid SSH profile" }
        require(remoteTask.isNotBlank() && remoteTask.length <= 4096 &&
            remoteTask.none { it.code < 0x20 || it.code == 0x7f }
        ) { "Remote task must be a non-empty single-line command of at most 4096 characters." }
        val remoteCommand = "cd -- ${shellQuote(remotePath)} && bash -lc ${shellQuote(remoteTask)}; " +
            "task_status=\$?; printf 'ClydeVibe remote task exit: %s\\n' \"\$task_status\"; exec bash -l"
        return "exec ssh -tt -p $port -o ServerAliveInterval=30 -o ServerAliveCountMax=3 " +
            "-o StrictHostKeyChecking=ask ${shellQuote(destination)} ${shellQuote(remoteCommand)}"
    }

    /** Noninteractive, trusted-host run; SSH returns the remote command's exit or transport error. */
    fun nativeTaskCommand(remoteTask: String): String {
        require(validationError() == null) { validationError() ?: "Invalid SSH profile" }
        require(remoteTask.isNotBlank() && remoteTask.length <= 4096 &&
            remoteTask.none { it.code < 0x20 || it.code == 0x7f }
        ) { "Remote task must be a non-empty single-line command of at most 4096 characters." }
        val remoteCommand = "cd -- ${shellQuote(remotePath)} && bash -lc ${shellQuote(remoteTask)}"
        return "exec ssh -T -p $port -o BatchMode=yes -o ConnectTimeout=15 " +
            "-o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o StrictHostKeyChecking=yes " +
            "${shellQuote(destination)} ${shellQuote(remoteCommand)}"
    }

    /** Build a reviewed rsync transfer; no delete option is ever emitted. */
    fun rsyncCommand(localProjectPath: String, direction: RemoteSyncDirection, dryRun: Boolean): String {
        require(validationError() == null) { validationError() ?: "Invalid SSH profile" }
        require(localProjectPath.startsWith("/") && localProjectPath.length > 1 &&
            localProjectPath.split('/').none { it == ".." } &&
            localProjectPath.none { it.code < 0x20 || it.code == 0x7f }
        ) { "Local project path must be an absolute, traversal-free path." }

        val local = shellQuote(localProjectPath.trimEnd('/') + "/")
        val remotePathArgument = shellQuote(remotePath.trimEnd('/') + "/")
        val remote = shellQuote("$destination:$remotePathArgument")
        val sshTransport = "ssh -p $port -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o StrictHostKeyChecking=ask"
        val excludes = listOf(
            ".git/", ".clydevibe/", "node_modules/", "build/", ".gradle/", "dist/",
            ".idea/", ".vscode/", "*.apk", "*.pem", "*.key", "id_rsa*", "id_ed25519*",
            ".ssh/", ".env", ".env.*",
        ).joinToString(" ") { "--exclude=${shellQuote(it)}" }
        val options = buildString {
            append("rsync -az --itemize-changes --safe-links --no-owner --no-group ")
            if (dryRun) append("--dry-run ")
            append(excludes)
            append(" -e ").append(shellQuote(sshTransport))
        }
        return when (direction) {
            RemoteSyncDirection.PUSH -> "$options $local $remote"
            RemoteSyncDirection.PULL -> "$options $remote $local"
        }
    }

    /** SSH prompts for host-key approval and key passphrases in the interactive terminal. */
    fun command(): String {
        require(validationError() == null) { validationError() ?: "Invalid SSH profile" }
        val remoteCommand = "cd -- ${shellQuote(remotePath)} && exec bash -l"
        return "exec ssh -tt -p $port -o ServerAliveInterval=30 -o ServerAliveCountMax=3 " +
            "-o StrictHostKeyChecking=ask ${shellQuote(destination)} ${shellQuote(remoteCommand)}"
    }

    private fun isValidHost(value: String): Boolean {
        if (value.isBlank() || value.length > 253 || value.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7f }) {
            return false
        }
        if (value.startsWith("[") && value.endsWith("]")) {
            val address = value.substring(1, value.length - 1)
            return address.contains(':') && address.matches(Regex("[0-9A-Fa-f:]+"))
        }
        if (value.startsWith("-") || value.startsWith(".") || value.endsWith(".") ||
            value.contains("..")
        ) return false
        return value.split('.').all { label ->
            label.length in 1..63 && label.matches(Regex("[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?"))
        }
    }

    internal fun shellQuote(value: String): String =
        "'" + value.replace("'", "'\\''") + "'"
}

internal object RemoteReconnectPicker {
    data class Choice(val profile: RemoteSshProfile, val original: Boolean)

    fun choices(saved: List<RemoteSshProfile>, binding: String?): List<Choice> =
        saved.distinct().filter { it.validationError() == null }.map {
            Choice(it, binding != null && RemoteTaskRecipePolicy.profileBinding(it) == binding)
        }.sortedWith(compareByDescending<Choice> { it.original }
            .thenBy { it.profile.displayName }.thenBy { it.profile.remotePath })
}
