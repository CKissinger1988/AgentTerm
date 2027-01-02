package dev.clydevibe.ui

import java.nio.ByteBuffer
import java.util.Base64

/** Bounded local status detail for a paused recipe. Contents never enter saved history. */
internal object WorkflowBudgetPaths {
    const val MAX_OUTPUT = 350_000
    private const val PREFIX = "CV_BUDGET_PATHS_1 "
    data class Entry(val status: String, val path: String)
    data class Details(val count: Int, val entries: List<Entry>)

    // Use the same bounded Git helper and environment as the budget measurement.
    val command: String = "/usr/bin/python3 -I -c " + quote(
        "import runpy,base64,sys; m=runpy.run_path('/usr/local/bin/clydevibe-handoff-snapshot'); " +
            "data=m['git']('status','--porcelain=v1','-z','--untracked-files=all','--no-renames','--ignore-submodules=none'); " +
            "sys.exit(1) if len(data)>250000 else None; " +
            "print('CV_BUDGET_PATHS_1 '+base64.b64encode(data).decode('ascii'))"
    )

    private fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"

    fun parse(output: String): Details? = runCatching {
        require(output.length <= MAX_OUTPUT)
        val line = output.trimEnd('\n', '\r')
        require(line.startsWith(PREFIX))
        val encoded = line.removePrefix(PREFIX)
        val bytes = Base64.getDecoder().decode(encoded)
        require(Base64.getEncoder().encodeToString(bytes) == encoded)
        val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        require(text.isEmpty() || text.endsWith('\u0000'))
        val rows = if (text.isEmpty()) emptyList() else text.dropLast(1).split('\u0000')
        require(rows.size <= 100_000)
        val paths = mutableSetOf<String>()
        val entries = rows.map { row ->
            require(row.length >= 4 && row[2] == ' ')
            val status = row.substring(0, 2)
            require(status.all { it in " MADRCUT?!" } && status != "  " && '!' !in status)
            val path = row.substring(3)
            require(path.length <= 4096 && !path.startsWith('/') &&
                path.split('/').none { it.isEmpty() || it == "." || it == ".." })
            require(paths.add(path))
            Entry(status, path)
        }
        Details(entries.size, entries.sortedBy { it.path }.take(100))
    }.getOrNull()

    fun describe(details: Details): String = buildString {
        appendLine("Changed paths · ${details.count}")
        appendLine("Status columns show index and working tree. ?? means untracked.")
        details.entries.forEach { entry ->
            val safe = buildString {
                entry.path.forEach { c ->
                    if (c.isISOControl() || c in '\u202a'..'\u202e' || c in '\u2066'..'\u2069')
                        append("\\u" + c.code.toString(16).padStart(4, '0'))
                    else append(c)
                }
            }
            appendLine("${entry.status}  " + if (safe.length <= 160) safe else safe.take(160) + "…")
        }
        if (details.count > details.entries.size) appendLine("… ${details.count - details.entries.size} more")
    }
}
