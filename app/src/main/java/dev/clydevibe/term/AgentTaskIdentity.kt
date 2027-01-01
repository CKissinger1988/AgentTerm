package dev.clydevibe.term

/** Stable identity for persisted task state, independent of a live PTY/session ID. */
internal object AgentTaskIdentity {
    private val profileIdPattern = Regex("[A-Za-z0-9._-]{1,64}")

    private val lineagePattern = Regex("profile:([A-Za-z0-9._-]{1,64}):([0-9]{1,19})")

    fun validLineage(value: String?): String? {
        val match = value?.let(lineagePattern::matchEntire) ?: return null
        val revision = match.groupValues[2].toLongOrNull() ?: return null
        return value.takeIf { create(match.groupValues[1], revision) == it }
    }

    fun lineage(stored: String?, profileId: String?, revisionMs: Long): String? =
        validLineage(stored) ?: create(profileId, revisionMs)

    /** Revisions invalidate previews; a continuing task keeps its attempt history. */
    fun forUpdate(
        previousLineage: String?,
        previousTitle: String?,
        newTitle: String?,
        profileId: String?,
        revisionMs: Long,
        inherited: String? = null,
    ): String? {
        if (newTitle.isNullOrBlank()) return null
        return validLineage(inherited)
            ?: validLineage(previousLineage).takeIf { previousTitle == newTitle }
            ?: create(profileId, revisionMs)
    }

    fun create(profileId: String?, taskRevisionMs: Long): String? {
        val stableId = profileId?.takeIf(profileIdPattern::matches) ?: return null
        if (taskRevisionMs < 0L) return null
        return "profile:$stableId:$taskRevisionMs"
    }
}
