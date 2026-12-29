package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class GitWorktreeParserTest {
    @Test fun parsesMainAndLinkedWorktrees() {
        val output = """
            worktree /root/projects/demo
            HEAD abc123
            branch refs/heads/main

            worktree /root/projects/.clydevibe-worktrees/demo-feature
            HEAD def456
            branch refs/heads/clydevibe/feature

        """.trimIndent()
        assertEquals(
            listOf(
                GitWorktree("/root/projects/demo", "main"),
                GitWorktree("/root/projects/.clydevibe-worktrees/demo-feature", "clydevibe/feature"),
            ),
            GitWorktreeParser.parse(output),
        )
    }

    @Test fun supportsDetachedWorktreesAndTrailingRecords() {
        val output = "worktree /tmp/one\nHEAD abc123\ndetached\n"
        assertEquals(listOf(GitWorktree("/tmp/one", "(detached)")), GitWorktreeParser.parse(output))
    }
}
