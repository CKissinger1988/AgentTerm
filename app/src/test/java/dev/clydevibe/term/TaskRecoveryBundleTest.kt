package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TaskRecoveryBundleTest {
    @Test fun exportsOnlySelectedReviewMetadataWithoutRestoringAuthority() {
        val one = TaskInbox.create("Verify tests", TaskInbox.Priority.NORMAL, 100)!!
        val criterion = TaskInbox.addCriterion(one, "Tests pass", 101)!!
        val evidence = TaskAcceptance.Evidence("a".repeat(64), "00000000-0000-0000-0000-000000000001",
            "test", 102, 20, "success", 0, "b".repeat(64))
        val linked = TaskInbox.linkEvidence(criterion, criterion.criteria.single().id, evidence, 103)!!
        val other = TaskInbox.create("Unselected private request", TaskInbox.Priority.NORMAL, 100)!!
        val checkpointId = "profile:session-1:100"
        val checkpoint = ProviderFailoverState.StoredCheckpoint(checkpointId, 104, SessionKind.CODEX,
            mapOf(ProviderFailoverCheckpoint.Field.GOAL to "Review result"))
        val selected = TaskRecoveryBundle.EvidenceSelection(linked.id, linked.criteria.single().id)
        val raw = TaskRecoveryBundle.encode(listOf(linked, other), setOf(linked.id), false,
            mapOf(checkpointId to checkpoint), setOf(selected))!!
        val root = JSONObject(raw)
        assertEquals("clydevibe-recovery-review-1", root.getString("format"))
        assertEquals(1, root.getJSONArray("selectedCheckpointNotes").length())
        assertEquals(1, root.getJSONArray("selectedRunnerEvidence").length())
        assertTrue(raw.contains(evidence.digest))
        assertFalse(raw.contains(other.text))
        assertFalse(raw.contains(linked.id))
        assertFalse(raw.contains(checkpointId))
        assertFalse(raw.contains("attempt"))
        assertNull(PortableTaskMetadata.decode(raw))
        val safe = TaskRecoveryBundle.encode(listOf(linked), setOf(linked.id), false, emptyMap(), emptySet())!!
        assertFalse(safe.contains(evidence.digest))
        assertFalse(safe.contains("Review result"))
        assertNull(TaskRecoveryBundle.encode(listOf(linked, other), setOf(other.id), false, emptyMap(), setOf(selected)))
        assertTrue(TaskRecoveryBundle.unchanged(mapOf(checkpointId to checkpoint), mapOf(checkpointId to checkpoint)))
        assertFalse(TaskRecoveryBundle.unchanged(mapOf(checkpointId to checkpoint), mapOf(checkpointId to checkpoint.copy(savedAtMs = 105))))
    }

    @Test fun rejectsMismatchedCheckpointAndRedactsKnownSecrets() {
        val task = TaskInbox.create("Review", TaskInbox.Priority.NORMAL, 1)!!
        val checkpoint = ProviderFailoverState.StoredCheckpoint("one", 2, SessionKind.CODEX,
            mapOf(ProviderFailoverCheckpoint.Field.GOAL to "Review", ProviderFailoverCheckpoint.Field.NEXT to "https://private-token@example.com"))
        assertNull(TaskRecoveryBundle.encode(listOf(task), setOf(task.id), false, mapOf("two" to checkpoint), emptySet()))
        val raw = TaskRecoveryBundle.encode(listOf(task), setOf(task.id), false, mapOf("one" to checkpoint), emptySet())!!
        assertFalse(raw.contains("private-token"))
        assertTrue(raw.contains("[REDACTED]"))
    }
    @Test fun artifactExportRequiresExplicitSelection() {
        val entry = TaskInbox.create("Inspect output", TaskInbox.Priority.NORMAL, 100)!!
        val receipt = TaskArtifactReceipt.Receipt(TaskArtifactReceipt.Kind.PATCH, "session 1", "a".repeat(64), 12, 101)
        val linked = TaskInbox.addArtifact(entry, receipt)!!
        val plain = TaskRecoveryBundle.encode(listOf(linked), setOf(linked.id), false, emptyMap(), emptySet())!!
        assertFalse(plain.contains(receipt.digest))
        val selected = setOf(TaskRecoveryBundle.ArtifactSelection(linked.id, receipt.digest))
        val exported = TaskRecoveryBundle.encode(listOf(linked), setOf(linked.id), false, emptyMap(), emptySet(), selected)!!
        assertTrue(exported.contains(receipt.digest))
        assertNull(TaskRecoveryBundle.encode(listOf(entry), setOf(entry.id), false, emptyMap(), emptySet(), selected))
    }
}
