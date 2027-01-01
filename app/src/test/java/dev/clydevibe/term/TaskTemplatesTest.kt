package dev.clydevibe.term

import org.junit.Assert.*
import org.junit.Test

class TaskTemplatesTest {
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
