package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/** Local observations only. Unknown remote/provider facts never manufacture readiness. */
internal object TaskReadiness {
    const val MAX_AGE_MS = 5 * 60_000L
    data class Destination(val id: Int, val kind: SessionKind, val workspace: String, val directory: String,
                           val pid: Int, val startedAt: Long, val startTicks: Long?, val remoteBinding: String?,
                           val remoteProject: String?, val remoteReview: Boolean = false)
    data class Report(val at: Long, val destination: Destination, val git: HandoffGitSnapshot?,
                      val availableBytes: Long?, val networkValidated: Boolean?,
                      val provider: ProviderLocalStatus.Entry?)

    fun current(report: Report, destination: Destination, now: Long): Boolean =
        report.destination == destination && destination.pid > 0 && report.at > 0 &&
            now >= report.at && now - report.at <= MAX_AGE_MS

    fun describe(report: Report): String = buildString {
        appendLine("Configured directory: ${report.destination.directory}")
        appendLine("PTY process: observed running during review; actual shell working directory and input state unknown.")
        val remote = report.destination.remoteBinding != null || report.destination.remoteProject != null || report.destination.remoteReview
        if (remote) appendLine("Remote execution state: unverified. Local readings do not attest the remote host.")
        appendLine("Git: " + when {
            remote -> "Remote Git state unknown"
            report.git == null -> "Unavailable or not a Git repository"
            report.git.changed == 0 -> "No changed paths observed · HEAD ${report.git.head.take(12)}"
            else -> "${report.git.changed} changed path entries · HEAD ${report.git.head.take(12)}"
        })
        appendLine("Local filesystem free: " + (report.availableBytes?.takeIf { it >= 0 }?.let { "${it / (1024 * 1024)} MiB" } ?: "Unknown"))
        appendLine("Android network: " + when (report.networkValidated) { true -> "Validated"; false -> "Not validated"; null -> "Unknown" })
        appendLine("Local provider command: " + when {
            report.provider == null || remote -> "Unknown"
            !report.provider.found -> "Not found in local inventory"
            else -> "Found · ${report.provider.architecture.label} · version ${report.provider.packageVersion ?: "unknown"}"
        })
        appendLine("Required project tools, provider sign-in, quota, model and service reachability: unknown; verify in CLI.")
        append("These are advisory, point-in-time checks, not dispatch authorization or proof of a clean worktree.")
    }
}
