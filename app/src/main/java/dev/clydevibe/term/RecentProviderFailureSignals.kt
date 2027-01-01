package dev.clydevibe.term

/** Volatile line-local hints for an explicit owner review. No raw output is persisted or returned. */
internal class RecentProviderFailureSignals {
    data class Signal(val failure: ProviderFailoverPolicy.FailureClass, val observedAtMs: Long)

    companion object {
        const val MAX_AGE_MS = 120_000L
        private const val MAX_LINE = 1024
        private val markers = listOf("limit", "quota", "credit", "429", "requests", "unauthorized",
            "authentication", "login", "api key", "timed out", "timeout", "network", "connection",
            "dns", "tool", "mcp", "provider", "service", "failed")
    }

    private enum class Escape { NONE, ESC, CSI, OSC, OSC_ESC }
    private var escape = Escape.NONE
    private val line = StringBuilder()
    private var discarded = false
    private var lineAt = 0L
    private var last: Signal? = null

    @Synchronized fun reset() {
        escape = Escape.NONE
        line.setLength(0)
        discarded = false
        lineAt = 0
        last = null
    }

    private fun classifyLine(): Signal? {
        if (discarded || escape != Escape.NONE || lineAt <= 0 || line.isEmpty()) return null
        val text = line.toString()
        val lower = text.lowercase()
        if (markers.none { lower.contains(it) }) return null
        val failure = ProviderFailoverPolicy.classify(text)
        return if (failure == ProviderFailoverPolicy.FailureClass.UNKNOWN) null else Signal(failure, lineAt)
    }

    private fun endLine() {
        classifyLine()?.let { last = it }
        line.setLength(0)
        discarded = false
        lineAt = 0
    }

    /** Only ASCII diagnostic text is relevant to the policy. Control sequences cannot join lines. */
    @Synchronized fun append(bytes: ByteArray, count: Int, nowMs: Long) {
        if (count <= 0 || nowMs <= 0) return
        // A paused or clock-invalid partial line must not combine with fresh text.
        if (lineAt > 0 && (nowMs < lineAt || nowMs - lineAt > MAX_AGE_MS)) discarded = true
        for (i in 0 until minOf(count, bytes.size)) {
            val c = (bytes[i].toInt() and 255).toChar()
            when (escape) {
                Escape.ESC -> {
                    escape = when (c) {
                        '[' -> Escape.CSI
                        ']' -> Escape.OSC
                        else -> { discarded = true; Escape.NONE }
                    }
                    continue
                }
                Escape.CSI -> {
                    if (c.code in 0x40..0x7e) {
                        // SGR colors are harmless. Cursor movement/erase can splice unrelated text.
                        if (c != 'm') discarded = true
                        escape = Escape.NONE
                    }
                    continue
                }
                Escape.OSC -> {
                    if (c == '\u0007') { escape = Escape.NONE; discarded = true }
                    else if (c == '\u001b') escape = Escape.OSC_ESC
                    continue
                }
                Escape.OSC_ESC -> {
                    if (c == '\\') { escape = Escape.NONE; discarded = true }
                    else escape = Escape.OSC
                    continue
                }
                Escape.NONE -> Unit
            }
            when {
                c == '\u001b' -> escape = Escape.ESC
                c == '\n' || c == '\r' -> endLine()
                c == '\t' -> if (!discarded) {
                    if (line.length >= MAX_LINE) discarded = true else { line.append(' '); lineAt = nowMs }
                }
                c.code in 0x20..0x7e -> if (!discarded) {
                    if (line.length >= MAX_LINE) discarded = true else { line.append(c); lineAt = nowMs }
                }
                c.code >= 0x80 -> if (!discarded) {
                    if (line.length >= MAX_LINE) discarded = true else { line.append(' '); lineAt = nowMs }
                }
                else -> discarded = true
            }
        }
    }

    /** Drop the temporary line buffer when the PTY closes, retaining only a category and time. */
    @Synchronized fun finish() {
        endLine()
        escape = Escape.NONE
    }

    @Synchronized fun recent(nowMs: Long): Signal? {
        val candidate = classifyLine() ?: last
        return candidate?.takeIf { nowMs >= it.observedAtMs && nowMs - it.observedAtMs <= MAX_AGE_MS }
    }
}
