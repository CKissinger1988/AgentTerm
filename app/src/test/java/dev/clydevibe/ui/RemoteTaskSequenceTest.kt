package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class RemoteTaskSequenceTest {
    private val profile = RemoteSshProfile("example.org", "developer", 22, "/root/project")

    @Test fun onlySuccessAllowsNextAndExactReviewedProfileIsRetained() {
        val sequence = RemoteTaskSequence.review(profile, "make build\nmake test\nmake check")!!
        assertEquals("make build", sequence.command)
        assertEquals(1, sequence.step)
        assertEquals(3, sequence.total)
        RemoteTaskHistory.Outcome.entries.filter { it != RemoteTaskHistory.Outcome.SUCCESS }.forEach {
            assertNull(sequence.next(it))
        }
        val next = sequence.next(RemoteTaskHistory.Outcome.SUCCESS)!!
        assertEquals(sequence.id, next.id)
        assertEquals(profile, next.profile)
        assertEquals("make test", next.command)
        assertEquals(2, next.step)
        val last = next.next(RemoteTaskHistory.Outcome.SUCCESS)!!
        assertEquals("make check", last.command)
        assertNull(last.next(RemoteTaskHistory.Outcome.SUCCESS))
        assertNull(RemoteTaskSequence.review(profile, "one"))
        assertNull(RemoteTaskSequence.review(profile, List(6) { "command" }.joinToString("\n")))
        assertNull(RemoteTaskSequence.review(profile, "one\nbad\u0000command"))
        assertNull(RemoteTaskSequence.review(profile, "x".repeat(4097) + "\ntwo"))
        assertNull(RemoteTaskSequence.review(profile.copy(host = "-bad"), "one\ntwo"))
    }

    @Test fun metadataCorrelatesStepsWithoutStoringCommandsAndLegacyHistoryStillLoads() {
        val sequence = RemoteTaskSequence.review(profile, "make private-command\nmake test")!!
        val first = RemoteTaskHistory.begin(profile, 10, sequence)
        val finished = RemoteTaskHistory.finish(first, 20, 0, false)
        val second = RemoteTaskHistory.begin(profile, 30, sequence.next(finished.outcome)!!)
        val encoded = RemoteTaskHistory.encode(listOf(first, second))
        assertFalse(encoded.contains("private-command"))
        assertFalse(encoded.contains("example.org"))
        assertEquals(listOf(first, second), RemoteTaskHistory.decode(encoded))
        assertEquals(first.sequenceId, second.sequenceId)
        assertEquals(2, second.step)
        val legacy = org.json.JSONArray().put(org.json.JSONArray().put(first.id).put(first.profile)
            .put(first.started).put(first.duration).put(first.outcome.name).put(org.json.JSONObject.NULL)).toString()
        assertEquals(first.copy(sequenceId = null, step = null, total = null), RemoteTaskHistory.decode(legacy).single())
    }
}
