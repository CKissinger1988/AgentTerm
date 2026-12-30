package dev.clydevibe.voice

/** Produces a short, explicitly requested spoken summary of recent terminal output. */
internal object TerminalSpeechSupport {
    private val bearer = Regex("(?i)(authorization\\s*:\\s*bearer\\s+)\\S+")
    private val namedSecret = Regex("(?i)((?:api[_-]?key|access[_-]?token|refresh[_-]?token|password|secret)\\s*[:=]\\s*)[^\\s,;]+")
    private val providerToken = Regex("(?i)\\b(?:sk-[A-Za-z0-9_-]{12,}|gh[pousr]_[A-Za-z0-9_]{20,})\\b")
    private val privateKey = Regex("(?s)(-----BEGIN [A-Z ]*PRIVATE KEY-----).*?(-----END [A-Z ]*PRIVATE KEY-----)")

    fun summarize(output: String): String {
        val redacted = output
            .replace(privateKey, "$1[private key redacted]$2")
            .replace(bearer, "$1[redacted]")
            .replace(namedSecret, "$1[redacted]")
            .replace(providerToken, "[credential redacted]")
        return redacted.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
            .takeLast(10)
            .joinToString(". ")
            .take(1000)
    }
}
