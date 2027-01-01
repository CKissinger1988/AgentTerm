package dev.clydevibe.term

import org.junit.Assert.*
import org.junit.Test
import dev.clydevibe.env.SessionKind

class TaskTemplatesTest {
    private fun selected(): TaskInbox.Entry =
        TaskInbox.create("Inspect project", TaskInbox.Priority.NORMAL, 100)!!
            .copy(template = TaskTemplates.Progress(TaskTemplates.Template.INSPECT))

    private fun prepared(first: TaskInbox.Entry): TaskInbox.Entry {
        val preparing = TaskInbox.prepare(first, SessionKind.CODEX, 120)!!
        return TaskInbox.receipt(preparing, preparing.attempt!!, true, 121)!!
    }

    @Test fun completionRequiresPreparedTaskAndEveryCheckpoint() {
        val selected = selected()
        assertNull(TaskInbox.complete(selected, 110))
        assertNull(TaskInbox.prepare(selected, SessionKind.CODEX, 110))
        val first = TaskInbox.approveTemplateStep(selected, selected.template!!, 110)!!
        assertNull(TaskInbox.approveTemplateStep(first, first.template!!, 111))
        assertNull(TaskInbox.complete(first, 111))
        val prepared = prepared(first)
        val reviewed = TaskInbox.approveTemplateStep(prepared, prepared.template!!, 122)!!
        assertNotNull(TaskInbox.complete(reviewed, 130))
        assertNotNull(TaskInbox.complete(TaskInbox.create("Plain task", TaskInbox.Priority.NORMAL, 100)!!, 130))
    }

    @Test fun recurringOccurrenceRetainsTemplateWithFreshApprovals() {
        val first = selected().let { TaskInbox.approveTemplateStep(it, it.template!!, 110)!! }
        val prepared = prepared(first)
        val reviewed = TaskInbox.approveTemplateStep(prepared, prepared.template!!, 122)!!
        val complete = TaskInbox.complete(reviewed, 130)!!
        val next = TaskRepeat.create(complete, 100, TaskRepeat.Interval.DAILY, java.time.ZoneId.of("UTC"), 140)!!
        assertEquals(TaskTemplates.Progress(TaskTemplates.Template.INSPECT), next.template)
        assertNull(TaskInbox.prepare(next, SessionKind.CODEX, 150))
    }

    @Test fun rejectionKeepsCheckpointPendingAndRequiresSafeReason() {
        val selected = selected()
        val progress = selected.template!!
        assertNull(TaskInbox.decideTemplateStep(selected, progress, false, null, 110))
        assertNull(TaskInbox.decideTemplateStep(selected, progress, false, "password=secret", 110))
        val rejected = TaskInbox.decideTemplateStep(selected, progress, false, "Inspect scope first", 110)!!
        assertTrue(rejected.template!!.approved.isEmpty())
        assertFalse(rejected.template!!.decisions.single().approved)
        assertNull(TaskInbox.prepare(rejected, SessionKind.CODEX, 111))
        assertNull(TaskInbox.decideTemplateStep(rejected, progress, true, null, 111))
        val first = TaskInbox.decideTemplateStep(rejected, rejected.template!!, true, "Scope reviewed", 112)!!
        assertEquals(first, TaskInbox.decode(TaskInbox.encode(listOf(first)))!!.single())
        val edited = TaskInbox.edit(first, "Inspect another project", TaskInbox.Priority.NORMAL, 113)!!
        assertTrue(edited.template!!.approved.isEmpty())
        assertTrue(edited.template!!.decisions.isEmpty())
    }

    @Test fun requeueResetsApprovalsAndUnconfirmedPasteCannotAdvance() {
        val selected = selected()
        val first = TaskInbox.approveTemplateStep(selected, selected.template!!, 110)!!
        val preparing = TaskInbox.prepare(first, SessionKind.CODEX, 120)!!
        assertNull(TaskInbox.approveTemplateStep(preparing, preparing.template!!, 121))
        val uncertain = TaskInbox.receipt(preparing, preparing.attempt!!, false, 121)!!
        assertNull(TaskInbox.approveTemplateStep(uncertain, uncertain.template!!, 122))
        val queued = TaskInbox.requeue(uncertain, 123)!!
        assertEquals(TaskTemplates.Progress(TaskTemplates.Template.INSPECT), queued.template)
        assertNull(TaskInbox.prepare(queued, SessionKind.CODEX, 124))
    }

    @Test fun boundedHistoryAndLegacyApprovals() {
        val selected = selected()
        var progress = selected.template!!
        repeat(TaskTemplates.MAX_DECISIONS) { progress = TaskTemplates.decide(progress, false, "Needs review", 110L + it)!! }
        assertNull(TaskTemplates.decide(progress, true, null, 200))
        val legacy = TaskTemplates.decode(org.json.JSONObject().put("template", "INSPECT")
            .put("approved", org.json.JSONArray().put(105)))
        assertTrue(TaskTemplates.valid(legacy, 100, 110))
        val prepared = prepared(selected.copy(template = legacy, updatedAt = 110))
        assertNotNull(TaskInbox.approveTemplateStep(prepared, prepared.template!!, 122))
    }

    @Test fun legacyUnfinishedLaterApprovalsRequireFreshReview() {
        val legacy = selected().copy(template = TaskTemplates.Progress(TaskTemplates.Template.INSPECT, listOf(105, 106)), updatedAt = 110)
        val restored = TaskInbox.decode(TaskInbox.encode(listOf(legacy)))!!.single()
        assertEquals(listOf(105L), restored.template!!.approved)
        assertNull(TaskInbox.complete(restored, 120))
        val preparing = TaskInbox.prepare(restored, SessionKind.CODEX, 120)!!
        val delivered = TaskInbox.receipt(preparing, preparing.attempt!!, true, 121)!!
        assertNotNull(TaskInbox.approveTemplateStep(delivered, delivered.template!!, 122))
    }

    @Test fun rejectsInconsistentDecisionHistory() {
        val progress = TaskTemplates.Progress(TaskTemplates.Template.INSPECT, listOf(110),
            listOf(TaskTemplates.Decision(1, true, 110, null)))
        assertFalse(TaskTemplates.valid(progress, 100, 120))
        assertFalse(TaskTemplates.valid(progress.copy(decisions = listOf(TaskTemplates.Decision(0, false, 110, null))), 100, 120))
    }
}
