package dev.clydevibe.term

import org.junit.Assert.*
import org.junit.Test

class WorktreeOverlapDetectorTest {

    @Test
    fun exactOverlapIsIsolateAndReportsSortedPaths() {
        val report = WorktreeOverlapDetector.analyze(
            listOf("app/src/Main.kt", "README.md"),
            listOf("README.md", "app/src/Main.kt", "docs/x.md"),
        )!!
        assertEquals(WorktreeOverlapDetector.Recommendation.ISOLATE, report.recommendation)
        assertEquals(listOf("README.md", "app/src/Main.kt"), report.exactOverlaps)
        assertTrue(report.advisory.contains("Advisory only"))
        assertTrue(report.advisory.contains("does not execute Git"))
        assertFalse(report.advisory.contains("conflict-free merges") && report.recommendation == WorktreeOverlapDetector.Recommendation.ISOLATE &&
            !report.advisory.contains("review")) // isolate must still require review
    }

    @Test
    fun sharedTopLevelDirectoryWithoutExactOverlapRequiresReview() {
        val report = WorktreeOverlapDetector.analyze(
            listOf("app/src/A.kt"),
            listOf("app/test/A.kt"),
        )!!
        assertEquals(WorktreeOverlapDetector.Recommendation.REVIEW, report.recommendation)
        assertTrue(report.exactOverlaps.isEmpty())
        assertEquals(listOf("app"), report.sharedTopLevelDirectories)
        assertTrue(report.advisory.contains("does not prove conflict-free merges"))
        assertTrue(report.advisory.contains("Advisory only"))
    }

    @Test
    fun disjointPathsAreIndependentButStillAdvisory() {
        val report = WorktreeOverlapDetector.analyze(
            listOf("app/src/A.kt"),
            listOf("docs/guide.md"),
        )!!
        assertEquals(WorktreeOverlapDetector.Recommendation.INDEPENDENT, report.recommendation)
        assertTrue(report.exactOverlaps.isEmpty())
        assertTrue(report.sharedTopLevelDirectories.isEmpty())
        assertTrue(report.advisory.contains("does not prove conflict-free merges"))
        assertTrue(report.advisory.contains("Advisory only"))
    }

    @Test
    fun normalizesSeparatorsAndPreservesOrderForInputLists() {
        val report = WorktreeOverlapDetector.analyze(
            listOf("app\\src\\A.kt", "docs/guide.md"),
            listOf("app/src/A.kt"),
        )!!
        assertEquals(listOf("app/src/A.kt", "docs/guide.md"), report.normalizedLeft)
        assertEquals(listOf("app/src/A.kt"), report.exactOverlaps)
    }

    @Test
    fun rejectsInvalidAbsoluteTraversalAndControlPaths() {
        val bad = listOf(
            listOf("/abs/path.kt"),
            listOf("C:/abs/path.kt"),
            listOf("../escape.kt"),
            listOf("app/../escape.kt"),
            listOf("app/.."),
            listOf(".."),
            listOf("app/./x.kt"),
            listOf("app//x.kt"),
            listOf(""),
            listOf("app/\u0000x.kt"),
            listOf("app/\nline.kt"),
            listOf("app/\u0007bell.kt"),
            listOf("a".repeat(WorktreeOverlapDetector.MAX_PATH_LENGTH + 1)),
        )
        for (candidate in bad) {
            assertNull("expected rejection for $candidate", WorktreeOverlapDetector.analyze(candidate, listOf("ok.kt")))
            assertNull("expected rejection for $candidate", WorktreeOverlapDetector.analyze(listOf("ok.kt"), candidate))
        }
    }

    @Test
    fun enforcesBoundsAndAllowsMaxSizes() {
        val tooMany = List(WorktreeOverlapDetector.MAX_PATHS + 1) { "f$it.kt" }
        assertNull(WorktreeOverlapDetector.analyze(tooMany, listOf("ok.kt")))
        assertNull(WorktreeOverlapDetector.analyze(listOf("ok.kt"), tooMany))

        val max = List(WorktreeOverlapDetector.MAX_PATHS) { "dir/f$it.kt" }
        val report = WorktreeOverlapDetector.analyze(max, listOf("dir/f0.kt"))!!
        assertEquals(listOf("dir/f0.kt"), report.exactOverlaps)
    }

    @Test
    fun doesNotClaimExecutionOrMutation() {
        val report = WorktreeOverlapDetector.analyze(listOf("a.kt"), listOf("b.kt"))!!
        val text = report.advisory.lowercase()
        assertFalse(text.contains("created worktree"))
        assertFalse(text.contains("merged"))
        assertFalse(text.contains("ran git"))
        assertFalse(text.contains("applied"))
    }
}
