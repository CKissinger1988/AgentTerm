package dev.clydevibe.term

/** Stable identity for persisted task state, independent of a live PTY/session ID. */
internal object AgentTaskIdentity {
    private val profileIdPattern = Regex("[A-Za-z0-9._-]{1,64}")

    fun create(profileId: String?, taskRevisionMs: Long): String? {
        val stableId = profileId?.takeIf(profileIdPattern::matches) ?: return null
        if (taskRevisionMs < 0L) return null
        return "profile:$stableId:$taskRevisionMs"
    }
}
