package dev.clydevibe.term

/** Keep only unexpected early failed launches of restored profiles available for retry. */
internal object SessionRecoveryPolicy {
    fun needsRemoteReconnect(marked: Boolean, workspace: String, name: String): Boolean =
        marked || (workspace == "Remote" && listOf("SSH ", "Remote task ·", "Sync ").any { name.startsWith(it) })

    fun retainFailedLaunch(restored: Boolean, userClosed: Boolean, exitCode: Int, runtimeMs: Long): Boolean =
        restored && !userClosed && exitCode != 0 && runtimeMs in 0L..10_000L
}
