package dev.clydevibe.ui

/** Aggregate porcelain status remotely so filenames and file contents never reach the app. */
internal object RemoteGitStatus {
    private const val PREFIX = "CLYDEVIBE_GIT_STATUS_V1 "
    const val MAX_OUTPUT = 4096
    data class Summary(val staged: Int, val unstaged: Int, val untracked: Int, val conflicts: Int)

    fun remoteCommand(profile: RemoteSshProfile): String {
        require(profile.validationError() == null)
        val awk = """
            BEGIN { s=0; w=0; u=0; c=0; bad=0 }
            {
                x=substr($0,1,1); y=substr($0,2,1)
                if (length($0)<3 || index(" MATDRCU?!",x)==0 || index(" MATDRCU?!",y)==0) { bad=1; next }
                if (x=="?" && y=="?") { u++; next }
                if (x=="!" || y=="!") { bad=1; next }
                if (x=="U" || y=="U" || (x=="A" && y=="A") || (x=="D" && y=="D")) { c++; next }
                if (x!=" ") s++
                if (y!=" ") w++
            }
            END { if (bad) exit 1; printf "CLYDEVIBE_GIT_STATUS_V1 %d %d %d %d\n",s,w,u,c }
        """.trimIndent()
        val script = "GIT_OPTIONAL_LOCKS=0 git -c core.fsmonitor=false -c core.untrackedCache=false -c core.quotePath=true " +
            "-C ${profile.shellQuote(profile.remotePath)} status --porcelain=v1 --untracked-files=normal --ignore-submodules=none 2>/dev/null | " +
            "awk ${profile.shellQuote(awk)}"
        val remote = "bash -o pipefail -c " + profile.shellQuote(script)
        return "exec /usr/bin/ssh -T -p ${profile.port} -o BatchMode=yes -o ConnectTimeout=15 " +
            "-o ConnectionAttempts=1 -o ServerAliveInterval=10 -o ServerAliveCountMax=2 " +
            "-o StrictHostKeyChecking=yes -o ClearAllForwardings=yes -o ForwardAgent=no -o PermitLocalCommand=no ${profile.shellQuote(profile.destination)} ${profile.shellQuote(remote)}"
    }

    fun parse(output: String, exitCode: Int?, error: String?, overflow: Boolean): Summary? {
        if (overflow || error != null || exitCode != 0 || output.length > MAX_OUTPUT) return null
        val line = output.lineSequence().filter { it.startsWith(PREFIX) }.toList().singleOrNull() ?: return null
        val fields = line.removePrefix(PREFIX).trimEnd('\r').split(' ')
        if (fields.size != 4 || fields.any { !it.matches(Regex("[0-9]{1,8}")) }) return null
        return Summary(fields[0].toInt(), fields[1].toInt(), fields[2].toInt(), fields[3].toInt())
    }
}
