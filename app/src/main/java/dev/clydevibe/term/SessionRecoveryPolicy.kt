package dev.clydevibe.term

/** Keep only unexpected early failed launches of restored profiles available for retry. */
internal object SessionRecoveryPolicy {
    fun retainFailedLaunch(restored: Boolean, userClosed: Boolean, exitCode: Int, runtimeMs: Long): Boolean =
        restored && !userClosed && exitCode != 0 && runtimeMs in 0L..10_000L
}
