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
        val startedAt: String? = null,
    )

    private val row = Regex("""^\s*(\d+)\s+(\d+)\s+(\S+)\s+(\S+)\s+([0-9.]+)\s+([0-9.]+)\s+(?:(\w{3}\s+\w{3}\s+\d{1,2}\s+\d{2}:\d{2}:\d{2}\s+\d{4})\s+)?(\S+)\s+(.+)$""")
    private val startStamp = Regex("""[A-Za-z]{3} [A-Za-z]{3} \d{1,2} \d{2}:\d{2}:\d{2} \d{4}""")
    private fun normalizeStart(value: String): String = value.trim().replace(Regex("""\s+"""), " ")

    const val SNAPSHOT_COMMAND = "if command -v ps >/dev/null 2>&1; then " +
        "printf 'PID  PPID  STATE  ELAPSED  CPU%%  MEM%%  STARTED  COMMAND\\n'; " +
        "LC_ALL=C COLUMNS=220 ps -ww -eo pid,ppid,stat,etime,pcpu,pmem,lstart,comm,args --sort=-pcpu --no-headers | head -n 60; " +
        "else echo 'procps is not installed. Install the Core CLI / environment tools first.'; exit 127; fi"
    private val protectedNames = setOf(
        "init", "systemd", "zygote", "zygote64", "system_server",
        "app_process", "app_process64", "proot", "proot-loader",
    )

    fun parse(output: String): List<Entry> = output.lineSequence()
        .mapNotNull { line ->
            val match = row.matchEntire(line.trimEnd()) ?: return@mapNotNull null
            val pid = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            val ppid = match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
            val startedAt = normalizeStart(match.groupValues[7]).takeIf { startStamp.matches(it) }
            val comm = match.groupValues[8]
            val commandLine = match.groupValues[9].trim()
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
                startedAt = startedAt,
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

    fun canStop(entry: Entry): Boolean = !isProtected(entry) && entry.startedAt?.let(startStamp::matches) == true

    fun stopCommand(entry: Entry): String {
        require(!isProtected(entry)) { "This system process is protected from the stop action." }
        require(entry.pid > 1) { "PID must be greater than 1." }
        require(entry.commandLine.isNotBlank() && entry.commandLine.length <= 2048 &&
            entry.commandLine.none { it.isISOControl() }) { "Process command is not safe to verify." }

        val expected = shellQuote(entry.commandLine)
        require(canStop(entry)) { "Refresh the inventory to obtain a stable process start identity." }
        val expectedStart = shellQuote(entry.startedAt!!)
        val expectedComm = shellQuote(entry.comm)
        // Use a stable start timestamp, not elapsed time (which changes while approval is pending).
        // Rechecking the command name also prevents signalling a process that has since exec'd.
        return "pid=${entry.pid}; expected=$expected; expected_start=$expectedStart; expected_comm=$expectedComm; " +
            "current=\$(LC_ALL=C ps -ww -p \"\$pid\" -o args= 2>/dev/null | sed -n '1p'); " +
            "current_comm=\$(LC_ALL=C ps -ww -p \"\$pid\" -o comm= 2>/dev/null | sed -n '1p'); " +
            "current_start=\$(LC_ALL=C ps -ww -p \"\$pid\" -o lstart= 2>/dev/null | sed -E 's/[[:space:]]+/ /g; s/^ //; s/ $//'); " +
            "if [ -z \"\$current\" ] || [ -z \"\$current_start\" ]; then echo 'Process already exited'; exit 1; fi; " +
            "if [ \"\$current\" != \"\$expected\" ] || [ \"\$current_start\" != \"\$expected_start\" ] || [ \"\$current_comm\" != \"\$expected_comm\" ]; then echo 'PID identity changed; refusing to signal'; exit 1; fi; " +
            "kill -TERM \"\$pid\" && echo 'Sent SIGTERM to PID \$pid'"
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
