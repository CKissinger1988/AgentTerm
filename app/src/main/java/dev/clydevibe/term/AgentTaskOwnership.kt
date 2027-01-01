package dev.clydevibe.term

/** A claim is owner-tracked state, not control over commands typed into a native CLI. */
internal object AgentTaskOwnership {
    data class Assignment(
        val profileId: String,
        val lineage: String?,
        val state: AgentTaskState,
        val processAvailable: Boolean,
    )

    fun owners(assignments: List<Assignment>, lineage: String?): Set<String> {
        if (AgentTaskIdentity.validLineage(lineage) == null) return emptySet()
        return assignments.filter { it.lineage == lineage && it.state == AgentTaskState.IN_PROGRESS && it.processAvailable }
            .map { it.profileId }.toSet()
    }

    fun canClaim(assignments: List<Assignment>, profileId: String?, lineage: String?, processAvailable: Boolean): Boolean =
        processAvailable && profileId != null && AgentTaskIdentity.validLineage(lineage) != null &&
            owners(assignments, lineage).all { it == profileId }
}
