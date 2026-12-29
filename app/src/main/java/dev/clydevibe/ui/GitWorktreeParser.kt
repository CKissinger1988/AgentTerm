package dev.clydevibe.ui

internal data class GitWorktree(val path: String, val branch: String)

internal object GitWorktreeParser {
    fun parse(output: String): List<GitWorktree> {
        val worktrees = mutableListOf<GitWorktree>()
        var path: String? = null
        var branch: String? = null

        fun appendCurrent() {
            val currentPath = path
            if (currentPath != null) worktrees += GitWorktree(currentPath, branch ?: "(detached)")
            path = null
            branch = null
        }

        output.lineSequence().forEach { line ->
            when {
                line.isBlank() -> appendCurrent()
                line.startsWith("worktree ") -> {
                    appendCurrent()
                    path = line.removePrefix("worktree ").trim()
                }
                line.startsWith("branch ") -> branch = line.removePrefix("branch ").removePrefix("refs/heads/")
            }
        }
        appendCurrent()
        return worktrees
    }
}
