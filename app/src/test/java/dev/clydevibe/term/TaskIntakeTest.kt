package dev.clydevibe.term

import org.junit.Assert.*
import org.junit.Test

class TaskIntakeTest {
    @Test fun onlySafeExactSingleLineCanPrefillDraft() {
        assertEquals("Review build", TaskIntake.initialDraft("Review build"))
        for (source in listOf("", "run\nsecond", "run\r", "password=private", "x".repeat(4001), "a\u001b[2Jb")) {
            assertNull(TaskIntake.initialDraft(source))
        }
    }
}
