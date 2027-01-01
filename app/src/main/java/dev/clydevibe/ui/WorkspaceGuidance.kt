package dev.clydevibe.ui

/** Guidance is informational. Selecting an action still uses the normal review flow. */
object WorkspaceGuidance {
    enum class Next { SETUP, PROJECT, SESSION, REVIEW }

    fun next(installed: Boolean, hasProject: Boolean, hasSession: Boolean): Next = when {
        !installed -> Next.SETUP
        !hasProject -> Next.PROJECT
        !hasSession -> Next.SESSION
        else -> Next.REVIEW
    }

    fun title(next: Next): String = when (next) {
        Next.SETUP -> "Check Linux setup"
        Next.PROJECT -> "Configure a workspace"
        Next.SESSION -> "Open an agent session"
        Next.REVIEW -> "Review your workspace"
    }

    fun explanation(next: Next): String = when (next) {
        Next.SETUP -> "Check the Linux environment before starting a terminal."
        Next.PROJECT -> "Choose a project directory and default agent in workspace setup."
        Next.SESSION -> "Open a session using your saved workspace and agent profile."
        Next.REVIEW -> "Use the Agent Operations Center to inspect sessions and review task handoffs."
    }
}
