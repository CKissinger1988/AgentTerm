package dev.clydevibe.ui

/** Deterministic execution-path clues from retained task output. Never proves a root cause. */
internal object TaskExecutionPath {
    private const val MAX_CHARS = 60_000
    private const val MAX_LINES = 4_000
    private const val MAX_TEXT = 180
    private const val MAX_LOCATIONS = 40
    private const val MAX_TESTS = 20
    private const val MAX_TRAIL = 12

    data class SourceLocation(val path: String, val line: Int, val column: Int?, val clue: String)
    data class TestFailure(val identity: String, val clue: String)
    data class TaskEdge(val task: String, val dependency: String)
    data class Analysis(
        val failedTasks: List<String>,
        val taskTrail: List<String>,
        val sourceLocations: List<SourceLocation>,
        val testFailures: List<TestFailure>,
        val exceptionChain: List<String>,
        val cycleEdges: List<TaskEdge> = emptyList(),
    )

    private val gradleTask = Regex("""^>\s*Task\s+(\S+)(?:\s+([A-Z][A-Z-]*))?\s*$""")
    private val taskFailure = Regex("""^(?:Execution failed for task|> Task)\s+'?([:\w.-]+)'?\.?$""")
    private val executionFailed = Regex("""^Execution failed for task '([^']+)'""")
    private val tsDiagnostic = Regex("""^(.+?)\((\d+),(\d+)\):\s*error\s+(TS\d+):\s*(.+)$""")
    private val kotlinDiagnostic = Regex("""^[ew]:\s+(?:file://)?(.+?):(\d+):(\d+):?\s+(.+)$""")
    private val colonDiagnostic = Regex("""^([A-Za-z0-9_./+@-]+):(\d+)(?::(\d+))?:\s*(?:fatal\s+)?error:?\s*(.+)$""")
    private val rustArrow = Regex("""^-->\s+(.+?):(\d+):(\d+)\s*$""")
    private val pythonFrame = Regex("""^File "([^"]+)", line (\d+)(?:, in (.+))?$""")
    private val testFailure = Regex("""^([A-Za-z0-9_.$]+)\s+>\s+(.+?)\s+FAILED\s*$""")
    private val mavenDiagnostic = Regex("""^\[ERROR]\s+(.+?):\[(\d+),(\d+)]\s+(.+)$""")
    private val pytestSummaryFailure = Regex("""^FAILED\s+([^\s]+)(?:\s+-\s+.*)?$""")
    private val causedBy = Regex("""^Caused by:\s*(.+)$""")
    private val exception = Regex("""^([A-Za-z0-9_.$]+(?:Exception|Error)):\s*(.*)$""")

    // Accept only explicit Gradle cycle trees. Task execution order alone implies no dependency.
    private val treeTask = Regex("""(?::[A-Za-z0-9_.-]+)+""")
    private val treeChild = Regex("""((?:     |\|    )*)(?:\\|\+|\|)--- (:[A-Za-z0-9_.:-]+)(?: \(\*\))?""")

    private fun cycleEdges(lines: List<String>): List<TaskEdge> {
        val edges = linkedSetOf<TaskEdge>()
        val stack = mutableListOf<String>()
        var reading = false
        for (line in lines) {
            if (line.trim() == "Circular dependency between the following tasks:") {
                reading = true
                stack.clear()
                continue
            }
            if (!reading) continue
            if (stack.isEmpty()) {
                val root = line.trim()
                if (root.length <= 120 && treeTask.matches(root)) stack.add(root) else reading = false
                continue
            }
            val hit = if (line.length <= 400) treeChild.matchEntire(line.trimEnd()) else null
            if (hit == null) {
                reading = false
                continue
            }
            val depth = hit.groupValues[1].length / 5 + 1
            val name = hit.groupValues[2]
            if (depth > stack.size || depth > 20 || name.length > 120 || !treeTask.matches(name)) {
                reading = false
                continue
            }
            while (stack.size > depth) stack.removeAt(stack.lastIndex)
            edges += TaskEdge(stack.last(), name)
            if (edges.size == 20) break
            stack.add(name)
        }
        return edges.toList()
    }

