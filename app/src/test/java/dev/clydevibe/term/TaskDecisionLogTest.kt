package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class TaskDecisionLogTest {
    @Test fun ownerNotesHaveExactIdentityAndTimestampsAndPrivateRoundTrip() {
        val entry = TaskInbox.create("Review build", TaskInbox.Priority.NORMAL, 100)!!
        val saved = TaskInbox.updateDecision(entry, null, TaskDecisionLog.Kind.CONSTRAINT, "Preserve existing APIs", 110)!!
        val original = saved.decisions.single()
        val edited = TaskInbox.updateDecision(saved, original, TaskDecisionLog.Kind.DECISION, "Preserve existing APIs and tests", 120)!!
        val note = edited.decisions.single()
        assertEquals(original.id, note.id)
        assertEquals(110L, note.createdAt)
        assertEquals(120L, note.updatedAt)
        assertEquals(edited, TaskInbox.decode(TaskInbox.encode(listOf(edited)))!!.single())
        assertNull(TaskInbox.updateDecision(edited, original, TaskDecisionLog.Kind.CONSTRAINT, "Old edit", 130))
        assertNull(TaskInbox.removeDecision(edited, original, 130))
        assertEquals(emptyList<TaskDecisionLog.Note>(), TaskInbox.removeDecision(edited, note, 130)!!.decisions)
        assertEquals(note, TaskInbox.edit(edited, "New task text", TaskInbox.Priority.HIGH, 130)!!.decisions.single())
    }

    @Test fun rejectsSecretsBoundsRollbackAndEditsDuringPreparation() {
        var item = TaskInbox.create("Review", TaskInbox.Priority.NORMAL, 100)!!
        for (bad in listOf("", "password=private", "a".repeat(401), "a\nb")) {
            assertNull(TaskInbox.updateDecision(item, null, TaskDecisionLog.Kind.DECISION, bad, 101))
        }
        repeat(TaskDecisionLog.MAX_NOTES) { i ->
            item = TaskInbox.updateDecision(item, null, TaskDecisionLog.Kind.DECISION, "Note $i", 110L + i)!!
        }
        assertNull(TaskInbox.updateDecision(item, null, TaskDecisionLog.Kind.DECISION, "Overflow", 150))
        assertNull(TaskInbox.removeDecision(item, item.decisions.first(), 100))
        val prepared = TaskInbox.prepare(item, SessionKind.CODEX, 200)!!
        assertNull(TaskInbox.removeDecision(prepared, prepared.decisions.first(), 201))
        assertNull(TaskInbox.updateDecision(prepared, prepared.decisions.first(), TaskDecisionLog.Kind.CONSTRAINT, "Changed", 201))
    }
}
