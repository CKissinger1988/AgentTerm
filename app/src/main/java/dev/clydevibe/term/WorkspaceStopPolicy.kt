package dev.clydevibe.term

/** A stop request applies only to the same running session in the reviewed workspace. */
internal object WorkspaceStopPolicy {
    data class Identity(val profileId: String, val startedAtMs: Long, val workspace: String)

    fun canStop(reviewed: Identity, current: Identity?, running: Boolean): Boolean =
        running && reviewed.profileId.isNotBlank() && reviewed.startedAtMs > 0 &&
            reviewed.workspace.isNotBlank() && reviewed == current
}
