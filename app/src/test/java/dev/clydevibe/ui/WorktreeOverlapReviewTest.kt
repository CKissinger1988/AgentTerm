package dev.clydevibe.ui

import dev.clydevibe.term.WorktreeOverlapDetector
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class WorktreeOverlapReviewTest {
    private val a = "a".repeat(40)
    private val b = "b".repeat(40)
    private fun frame(vararg paths: String) =
        Base64.getEncoder().encodeToString(
            (listOf("CV_OVERLAP_V1") + paths + listOf("CV_OVERLAP_END_V1", ""))
                .joinToString("\u0000").toByteArray(Charsets.UTF_8)
        )

    @Test fun validatesManagedRefsAndPinsUniqueMergeBases() {
        assertTrue(WorktreeOverlapReview.validBranch("clydevibe/task-1"))
        for (bad in listOf("main", "clydevibe/../x", "clydevibe/a.lock", "clydevibe/a;id", "clydevibe/a@{x}"))
            assertFalse(WorktreeOverlapReview.validBranch(bad))
        val command = WorktreeOverlapReview.inspect("clydevibe/a", "clydevibe/b")
        assertTrue(command.contains("merge-base --all"))
        val identity = listOf(a, b, a, a, b).joinToString("\n", postfix = "\n")
        assertNotNull(WorktreeOverlapReview.identity(identity))
        assertNull(WorktreeOverlapReview.identity(identity + a))
        assertNull(WorktreeOverlapReview.identity(identity.replaceFirst(a, "bad")))
    }

    @Test fun comparesExactNulDelimitedPathsAndRejectsIncompleteEvidence() {
        val left = WorktreeOverlapReview.paths(frame("app/A.kt", "README.md"))!!
        val right = WorktreeOverlapReview.paths(frame("app/A.kt"))!!
        assertEquals(listOf("app/A.kt"), WorktreeOverlapDetector.analyze(left, right)!!.exactOverlaps)
        assertEquals(emptyList<String>(), WorktreeOverlapReview.paths(frame()))
        for (bad in listOf(frame("../x"), frame("a\\b"), frame("a\nb"), frame("\uFFFD"),
            frame("x", "x"), frame("x").dropLast(1), "noise" + frame("x")))
            assertNull(WorktreeOverlapReview.paths(bad))
        val tooMany = Array(WorktreeOverlapDetector.MAX_PATHS + 1) { "file$it" }
        assertNull(WorktreeOverlapReview.paths(frame(*tooMany)))
    }

    @Test fun commandsDisableDiffDriversAndIncludeBothRenameSides() {
        val command = WorktreeOverlapReview.pathsCommand(a, b)
        for (part in listOf("--no-ext-diff", "--no-textconv", "--no-renames", "--name-only -z"))
            assertTrue(command.contains(part))
    }
}
