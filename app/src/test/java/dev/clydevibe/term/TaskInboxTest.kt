package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class TaskInboxTest {
    @Test fun queuePreparationAndReceiptRequireExactAttemptAndNoAutomaticReplay() {
        val item = TaskInbox.create("Review the tests", TaskInbox.Priority.HIGH, 100)!!
        val edited = TaskInbox.edit(item, "Review focused tests", TaskInbox.Priority.NORMAL, 110)!!
        val preparing = TaskInbox.prepare(edited, SessionKind.CODEX, 120)!!
        assertNull(TaskInbox.prepare(preparing, SessionKind.CLAUDE, 130))
        assertNull(TaskInbox.edit(preparing, "Different", TaskInbox.Priority.LOW, 130))
        assertNull(TaskInbox.receipt(preparing, "wrong", true, 130))
        assertNull(TaskInbox.requeue(preparing, 130))
        val restored = TaskInbox.decode(TaskInbox.encode(listOf(preparing)))!!.single()
        assertEquals(preparing, restored)
        val uncertain = TaskInbox.receipt(restored, restored.attempt!!, false, 140)!!
        assertEquals(TaskInbox.State.UNCONFIRMED, uncertain.state)
        val requeued = TaskInbox.requeue(uncertain, 150)!!
        assertEquals(TaskInbox.State.QUEUED, requeued.state)
        assertNotEquals(preparing.attempt, TaskInbox.prepare(requeued, SessionKind.CODEX, 160)!!.attempt)
    }

    @Test fun rejectsControlSecretOversizeAndCorruptData() {
        for (text in listOf("", "run\nsecond", "password=private", "a".repeat(TaskInbox.MAX_TEXT + 1))) {
            assertNull(TaskInbox.create(text, TaskInbox.Priority.LOW, 100))
        }
        val item = TaskInbox.create("Review", TaskInbox.Priority.LOW, 100)!!
        assertNull(TaskInbox.prepare(item, SessionKind.SHELL, 200))
        assertNull(TaskInbox.decode("broken"))
        assertTrue(runCatching { TaskInbox.encode(listOf(item, item)) }.isFailure)
        val encoded = TaskInbox.encode(listOf(item))
        assertNull(TaskInbox.decode(encoded.replace("QUEUED", "PREPARED")))
    }
}
