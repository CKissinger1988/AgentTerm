package dev.clydevibe.ui

/** Compare observed commit IDs only. Working trees and remote changes are not compared. */
internal object RemoteGitRevision {
    const val MAX_OUTPUT = 4096
    private const val PREFIX = "CLYDEVIBE_GIT_HEAD_V1 "
    private val hash = Regex("(?:[0-9a-f]{40}|[0-9a-f]{64})")

    fun remoteCommand(profile: RemoteSshProfile): String {
        require(profile.validationError() == null)
        val script = "head=\$(git -C ${profile.shellQuote(profile.remotePath)} rev-parse --verify HEAD 2>/dev/null) || exit 1; " +
            "printf 'CLYDEVIBE_GIT_HEAD_V1 %s\\n' \"\$head\""
        val remote = "sh -c " + profile.shellQuote(script)
        return "exec /usr/bin/ssh -T -p ${profile.port} -o BatchMode=yes -o ConnectTimeout=15 " +
            "-o ConnectionAttempts=1 -o ServerAliveInterval=10 -o ServerAliveCountMax=2 " +
            "-o StrictHostKeyChecking=yes -o ClearAllForwardings=yes -o ForwardAgent=no -o PermitLocalCommand=no ${profile.shellQuote(profile.destination)} ${profile.shellQuote(remote)}"
    }

    fun remoteHead(output: String, exitCode: Int?, error: String?, overflow: Boolean): String? {
        if (overflow || error != null || exitCode != 0 || output.length > MAX_OUTPUT) return null
        val lines = output.lineSequence().filter { it.startsWith(PREFIX) }.toList()
        return lines.singleOrNull()?.removePrefix(PREFIX)?.trimEnd('\r')?.takeIf(hash::matches)
    }

    fun localHead(output: String, exitCode: Int?, error: String?, overflow: Boolean): String? {
        if (overflow || error != null || exitCode != 0 || output.length > MAX_OUTPUT) return null
        return output.trim().takeIf(hash::matches)
    }

    enum class Comparison { SAME, DIFFERENT, UNKNOWN }
    fun compare(local: String?, remote: String?): Comparison = when {
        local == null || remote == null -> Comparison.UNKNOWN
        local == remote -> Comparison.SAME
        else -> Comparison.DIFFERENT
    }
}
