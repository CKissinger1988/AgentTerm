package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/** Pure rules for explicit provider quota failover. This never submits or retries a task. */
object ProviderFailoverPolicy {
    enum class FailureClass { QUOTA, AUTHENTICATION, NETWORK, PROVIDER, TOOL, TASK, UNKNOWN }

    data class Provider(
        val kind: SessionKind,
        val enabled: Boolean = true,
        val cooldownUntilMs: Long = 0L,
    )

    fun classify(message: String): FailureClass {
        val value = message.trim().lowercase()
        if (value.isEmpty()) return FailureClass.UNKNOWN
        val quota = listOf(
            Regex("\\b(?:usage|rate|request|message|token) limit\\b.*\\b(?:reached|exceeded)\\b"),
            Regex("\\bexceeded (?:the |your )?(?:usage|rate|request|message|token) limit\\b"),
            Regex("\\b(?:quota|credits?) (?:has been |was )?(?:exceeded|exhausted)\\b"),
            Regex("\\binsufficient[_ ]quota\\b"),
            Regex("\\b429\\b.*\\b(?:quota|rate|usage|limit)\\b"),
            Regex("\\btoo many requests\\b.*\\b(?:quota|limit|try again later)\\b"),
            Regex("\\b(?:plan|billing) limit(?: has been| was)?\\s+(?:reached|exceeded|exhausted)\\b"),
            Regex("\\b(?:reached|exceeded|exhausted)\\s+(?:the |your )?(?:plan|billing) limit\\b"),
        )
        if (quota.any { it.containsMatchIn(value) }) return FailureClass.QUOTA
        if (listOf("unauthorized", "authentication required", "login required", "invalid api key").any(value::contains))
            return FailureClass.AUTHENTICATION
        if (listOf("timed out", "timeout", "network unavailable", "connection refused", "dns").any(value::contains))
            return FailureClass.NETWORK
        if (listOf("tool failed", "mcp error", "tool execution").any(value::contains))
            return FailureClass.TOOL
        if (listOf("provider unavailable", "service unavailable", "provider error").any(value::contains))
            return FailureClass.PROVIDER
        if (listOf("task failed", "build failed", "test failed").any(value::contains))
            return FailureClass.TASK
        return FailureClass.UNKNOWN
    }

    /** Select the next enabled, non-cooled-down provider after current, wrapping once. */
    fun next(
        order: List<Provider>,
        current: SessionKind,
        nowMs: Long,
        attempted: Set<SessionKind> = emptySet(),
    ): SessionKind? {
        if (current == SessionKind.SHELL || order.isEmpty()) return null
        // Conflicting enabled flags or cooldowns make routing ambiguous.
        if (order.distinctBy { it.kind }.size != order.size) return null
        val start = order.indexOfFirst { it.kind == current }
        val candidates = if (start < 0) order else
            (1..order.size).map { order[(start + it) % order.size] }
        return candidates.firstOrNull {
            it.enabled && it.kind != SessionKind.SHELL && it.kind != current && it.kind !in attempted && it.cooldownUntilMs <= nowMs
        }?.kind
    }

    fun shouldFailOver(failure: FailureClass, enabled: Boolean): Boolean =
        enabled && failure == FailureClass.QUOTA
}