    fun analyze(output: String): Analysis {
        val lines = DebugAssist.redact(output.take(MAX_CHARS)).lineSequence().take(MAX_LINES)
            .map { line ->
                if (line.any { it.isISOControl() && it != '\t' || Character.getType(it) == Character.FORMAT.toInt() }) ""
                else line
            }.toList()
        val failedTasks = linkedSetOf<String>()
        val trail = ArrayDeque<String>()
        val locations = linkedSetOf<SourceLocation>()
        val tests = linkedSetOf<TestFailure>()
        val chain = mutableListOf<String>()
        fun addLocation(path: String, line: String, column: String?, clue: String) {
            if (locations.size >= MAX_LOCATIONS) return
            val safePath = safePath(path) ?: return
            val lineNumber = line.toIntOrNull()?.takeIf { it in 1..10_000_000 } ?: return
            val col = column?.toIntOrNull()?.takeIf { it in 1..10_000 }
            locations += SourceLocation(safePath, lineNumber, col, clean(clue).ifBlank { "diagnostic location" })
        }
        for (line in lines) {
            val raw = line.trim().take(400)
            if (raw.isBlank()) continue
            gradleTask.matchEntire(raw)?.let { hit ->
                val name = hit.groupValues[1].take(160)
                val status = hit.groupValues[2]
                if ("FAILED" in status && failedTasks.size < 80) failedTasks += name
                if (trail.size >= MAX_TRAIL) trail.removeFirst()
                trail.addLast(name + if (status.isBlank()) "" else " $status")
                return@let
            }
            executionFailed.find(raw)?.let { hit -> if (failedTasks.size < 80) failedTasks += hit.groupValues[1].take(160) }
            val colonHit = colonDiagnostic.matchEntire(raw)
            val tsHit = tsDiagnostic.matchEntire(raw)
            val kotlinHit = kotlinDiagnostic.matchEntire(raw)
            val rustHit = rustArrow.matchEntire(raw)
            val pythonHit = pythonFrame.matchEntire(raw)
            val mavenHit = mavenDiagnostic.matchEntire(raw)
            when {
                tsHit != null -> addLocation(tsHit.groupValues[1], tsHit.groupValues[2], tsHit.groupValues[3],
                    tsHit.groupValues[4] + ": " + tsHit.groupValues[5])
                kotlinHit != null && looksLikePath(kotlinHit.groupValues[1]) ->
                    addLocation(kotlinHit.groupValues[1], kotlinHit.groupValues[2], kotlinHit.groupValues[3], kotlinHit.groupValues[4])
                colonHit != null && looksLikePath(colonHit.groupValues[1]) ->
                    addLocation(colonHit.groupValues[1], colonHit.groupValues[2], colonHit.groupValues[3].ifBlank { null }, colonHit.groupValues[4])
                rustHit != null && looksLikePath(rustHit.groupValues[1]) ->
                    addLocation(rustHit.groupValues[1], rustHit.groupValues[2], rustHit.groupValues[3], "Rust diagnostic location")
                pythonHit != null && looksLikePath(pythonHit.groupValues[1]) ->
                    addLocation(pythonHit.groupValues[1], pythonHit.groupValues[2], null,
                        if (pythonHit.groupValues[3].isBlank()) "Python traceback frame" else "Python frame: ${pythonHit.groupValues[3]}")
                mavenHit != null && looksLikePath(mavenHit.groupValues[1]) ->
                    addLocation(mavenHit.groupValues[1], mavenHit.groupValues[2], mavenHit.groupValues[3], mavenHit.groupValues[4])
            }
            testFailure.matchEntire(raw)?.let { hit ->
                if (tests.size < MAX_TESTS) tests += TestFailure((hit.groupValues[1] + " > " + hit.groupValues[2]).take(220), "test failed")
            }
            pytestSummaryFailure.matchEntire(raw)?.let { hit ->
                val identity = hit.groupValues[1]
                val rawPath = identity.substringBefore("::")
                val safeTestPath = safePath(rawPath)
                val node = identity.substringAfter("::", "")
                val nodeMatch = pytestNode.matchEntire(node)
                if (safeTestPath != null && safeTestPath.endsWith(".py") && nodeMatch != null) {
                    // Parameter values can contain user data; keep the test node while masking values.
                    val safeIdentity = safeTestPath + "::" + nodeMatch.groupValues[1] +
                        if (nodeMatch.groupValues[2].isEmpty()) "" else "[parameter]"
                    if (tests.size < MAX_TESTS) tests += TestFailure(safeIdentity.take(220), "pytest short-summary failure")
                }
            }
            causedBy.matchEntire(raw)?.let { hit -> addChain(chain, "Caused by: " + hit.groupValues[1]) }
            exception.matchEntire(raw)?.let { hit ->
                val detail = hit.groupValues[2]
                addChain(chain, hit.groupValues[1] + if (detail.isBlank()) "" else ": $detail")
            }
            taskFailure.matchEntire(raw)?.let { hit ->
                if ("FAILED" in raw && failedTasks.size < 80) failedTasks += hit.groupValues[1].take(160)
            }
        }
        return Analysis(failedTasks.toList(), trail.toList(), locations.toList(), tests.toList(), chain.toList(), cycleEdges(lines))
    }

