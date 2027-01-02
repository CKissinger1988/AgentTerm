package dev.clydevibe.ui

import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class WorkflowBudgetPathsTest {
    private fun status(raw: String) = "CV_BUDGET_PATHS_1 " +
        Base64.getEncoder().encodeToString(raw.toByteArray(Charsets.UTF_8)) + "\n"

    @Test fun parsesLocalStatusWithoutLosingUntrackedOrIndexState() {
        val details = WorkflowBudgetPaths.parse(status("MM src/a.kt\u0000?? new.txt\u0000"))!!
        assertEquals(2, details.count)
        assertEquals(listOf(WorkflowBudgetPaths.Entry("??", "new.txt"),
            WorkflowBudgetPaths.Entry("MM", "src/a.kt")), details.entries)
        assertTrue(WorkflowBudgetPaths.describe(details).contains("MM  src/a.kt"))
        assertEquals(0, WorkflowBudgetPaths.parse(status(""))!!.count)
    }

    @Test fun rejectsIncompleteDuplicateAndUnsafeRecords() {
        for (bad in listOf(" M a", " M a\u0000 M a\u0000", "?? ../a\u0000", "!! ignored\u0000",
            " M /absolute\u0000", "R  old\u0000new\u0000")) {
            assertNull(WorkflowBudgetPaths.parse(status(bad)))
        }
        assertNull(WorkflowBudgetPaths.parse("CV_BUDGET_PATHS_1 !!!"))
        assertNull(WorkflowBudgetPaths.parse("x".repeat(WorkflowBudgetPaths.MAX_OUTPUT + 1)))
    }

    @Test fun limitsDisplayAndEscapesControlCharacters() {
        val raw = (0..100).joinToString("") { " M file$it\u0000" } + "?? line\nbreak\u0000"
        val details = WorkflowBudgetPaths.parse(status(raw))!!
        assertEquals(102, details.count)
        assertEquals(100, details.entries.size)
        assertTrue(WorkflowBudgetPaths.describe(details).contains("2 more"))
        val escaped = WorkflowBudgetPaths.describe(WorkflowBudgetPaths.parse(status("?? line\nbreak\u0000"))!!)
        assertTrue(escaped.contains("line\\u000abreak"))
    }
}
