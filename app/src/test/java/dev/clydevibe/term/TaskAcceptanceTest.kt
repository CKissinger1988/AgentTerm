package dev.clydevibe.term

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TaskAcceptanceTest {
    private val runId = "00000000-0000-0000-0000-000000000001"
    private fun raw(exit: Int = 0, status: String = "success", output: String = "fixture") =
        JSONArray().put(JSONObject().put("id", runId).put("task", "test").put("startedAt", 100L)
            .put("durationMs", 25L).put("status", status).put("exitCode", exit).put("output", output)).toString()

    @Test fun retainedEvidenceIsExactAndNeverClaimsCriterionPass() {
        val evidence = TaskAcceptance.fromHistory(raw(), "/projects/a", runId)!!
        assertNotEquals(evidence, TaskAcceptance.fromHistory(raw(output = "changed"), "/projects/a", runId))
        assertNotEquals(evidence, TaskAcceptance.fromHistory(raw(), "/projects/b", runId))
        assertNull(TaskAcceptance.fromHistory(raw(exit = 1), "/projects/a", runId))
        val item = TaskInbox.create("Verify tests", TaskInbox.Priority.NORMAL, 100)!!
        val withCriterion = TaskInbox.addCriterion(item, "Focused tests pass", 110)!!
        val id = withCriterion.criteria.single().id
        val linked = TaskInbox.linkEvidence(withCriterion, id, evidence, 120)!!
        assertEquals(TaskAcceptance.Verdict.PENDING, linked.criteria.single().verdict)
        assertNull(TaskInbox.complete(linked, 130))
        assertNull(TaskInbox.linkEvidence(linked, id, TaskAcceptance.fromHistory(raw(), "/projects/b", runId)!!, 121))
        val accepted = TaskInbox.reviewCriterion(linked, id, TaskAcceptance.Verdict.OWNER_ACCEPTED, "Reviewed local result", 125)!!
        assertNotNull(TaskInbox.complete(accepted, 130))
        val retained = TaskInbox.decode(TaskInbox.encode(listOf(accepted)))!!.single()
        assertEquals(accepted, retained)
        val changed = TaskInbox.edit(accepted, "Different task", TaskInbox.Priority.NORMAL, 140)!!
        assertNull(changed.criteria.single().evidence)
        assertEquals(TaskAcceptance.Verdict.PENDING, changed.criteria.single().verdict)
    }

    @Test fun ambiguousOrMissingRunDoesNotProvideEvidence() {
        val item = JSONArray(raw()).getJSONObject(0)
        val duplicate = JSONArray().put(item).put(item).toString()
        assertNull(TaskAcceptance.fromHistory(duplicate, "/projects/a", runId))
        assertNull(TaskAcceptance.fromHistory(raw(), "/projects/a", "wrong"))
        assertNull(TaskAcceptance.fromHistory(raw().replace("100", "\"100\""), "/projects/a", runId))
    }
}
