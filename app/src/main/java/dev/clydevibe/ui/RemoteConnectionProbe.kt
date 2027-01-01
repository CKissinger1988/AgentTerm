package dev.clydevibe.ui

/** Fixed, read-only checks over existing SSH trust. No paths or command output are retained. */
internal object RemoteConnectionProbe {
    const val MAX_OUTPUT = 4096
    private const val PREFIX = "CLYDEVIBE_SSH_PROBE_V1 "

    data class Evidence(val directory: Boolean, val git: Boolean, val bash: Boolean, val rsync: Boolean)

    fun command(profile: RemoteSshProfile): String {
        require(profile.validationError() == null)
        val script = listOf(
            "if [ -d ${profile.shellQuote(profile.remotePath)} ]; then d=1; else d=0; fi",
            "if command -v git >/dev/null 2>&1; then g=1; else g=0; fi",
            "if command -v bash >/dev/null 2>&1; then b=1; else b=0; fi",
            "if command -v rsync >/dev/null 2>&1; then r=1; else r=0; fi",
            "printf 'CLYDEVIBE_SSH_PROBE_V1 %s%s%s%s\\n' \"\$d\" \"\$g\" \"\$b\" \"\$r\""
        ).joinToString("; ")
        val remote = "sh -c " + profile.shellQuote(script)
        return "exec /usr/bin/ssh -T -p ${profile.port} -o BatchMode=yes -o ConnectTimeout=15 " +
            "-o ConnectionAttempts=1 -o ServerAliveInterval=10 -o ServerAliveCountMax=2 " +
            "-o StrictHostKeyChecking=yes -o ClearAllForwardings=yes -o ForwardAgent=no -o PermitLocalCommand=no ${profile.shellQuote(profile.destination)} ${profile.shellQuote(remote)}"
    }

    /** Missing, duplicate or malformed markers and transport failures are unknown. */
    fun parse(output: String, exitCode: Int?, error: String?, overflow: Boolean): Evidence? {
        if (overflow || error != null || exitCode != 0 || output.length > MAX_OUTPUT) return null
        val markers = output.lineSequence().filter { it.startsWith(PREFIX) }.toList()
        if (markers.size != 1) return null
        val bits = markers.single().removePrefix(PREFIX).trimEnd('\r')
        if (!bits.matches(Regex("[01]{4}"))) return null
        return Evidence(bits[0] == '1', bits[1] == '1', bits[2] == '1', bits[3] == '1')
    }
}
