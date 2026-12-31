package dev.clydevibe.term

/** Keep only unexpected early failed launches of restored profiles available for retry. */
internal object SessionRecoveryPolicy {
    fun needsRemoteReconnect(marked: Boolean, workspace: String, name: String): Boolean =
        marked || (workspace == "Remote" && listOf("SSH ", "Remote task ·", "Sync ").any { name.startsWith(it) })

    /** Legacy remote launches lack a local project binding; never silently infer it from the shell cwd. */
    fun remoteProject(rootfs: java.io.File, savedPath: String?): String? {
        if (savedPath == null || !savedPath.startsWith("/") || savedPath.length > 1024 ||
            savedPath.any { it.isISOControl() } || savedPath.split('/').any { it == ".." }) return null
        return runCatching { dev.clydevibe.env.LinuxWorkingDirectory.resolve(rootfs, savedPath) }.getOrNull()
    }

    /** A reviewed canonical path must still resolve to itself and to the workbench's project. */
    fun reviewedRemoteProjectCurrent(rootfs: java.io.File, reviewedPath: String?, currentDirectory: java.io.File): Boolean =
        reviewedPath != null && remoteProject(rootfs, reviewedPath) == reviewedPath && runCatching {
            val root = rootfs.canonicalFile
            currentDirectory.absoluteFile == java.io.File(root, reviewedPath.trimStart('/')).absoluteFile &&
                currentDirectory.absoluteFile == currentDirectory.canonicalFile && currentDirectory.isDirectory
        }.getOrDefault(false)

    fun retainFailedLaunch(restored: Boolean, userClosed: Boolean, exitCode: Int, runtimeMs: Long): Boolean =
        restored && !userClosed && exitCode != 0 && runtimeMs in 0L..10_000L
}