    fun render(analysis: Analysis): String = buildString {
        appendLine("Execution-path clues (bounded, redacted; not a verified root cause):")
        appendLine("Failed tasks: " + if (analysis.failedTasks.isEmpty()) "none identified" else analysis.failedTasks.joinToString(", "))
        if (analysis.taskTrail.isNotEmpty()) appendLine("Task trail (last ${analysis.taskTrail.size}): " + analysis.taskTrail.joinToString(" -> "))
        if (analysis.cycleEdges.isNotEmpty()) {
            appendLine("Reported Gradle cycle edges (task → dependency)")
            analysis.cycleEdges.forEach { appendLine(" • ${it.task} → ${it.dependency}") }
        }
        if (analysis.sourceLocations.isEmpty()) appendLine("Source locations: none identified")
        else {
            appendLine("Source locations (${analysis.sourceLocations.size}):")
            analysis.sourceLocations.take(20).forEach { location ->
                append(" • ").append(location.path).append(':').append(location.line)
                location.column?.let { append(':').append(it) }
                append(" — ").append(location.clue).appendLine()
            }
            if (analysis.sourceLocations.size > 20) appendLine("Only the first 20 of ${analysis.sourceLocations.size} locations are shown.")
        }
        if (analysis.testFailures.isNotEmpty()) {
            appendLine("Failed tests (${analysis.testFailures.size}):")
            analysis.testFailures.take(10).forEach { append(" • ").append(it.identity).append(" — ").appendLine(it.clue) }
            if (analysis.testFailures.size > 10) appendLine("Only the first 10 failed tests are shown.")
        }
        if (analysis.exceptionChain.isNotEmpty()) {
            appendLine("Exception chain clues (${analysis.exceptionChain.size}):")
            analysis.exceptionChain.take(6).forEach { appendLine(" • $it") }
        }
        append("Clues depend on retained output format; absence does not establish success or cause.")
    }

    private fun addChain(chain: MutableList<String>, value: String) {
        val entry = clean(value)
        if (entry.isNotBlank() && entry !in chain && chain.size < 6) chain += entry
    }

    private fun clean(value: String): String = value.replace(Regex("""\s+"""), " ").trim().take(MAX_TEXT)

    private fun looksLikePath(value: String): Boolean =
        value.length in 1..300 && (value.contains('/') || value.contains('.')) && value.none { it.isWhitespace() }

    private val pytestNode = Regex("""^([A-Za-z_][A-Za-z0-9_.-]*(?:::[A-Za-z_][A-Za-z0-9_.-]*)*)(?:\[([^\[\]]*)])?$""")

    private fun safePath(raw: String): String? {
        val path = raw.removePrefix("file://").replace('\\', '/').trim()
        if (path.length !in 1..300 || path.startsWith('/') || Regex("""^[A-Za-z]:""").containsMatchIn(path)) return null
        val segments = path.split('/')
        if (segments.any { it.isEmpty() || it.startsWith('.') || it.any { ch -> ch.isISOControl() || Character.getType(ch) == Character.FORMAT.toInt() } }) return null
        return path
    }
}
