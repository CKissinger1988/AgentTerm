package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class ReviewedWorktreeMergeTest {
    private val target = "a".repeat(40)
    private val source = "b".repeat(40)
    private val branch = "clydevibe/task"
    private val identity = ReviewedWorktreeMerge.Identity("refs/heads/main", target, source)

    @Test fun strictIdentityParsing() {
        assertEquals(identity, ReviewedWorktreeMerge.parse("refs/heads/main\n$target\n$source\n", branch))
        assertNull(ReviewedWorktreeMerge.parse("refs/heads/$branch\n$target\n$source\n", branch))
        assertNull(ReviewedWorktreeMerge.parse("refs/heads/main\nshort\n$source\n", branch))
        assertNull(ReviewedWorktreeMerge.parse("warning\nrefs/heads/main\n$target\n$source\n", branch))
    }

    @Test fun usesPinnedCommitsAndRechecksNamesAndCleanliness() {
        val command = ReviewedWorktreeMerge.merge(identity, branch)
        assertTrue(command.contains("status --porcelain=v1 --untracked-files=all --ignore-submodules=none"))
        assertTrue(command.contains("git symbolic-ref -q HEAD"))
        assertTrue(command.contains("refs/heads/$branch^{commit}"))
        assertTrue(command.contains("'$target'"))
        assertTrue(command.endsWith("git merge --no-ff --no-edit -- '$source'"))
        assertTrue(ReviewedWorktreeMerge.summary(identity).contains("$target...$source"))
    }
}
