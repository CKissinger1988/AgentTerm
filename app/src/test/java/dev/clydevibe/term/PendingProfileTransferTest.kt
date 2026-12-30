package dev.clydevibe.term

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PendingProfileTransferTest {
    private val groups = listOf("Default", "Remote", "Review")
    private fun raw(id: String, workspace: String, name: String = "Agent", remote: Boolean = false) =
        JSONObject().put("id", id).put("kind", "CODEX").put("workspaceName", workspace)
            .put("customName", name).put("remoteLaunchRequiresReview", remote)
            .put("workingDirectory", "/root/project").put("taskNotes", "Keep me")
            .put("bookmarks", JSONArray().put(JSONObject().put("id", "bookmark")))
            .put("futureField", 123).toString()

    @Test fun movesSelectedMetadataAndPreservesLegacyRemoteReview() {
        val remote = raw("one", "Remote", "SSH user@host")
        val other = raw("two", "Remote")
        val unrelated = raw("three", "Default")
        val result = PendingProfileTransfer.plan(setOf(remote, other, unrelated, "bad json"),
            emptySet(), setOf("one", "two"), "Remote", "Review", groups)!!
        assertEquals(2, result.moved.size)
        assertTrue(unrelated in result.profiles)
        assertTrue("bad json" in result.profiles)
        val moved = result.profiles.mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
            .first { it.getString("id") == "one" }
        assertEquals("Review", moved.getString("workspaceName"))
        assertTrue(moved.getBoolean("remoteLaunchRequiresReview"))
        assertEquals("Keep me", moved.getString("taskNotes"))
        assertEquals("bookmark", moved.getJSONArray("bookmarks").getJSONObject(0).getString("id"))
        assertEquals(123, moved.getInt("futureField"))
        assertEquals("/root/project", moved.getString("workingDirectory"))
        assertTrue(SessionRecoveryPolicy.needsRemoteReconnect(true, "Review", moved.getString("customName")))
    }

    @Test fun rejectsStaleAttachedDuplicateOrUnknownDestinationsAtomically() {
        val one = raw("one", "Remote")
        val two = raw("two", "Remote")
        val records = setOf(one, two)
        fun plan(selected: Set<String>, attached: Set<String> = emptySet(), target: String = "Review",
                 input: Set<String> = records, source: String = "Remote") =
            PendingProfileTransfer.plan(input, attached, selected, source, target, groups)
        assertNull(plan(setOf("one", "missing")))
        assertNull(plan(setOf("one", "two"), attached = setOf("two")))
        assertNull(plan(setOf("one"), target = "Missing"))
        assertNull(plan(setOf("one"), target = "Remote"))
        assertNull(plan(setOf("one"), source = "Default"))
        assertNull(plan(setOf("one"), input = records + raw("one", "Remote", "Duplicate")))
        assertNull(plan(emptySet()))
    }
}
