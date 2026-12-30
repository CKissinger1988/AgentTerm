package dev.clydevibe.ui

/** Deterministic, bounded log evidence. Matches are clues, never verified root causes. */
internal object TaskLogTriage {
    private const val MAX_CHARS = 60_000
    private const val MAX_LINES = 4_000
    private const val MAX_EXAMPLES = 3
    private const val MAX_EVIDENCE_CHARS = 220
    private data class Rule(val label: String, val pattern: Regex)

    private val rules = listOf(
        Rule("Environment / permissions", Regex("(?i)command not found|permission denied|no space left on device|read-only file system|exec format error|cannot allocate memory|unsupported class file major version|SDK location not found")),
        Rule("Dependency / resolution", Regex("(?i)could not resolve|could not find artifact|moduleNotFoundError|cannot find module|no matching distribution|unable to locate package|unresolved reference|failed to resolve")),
        Rule("Test assertion / failure", Regex("(?i)assertionError|AssertionFailedError|^FAILED\\s+|^FAIL\\s+|expected:.*(?:but was|actual:)|tests? failed|failing tests?")),
        Rule("Source / compiler diagnostic", Regex("(?i)^(?:e:|error\\s*(?:\\[E[0-9]+]|TS[0-9]+|:)|fatal error:)|:[0-9]+(?::[0-9]+)?:\\s*(?:fatal )?error\\b|syntaxError|typeError")),
        Rule("Exception / cause", Regex("(?i)^caused by:|^traceback \\(most recent call last\\):|(?:[A-Za-z0-9_.$]+Exception|[A-Za-z0-9_.$]+Error):|^npm (?:ERR!|error)\\b")),
        Rule("Build task failure", Regex("(?i)^FAILURE:|^BUILD FAILED|^.*Task .* FAILED$|^Execution failed for task|^error: could not compile")),
    )

    /** Retain a small beginning and a larger end; early diagnostics survive long build output. */
    class Capture {
        private val first = StringBuilder()
        private val tail = StringBuilder()
        private var length = 0L
        fun append(chunk: String) {
            length += chunk.length
            if (first.length < 8_000) first.append(chunk.take(8_000 - first.length))
            tail.append(chunk)
            if (tail.length > MAX_CHARS) tail.delete(0, tail.length - MAX_CHARS)
        }

        fun snapshot(): String {
            if (length <= MAX_CHARS) return tail.toString()
            return first.toString() + "\n[Earlier and later output retained; middle omitted]\n" + tail.takeLast(51_000)
        }
    }

    fun summarize(output: String): String {
        val safe = DebugAssist.redact(output.take(MAX_CHARS)).lineSequence()
            .take(MAX_LINES).map { line -> line.trim().filterNot { it.isISOControl() }.take(MAX_EVIDENCE_CHARS) }
        val matches = rules.map { linkedMapOf<String, Int>() }
        for (line in safe) {
            if (line.isBlank()) continue
            val index = rules.indexOfFirst { it.pattern.containsMatchIn(line) }
            if (index < 0) continue
            val examples = matches[index]
            if (line in examples) examples[line] = examples.getValue(line) + 1
            else if (examples.size < MAX_EXAMPLES) examples[line] = 1
        }
        return buildString {
            appendLine("Pattern-matched clues in retained output (not a verified root cause):")
            if (matches.all { it.isEmpty() }) appendLine("No supported diagnostic pattern found. Inspect the retained output.")
            rules.forEachIndexed { index, rule ->
                if (matches[index].isNotEmpty()) {
                    appendLine(rule.label)
                    matches[index].forEach { (line, count) ->
                        append(" • ").append(line)
                        if (count > 1) append(" (repeated $count times)")
                        appendLine()
                    }
                }
            }
            append("Examples are limited; absence of a match does not establish success.")
        }
    }
}
