package dev.clydevibe.term

import org.junit.Assert.*
import org.junit.Test
import dev.clydevibe.env.SessionKind

class TaskTemplatesTest {
    @Test fun completionRequiresAllTemplateCheckpoints() {
        val entry = TaskInbox.create("Inspect project", TaskInbox.Priority.NORMAL, 100)!!
        val selected = entry.copy(template = TaskTemplates.Progress(TaskTemplates.Template.INSPECT))
        val first = TaskInbox.approveTemplateStep(selected, selected.template!!, 110)!!
        assertNull(TaskInbox.complete(selected, 120))
        assertNull(TaskInbox.complete(first, 120))
        val reviewed = TaskInbox.approveTemplateStep(first, first.template!!, 120)!!
        assertNotNull(TaskInbox.complete(reviewed, 130))
        assertNotNull(TaskInbox.complete(entry, 130))
    }
    @Test fun recurringOccurrenceRetainsTemplateWithFreshApprovals() {
        val entry = TaskInbox.create("Inspect project", TaskInbox.Priority.NORMAL, 100)!!
        val selected = entry.copy(template = TaskTemplates.Progress(TaskTemplates.Template.INSPECT))
        val approved = TaskInbox.approveTemplateStep(selected, selected.template!!, 110)!!
        val complete = approved.copy(state = TaskInbox.State.COMPLETE)
        val next = TaskRepeat.create(complete, 100, TaskRepeat.Interval.DAILY, java.time.ZoneId.of("UTC"), 120)!!
        assertEquals(TaskTemplates.Progress(TaskTemplates.Template.INSPECT), next.template)
        assertNull(TaskInbox.prepare(next, SessionKind.CODEX, 130))
    }
    @Test fun preparationRequiresFirstCheckpointForTemplatedTasks() {
        val entry = TaskInbox.create("Inspect project", TaskInbox.Priority.NORMAL, 100)!!
        val progress = TaskTemplates.Progress(TaskTemplates.Template.INSPECT)
        val selected = entry.copy(template = progress)
        assertNull(TaskInbox.prepare(selected, SessionKind.CODEX, 110))
        val approved = TaskInbox.approveTemplateStep(selected, progress, 110)!!
        assertNotNull(TaskInbox.prepare(approved, SessionKind.CODEX, 120))
        assertNotNull(TaskInbox.prepare(entry, SessionKind.CODEX, 120))
        val edited = TaskInbox.edit(approved, "Inspect another project", TaskInbox.Priority.NORMAL, 130)!!
        assertNull(TaskInbox.prepare(edited, SessionKind.CODEX, 140))
    }
    @Test fun approvalsAreBoundedPersistedAndResetOnEdit() {
        val entry = TaskInbox.create("Inspect project", TaskInbox.Priority.NORMAL, 100)!!
        val progress = TaskTemplates.Progress(TaskTemplates.Template.INSPECT)
        val selected = entry.copy(template = progress)
        val first = TaskInbox.approveTemplateStep(selected, progress, 110)!!
        assertEquals(listOf(110L), first.template!!.approved)
        assertNull(TaskInbox.approveTemplateStep(first, progress, 111))
        val second = TaskInbox.approveTemplateStep(first, first.template!!, 120)!!
        assertNull(TaskInbox.approveTemplateStep(second, second.template!!, 121))
        assertEquals(second, TaskInbox.decode(TaskInbox.encode(listOf(second)))!!.single())
        val edited = TaskInbox.edit(second, "Inspect another project", TaskInbox.Priority.NORMAL, 130)!!
        assertTrue(edited.template!!.approved.isEmpty())
    }
}
