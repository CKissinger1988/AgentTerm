package dev.clydevibe.term

import dev.clydevibe.term.ProviderFailoverCheckpoint.Field
import org.junit.Assert.*
import org.junit.Test

class ProviderFailoverCheckpointTest {
    private fun checkpoint(goal: String) =
        ProviderFailoverCheckpoint.create("task", 100, mapOf(Field.GOAL to goal))

    @Test fun reviewsOnlySelectedFieldsAndRedactsEdits() {
        val original = checkpoint("Fix launch")
        val edited = original.revise(mapOf(Field.FAILURE to "Bearer abc123 password=hidden"))
        assertEquals(setOf(Field.FAILURE), edited.preview().keys)
        val note = edited.preview().getValue(Field.FAILURE)
        assertFalse(note.contains("abc123"))
        assertFalse(note.contains("hidden"))
        assertEquals("Fix launch", original.preview()[Field.GOAL])
        assertFalse(original.toString().contains("Fix launch"))
    }

    @Test fun hidesDatabaseCredentialsAndTokenOnlyGitUrls() {
        val note = checkpoint("postgresql://app:synthetic@db.invalid/app https://dummy@git.invalid/repo")
        assertEquals("postgresql://[REDACTED]@db.invalid/app https://[REDACTED]@git.invalid/repo",
            note.preview()[Field.GOAL])
    }

    @Test fun editsPreserveExpiryAndTaskBinding() {
        val edited = checkpoint("Start").revise(mapOf(Field.NEXT to "Check diff"))
        assertTrue(edited.isCurrent("task", 109, 10))
        assertFalse(edited.isCurrent("other", 109, 10))
        assertFalse(edited.isCurrent("task", 110, 10))
        assertFalse(edited.isCurrent("task", 99, 10))
    }

    @Test(expected = IllegalArgumentException::class)
    fun limitsCombinedUtf8Bytes() {
        checkpoint("é".repeat(4096)).revise(mapOf(Field.GOAL to "é".repeat(4096), Field.NEXT to "x"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsEmptySummary() { checkpoint("  ") }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBidirectionalFormattingControls() { checkpoint("safe\u202Etxt") }
}
