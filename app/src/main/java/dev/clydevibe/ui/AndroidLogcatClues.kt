package dev.clydevibe.ui

/** Bounded crash and ANR clues from an already-read logcat capture. Matches are clues, not verified causes. */
internal object AndroidLogcatClues {
    private const val MAX_CLUES = 20
    private const val MAX_EXCERPT_CHARS = 240
    private const val PACKAGE_LOOKAHEAD_LINES = 8
    private const val WINDOW_LINES_BEFORE = 8
    private const val WINDOW_LINES_AFTER = 8
    private val PACKAGE_ID = Regex("""^[a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z][a-zA-Z0-9_]*)+$""")
    private val PROCESS_DIED = Regex("""Process\s+\S+.*\bdied\b""")
    private val REDACTION_ONLY = Regex("""^(?:\[REDACTED(?:_CREDENTIAL|_PRIVATE_KEY)?\]\s*)+$""")

    enum class Kind(val label: String) {
        FATAL("fatal"),
        RUNTIME("runtime"),
        ANR("anr"),
        DIED("died"),
    }

    data class Clue(
        val lineNumber: Int,
        val kind: Kind,
        val excerpt: String,
    )

    data class Result(
        val available: Boolean,
        val clues: List<Clue> = emptyList(),
        val packageFilterChecked: Boolean = false,
        val truncated: Boolean = false,
        val detail: String? = null,
    )

    data class WindowResult(
        val available: Boolean,
        val text: String? = null,
        val detail: String? = null,
    )

    fun extract(captureText: String, packageFilter: String? = null): Result {
        val bytes = runCatching { captureText.toByteArray(Charsets.UTF_8).size }.getOrDefault(Int.MAX_VALUE)
        if (captureText.isEmpty() || bytes > DeviceTestHistory.MAX_CAPTURE_LOG_BYTES) {
            return Result(false, detail = "Logcat capture is empty or exceeds the safety limit.")
        }
        val filter = packageFilter?.trim().orEmpty()
        if (filter.isNotEmpty() && !PACKAGE_ID.matches(filter)) {
            return Result(false, detail = "Application ID is invalid; clue extraction was not run.")
        }

        val lines = captureText.lineSequence().toList()
        val matched = mutableListOf<Clue>()
        lines.forEachIndexed { index, line ->
            val kind = classify(line) ?: return@forEachIndexed
            val excerpt = excerpt(line) ?: return@forEachIndexed
            if (filter.isNotEmpty() && !mentionsPackage(lines, index, filter)) return@forEachIndexed
            matched += Clue(index + 1, kind, excerpt)
        }
        val truncated = matched.size > MAX_CLUES
        return Result(
            available = true,
            clues = matched.take(MAX_CLUES),
            packageFilterChecked = filter.isNotEmpty(),
            truncated = truncated,
        )
    }

    private fun mentionsPackage(lines: List<String>, start: Int, filter: String): Boolean {
        val token = Regex("(?<![A-Za-z0-9_.])${Regex.escape(filter)}(?![A-Za-z0-9_.])")
        val endExclusive = minOf(lines.size, start + 1 + PACKAGE_LOOKAHEAD_LINES)
        return (start until endExclusive).any { token.containsMatchIn(lines[it]) }
    }

    fun lineWindow(
        captureText: String,
        lineNumber: Int,
        kind: Kind,
        packageFilter: String? = null,
    ): WindowResult {
        if (lineNumber < 1) {
            return WindowResult(false, detail = "Clue line number is out of range for this capture.")
        }
        val extraction = extract(captureText, packageFilter)
        if (!extraction.available) {
            return WindowResult(false, detail = extraction.detail ?: "Crash clue context is unavailable.")
        }
        if (extraction.clues.none { it.lineNumber == lineNumber && it.kind == kind }) {
            return WindowResult(
                false,
                detail = "Selected clue is no longer present in this capture; context was not shown.",
            )
        }
        val lines = captureText.lineSequence().toList()
        if (lineNumber > lines.size) {
            return WindowResult(false, detail = "Clue line number is out of range for this capture.")
        }
        val clueIndex = lineNumber - 1
        val start = maxOf(0, clueIndex - WINDOW_LINES_BEFORE)
        val endExclusive = minOf(lines.size, clueIndex + WINDOW_LINES_AFTER + 1)
        return WindowResult(
            available = true,
            text = formatWindow(lineNumber, kind, extraction.packageFilterChecked, lines, start, endExclusive, clueIndex),
        )
    }

    private fun formatWindow(
        lineNumber: Int,
        kind: Kind,
        packageFilterChecked: Boolean,
        lines: List<String>,
        start: Int,
        endExclusive: Int,
        clueIndex: Int,
    ): String = buildString {
        appendLine(
            "Saved-capture context for a pattern-matched clue " +
                "(clues only — not a verified root cause, not instrumentation, and not UI or hardware acceptance):"
        )
        append("Clue: L").append(lineNumber).append(" · ").appendLine(kind.label)
        if (packageFilterChecked) {
            appendLine("Application ID filter: checked.")
        } else {
            appendLine("Application ID filter: not checked.")
        }
        appendLine()
        for (index in start until endExclusive) {
            val formatted = formatWindowLine(lines[index]) ?: continue
            val marker = if (index == clueIndex) ">" else " "
            append(marker).append("L").append(index + 1).append(' ').appendLine(formatted)
        }
    }

    fun format(result: Result): String = buildString {
        if (!result.available) {
            append(result.detail ?: "Crash clue extraction is unavailable.")
            return@buildString
        }
        appendLine(
            "Pattern-matched crash and ANR clues from this saved capture " +
                "(clues only — not a verified root cause, not instrumentation, and not UI or hardware acceptance):"
        )
        if (result.packageFilterChecked) {
            appendLine("Application ID filter: checked.")
        } else {
            appendLine("Application ID filter: not checked.")
        }
        if (result.clues.isEmpty()) {
            appendLine("No crash or ANR clues matched this capture.")
        } else {
            result.clues.forEach { clue ->
                append("L").append(clue.lineNumber).append(" · ").append(clue.kind.label).append(" · ")
                appendLine(clue.excerpt)
            }
            if (result.truncated) {
                appendLine("Clue list capped at $MAX_CLUES matches.")
            }
        }
    }

    private fun classify(line: String): Kind? {
        if (line.contains("FATAL EXCEPTION")) return Kind.FATAL
        if (line.contains("AndroidRuntime") &&
            (line.contains("FATAL") || line.contains("Exception") || line.contains("Error"))
        ) {
            return Kind.RUNTIME
        }
        if (line.contains("ANR in ")) return Kind.ANR
        if (PROCESS_DIED.containsMatchIn(line) || (line.contains("Process") && line.contains("has died"))) return Kind.DIED
        return null
    }

    private fun excerpt(line: String): String? = formatWindowLine(line)?.takeIf {
        it.isNotBlank() && !REDACTION_ONLY.matches(it.trim())
    }

    private fun formatWindowLine(line: String): String? {
        val trimmed = line.trim().filterNot { it.isISOControl() }
        if (trimmed.isEmpty()) return null
        val redacted = DebugAssist.redact(trimmed).take(MAX_EXCERPT_CHARS)
        return redacted.ifBlank { null }
    }
}
