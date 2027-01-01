package dev.clydevibe.term

import dev.clydevibe.env.LaunchBuilder
import dev.clydevibe.env.SessionKind
import java.io.File

/** Bounded filesystem checks for a portable import. No login shell or provider is started. */
internal object WorkspaceProfileCompatibility {
    enum class Status(val label: String) {
        REMOTE_REVIEW("Requires a manually reviewed SSH reconnect"),
        RUNTIME_UNAVAILABLE("Local Ubuntu runtime is unavailable or needs an update"),
        SHELL_UNAVAILABLE("Local launch shell is unavailable"),
        SETUP_REQUIRED("Current Ubuntu setup marker is missing"),
        CLI_UNVERIFIED("No executable found on the base launch PATH"),
        SHELL_PRESENT("Local launch shell found"),
        CLI_PRESENT("Executable found on the base launch PATH"),
    }

    data class Group(val entry: PortableWorkspaceProfiles.Entry, val count: Int, val status: Status)

    data class Preview(val workspace: String, val project: String, val groups: List<Group>) {
        fun describe(): String = groups.joinToString("\n") { (entry, count, status) ->
            val dimensions = entry.size?.let { " · ${it.cols}×${it.rows}" }.orEmpty()
            "${entry.kind.displayName} ×$count$dimensions · ${status.label}"
        }
    }

    fun inspect(
        entries: List<PortableWorkspaceProfiles.Entry>,
        workspace: String,
        project: String,
        rootfs: File,
        runtimeInstalled: Boolean,
    ): Preview? {
        if (PortableWorkspaceProfiles.encode(entries) == null) return null
        val directory = SessionRecoveryPolicy.remoteProject(rootfs, project) ?: return null
        val root = runCatching { rootfs.canonicalFile }.getOrNull() ?: return null
        val shellPath = if (File(root, "bin/bash").isFile) "/bin/bash" else "/bin/sh"
        val shell = guestFile(root, shellPath)
        val shellAvailable = shell?.canExecute() == true && guestFile(root, "/usr/bin/env")?.canExecute() == true
        val setupDone = guestFile(root, "/root/.clydevibe/setup.done") != null
        val localStatuses = entries.asSequence().filterNot { it.remote }.map { it.kind }.distinct().associateWith { kind ->
            val command = kind.initCmd
            when {
                !runtimeInstalled -> Status.RUNTIME_UNAVAILABLE
                !shellAvailable -> Status.SHELL_UNAVAILABLE
                command == null -> Status.SHELL_PRESENT
                !setupDone -> Status.SETUP_REQUIRED
                LaunchBuilder.PATH.split(':').any { guestFile(root, "$it/$command")?.canExecute() == true } ->
                    Status.CLI_PRESENT
                else -> Status.CLI_UNVERIFIED
            }
        }
        val groups = entries.groupingBy { it }.eachCount().map { (entry, count) ->
            Group(entry, count, if (entry.remote) Status.REMOTE_REVIEW else localStatuses.getValue(entry.kind))
        }
        return Preview(workspace, directory, groups)
    }

    /** Do not inspect host files reached through a symlink in the guest. */
    private fun guestFile(root: File, path: String): File? = runCatching {
        val file = File(root, path.trimStart('/')).canonicalFile
        file.takeIf { it.path.startsWith(root.path + File.separator) && it.isFile }
    }.getOrNull()
}
