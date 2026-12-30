package dev.clydevibe.ui

import java.util.Locale

/** Parses bounded procps output and builds identity-checked, graceful process-stop commands. */
internal object ProcessInventoryRules {
    data class Entry(
        val pid: Int,
        val ppid: Int,
        val state: String,
        val elapsed: String,
        val cpuPercent: String,
        val memoryPercent: String,
        val comm: String,
        val commandLine: String,
    )

    private val row = Regex("""^\s*(\d+)\s+(\d+)\s+(\S+)\s+(\S+)\s+([0-9.]+)\s+([0-9.]+)\s+(\S+)\s+(.+)$""")
    private val protectedNames = setOf(
        "init", "systemd", "zygote", "zygote64", "system_server",
        "app_process", "app_process64", "proot", "proot-loader",
    )

    fun parse(output: String): List<Entry> = output.lineSequence()
        .mapNotNull { line ->
            val match = row.matchEntire(line.trimEnd()) ?: return@mapNotNull null
            val pid = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            val ppid = match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
            val comm = match.groupValues[7]
            val commandLine = match.groupValues[8].trim()
            if (commandLine.isBlank() || commandLine.length > 2048 ||
                commandLine.any { it.isISOControl() } || comm.any { it.isISOControl() }
            ) return@mapNotNull null
            Entry(
                pid = pid,
                ppid = ppid,
                state = match.groupValues[3],
                elapsed = match.groupValues[4],
                cpuPercent = match.groupValues[5],
                memoryPercent = match.groupValues[6],
                comm = comm,
                commandLine = commandLine,
            )
        }
        .take(60)
        .toList()

    fun isProtected(entry: Entry): Boolean {
        val name = entry.comm.lowercase(Locale.ROOT)
        return entry.pid <= 1 ||
            name in protectedNames ||
            name.startsWith("com.android.") ||
            name.startsWith("com.samsung.") ||
            name.startsWith("com.sec.") ||
            name.startsWith("com.google.") ||
            name.startsWith("com.qualcomm.") ||
            name.startsWith("android.") ||
            name.startsWith("dev.clydevibe") ||
            name.startsWith("com.clydevibe")
    }

    fun stopCommand(entry: Entry): String {
        require(!isProtected(entry)) { "This system process is protected from the stop action." }
        require(entry.pid > 1) { "PID must be greater than 1." }
        require(entry.commandLine.isNotBlank() && entry.commandLine.length <= 2048 &&
            entry.commandLine.none { it.isISOControl() }) { "Process command is not safe to verify." }

        val expected = shellQuote(entry.commandLine)
        val expectedElapsed = shellQuote(entry.elapsed)
        return "pid=${entry.pid}; expected=$expected; expected_elapsed=$expectedElapsed; " +
            "current=\$(ps -ww -p \"\$pid\" -o args= 2>/dev/null | sed -n '1p'); " +
            "current_elapsed=\$(ps -ww -p \"\$pid\" -o etime= 2>/dev/null | tr -d ' '); " +
            "if [ -z \"\$current\" ] || [ -z \"\$current_elapsed\" ]; then echo 'Process already exited'; exit 1; fi; " +
            "if [ \"\$current\" != \"\$expected\" ] || [ \"\$current_elapsed\" != \"\$expected_elapsed\" ]; then echo 'PID identity changed; refusing to signal'; exit 1; fi; " +
            "kill -TERM \"\$pid\" && echo 'Sent SIGTERM to PID \$pid'"
            "kill -TERM \"\$pid\" && echo 'Sent SIGTERM to PID \$pid'"
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
