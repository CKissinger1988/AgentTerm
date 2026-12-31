package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class RemoteTaskHistoryTest {
    private val id = "11111111-1111-4111-8111-111111111111"
    private val sequenceId = "22222222-2222-4222-8222-222222222222"
    private val profileHash = "a".repeat(64)

    @Test fun retainsMetadataOnlyAndTransportFailureIsUnknown() {
        val profile = RemoteSshProfile("example.test", "dev", 2222, "/srv/private")
        val start = RemoteTaskHistory.begin(profile, 100)
        assertEquals(RemoteTaskHistory.Outcome.PENDING, start.outcome)
        assertEquals(RemoteTaskHistory.Outcome.SUCCESS, RemoteTaskHistory.finish(start, 200, 0, false).outcome)
        assertEquals(RemoteTaskHistory.Outcome.FAILURE, RemoteTaskHistory.finish(start, 200, 2, false).outcome)
        assertEquals(RemoteTaskHistory.Outcome.UNKNOWN, RemoteTaskHistory.finish(start, 200, 255, false).outcome)
        assertEquals(RemoteTaskHistory.Outcome.UNKNOWN, RemoteTaskHistory.finish(start, 200, 0, true).outcome)
        val stopped = RemoteTaskHistory.finish(start, 200, null, false, stopped = true)
        assertEquals(RemoteTaskHistory.Outcome.STOPPED, stopped.outcome)
        val raw = RemoteTaskHistory.encode(RemoteTaskHistory.update(listOf(start), stopped))
        assertFalse(raw.contains("example.test"))
        assertFalse(raw.contains("/srv/private"))
        assertEquals(listOf(stopped), RemoteTaskHistory.decode(raw))
    }

    @Test fun nativeCommandIsNonInteractiveAndDoesNotOpenAnIdleShell() {
        val profile = RemoteSshProfile("example.test", "dev", 2222, "/srv/my project")
        val command = profile.nativeTaskCommand("npm test")
        assertTrue(command.contains("ssh -T -p 2222"))
        assertTrue(command.contains("BatchMode=yes"))
        assertTrue(command.contains("StrictHostKeyChecking=yes"))
        assertFalse(command.contains("exec bash -l"))
        assertTrue(profile.taskCommand("npm test").contains("ssh -tt"))
        assertThrows(IllegalArgumentException::class.java) { profile.nativeTaskCommand("bad\ncommand") }
    }

    @Test fun decodeRequiresStrictJsonTypesAndFailsClosedForMalformedRows() {
        fun row(rowId: String = id, started: Any = 100L, duration: Any = 0L, outcome: String = "SUCCESS", code: Any? = 0): org.json.JSONArray =
            org.json.JSONArray().put(rowId).put(profileHash).put(started).put(duration).put(outcome)
                .put(code ?: org.json.JSONObject.NULL)

        assertEquals(1, RemoteTaskHistory.decode(org.json.JSONArray().put(row()).toString()).size)
        val legacy = org.json.JSONArray().put(id).put(profileHash).put(100L).put(0L).put("PENDING").put(org.json.JSONObject.NULL)
        assertEquals(RemoteTaskHistory.Outcome.PENDING,
            RemoteTaskHistory.decode(org.json.JSONArray().put(legacy).toString()).single().outcome)

        val valid = row()
        val invalidRows = listOf(
            row(rowId = "33333333-3333-4333-8333-333333333333", started = "100"),
            row(rowId = "33333333-3333-4333-8333-333333333333", started = 100.75),
            row(rowId = "33333333-3333-4333-8333-333333333333", duration = "0"),
            row(rowId = "33333333-3333-4333-8333-333333333333", duration = 0.5),
            row(rowId = "33333333-3333-4333-8333-333333333333", code = "0"),
            row(rowId = "33333333-3333-4333-8333-333333333333", code = 0.25),
            row(rowId = "33333333-3333-4333-8333-333333333333", outcome = "SUCCESS", code = 1),
            row(rowId = "33333333-3333-4333-8333-333333333333", outcome = "FAILURE", code = 0),
            row(rowId = "33333333-3333-4333-8333-333333333333", outcome = "PENDING", code = 0),
            row(rowId = "33333333-3333-4333-8333-333333333333", outcome = "STOPPED", code = 255),
            org.json.JSONArray().put("33333333-3333-4333-8333-333333333333").put(profileHash).put(100L).put(0L).put("SUCCESS").put(0L).put("partial")
        )
        invalidRows.forEach { bad ->
            val raw = org.json.JSONArray().put(valid).put(bad).toString()
            assertEquals("Malformed unrelated row should not erase valid evidence: $bad", listOf(
                RemoteTaskHistory.decode(org.json.JSONArray().put(valid).toString()).single()
            ), RemoteTaskHistory.decode(raw))
        }
        // Construct raw JSON: JSONArray serialization normalizes integral Doubles to integers.
        val decimalRow = row(rowId = "33333333-3333-4333-8333-333333333333").toString().replace(",100,0,", ",100.0,0,")
        assertTrue(decimalRow.contains(",100.0,0,"))
        assertEquals(RemoteTaskHistory.decode("[${valid}]"), RemoteTaskHistory.decode("[${valid},$decimalRow]"))
        assertTrue(RemoteTaskHistory.decode(org.json.JSONArray().put(valid).put(valid).toString()).isEmpty())
        assertTrue(RemoteTaskHistory.decode(org.json.JSONArray().put(valid).put(valid).put(valid).toString()).isEmpty())
        val malformedDuplicate = row(started = 100.75)
        assertTrue(RemoteTaskHistory.decode(org.json.JSONArray().put(valid).put(malformedDuplicate).toString()).isEmpty())
    }

    @Test fun decodeValidatesSequenceUuidsAndCrossRecordEvidence() {
        fun row(id: String, sequence: String?, step: Any?, total: Any?, profile: String = profileHash): org.json.JSONArray =
            org.json.JSONArray().put(id).put(profile).put(100L).put(1L).put("SUCCESS").put(0L)
                .put(sequence ?: org.json.JSONObject.NULL).put(step ?: org.json.JSONObject.NULL).put(total ?: org.json.JSONObject.NULL)
        fun array(vararg rows: org.json.JSONArray) = org.json.JSONArray().apply { rows.forEach { put(it) } }.toString()

        val first = row(id, sequenceId, 1, 2)
        val secondId = "33333333-3333-4333-8333-333333333333"
        val second = row(secondId, sequenceId, 2, 2)
        assertEquals(2, RemoteTaskHistory.decode(array(first, second)).size)
        assertEquals(RemoteTaskHistory.decode(array(first)), RemoteTaskHistory.decode(array(first, row(secondId, "sequence", 2, 2))))
        assertTrue(RemoteTaskHistory.decode(array(first, row(secondId, sequenceId, 2.5, 2))).isEmpty())
        assertTrue(RemoteTaskHistory.decode(array(first, row(secondId, sequenceId, "2", 2))).isEmpty())
        assertTrue(RemoteTaskHistory.decode(array(first, row(secondId, sequenceId, 2, 3))).isEmpty())
        assertTrue(RemoteTaskHistory.decode(array(first, row(secondId, sequenceId, 2, 2, "b".repeat(64)))).isEmpty())
        assertTrue(RemoteTaskHistory.decode(array(
            row(id, sequenceId, 1, 2), row(secondId, sequenceId, 1, 2)
        )).isEmpty())
        val unrelated = row("44444444-4444-4444-8444-444444444444", null, null, null)
        assertEquals(RemoteTaskHistory.decode(array(unrelated)), RemoteTaskHistory.decode(array(
            first, second, row("55555555-5555-4555-8555-555555555555", sequenceId, "2", 2), unrelated
        )))
        assertEquals(RemoteTaskHistory.decode(array(unrelated)), RemoteTaskHistory.decode(array(
            first, row(secondId, sequenceId, 2, 3), unrelated
        )))
    }
}
