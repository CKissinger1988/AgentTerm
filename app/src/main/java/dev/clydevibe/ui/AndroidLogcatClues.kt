package dev.clydevibe.ui

/** Bounded crash and ANR clues from an already-read logcat capture. Matches are clues, not verified causes. */
internal object AndroidLogcatClues {
    private const val MAX_CLUES = 20
    private const val MAX_EXCERPT_CHARS = 240
    private const val PACKAGE_LOOKAHEAD_LINES = 8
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
        val rawClues = mutableListOf<Clue>()
        lines.forEachIndexed { index, line ->
            if (rawClues.size >= MAX_CLUES) return@forEachIndexed
            val kind = classify(line) ?: return@forEachIndexed
            val excerpt = excerpt(line) ?: return@forEachIndexed
            rawClues += Clue(index + 1, kind, excerpt)
        }

        val clues = if (filter.isEmpty()) {
            rawClues
        } else {
            rawClues.filter { clue ->
                val start = clue.lineNumber - 1
                val endExclusive = minOf(lines.size, start + 1 + PACKAGE_LOOKAHEAD_LINES)
                (start until endExclusive).any { lines[it].contains(filter) }
            }
        }

        return Result(
            available = true,
            clues = clues,
            packageFilterChecked = filter.isNotEmpty(),
        )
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
            if (result.clues.size >= MAX_CLUES) {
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
        if (PROCESS_DIED.containsMatchIn(line) || line.contains("has died")) return Kind.DIED
        return null
    }

    private fun excerpt(line: String): String? {
        val trimmed = line.trim().filterNot { it.isISOControl() }
        if (trimmed.isEmpty()) return null
        val redacted = DebugAssist.redact(trimmed).take(MAX_EXCERPT_CHARS)
        if (redacted.isBlank() || REDACTION_ONLY.matches(redacted.trim())) return null
        return redacted
    }
}