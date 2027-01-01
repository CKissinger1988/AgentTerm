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

    @Test fun artifactPrerequisitesRequireFreshExactChecksAndPreserveCompletionGate() {
        val source = TaskInbox.create("Produce report", TaskInbox.Priority.NORMAL, 100)!!
        val receipt = TaskArtifactReceipt.Receipt(TaskArtifactReceipt.Kind.REPORT, "session-1", "a".repeat(64), 12, 110)
        val attached = TaskInbox.addArtifact(source, receipt)!!
        val complete = TaskInbox.complete(attached, 120)!!
        val target = TaskInbox.create("Review report", TaskInbox.Priority.NORMAL, 100)!!
        val linked = TaskInbox.changeDependencies(listOf(complete, target), target, setOf(complete.id), 130)!!
        val gated = TaskInbox.requireArtifacts(linked, true, 140)!!
        val entries = listOf(complete, gated)
        val requirement = TaskInbox.artifactRequirements(entries, gated)!!.single()
        val check = TaskInbox.ArtifactCheck(requirement, 150)
        assertEquals(entries, TaskInbox.decode(TaskInbox.encode(entries)))
        assertNull(TaskInbox.prepare(gated, SessionKind.CODEX, 160, entries))
        assertNotNull(TaskInbox.prepare(gated, SessionKind.CODEX, 160, entries, verifiedArtifacts = listOf(check)))
        assertNull(TaskInbox.prepare(gated, SessionKind.CODEX, 149, entries, verifiedArtifacts = listOf(check)))
        assertNull(TaskInbox.prepare(gated, SessionKind.CODEX, 151 + TaskInbox.ARTIFACT_CHECK_MAX_AGE_MS, entries, verifiedArtifacts = listOf(check)))
        val changed = complete.copy(artifacts = listOf(receipt.copy(digest = "b".repeat(64))))
        assertNull(TaskInbox.prepare(gated, SessionKind.CODEX, 160, listOf(changed, gated), verifiedArtifacts = listOf(check)))
        val missing = complete.copy(artifacts = emptyList())
        assertNull(TaskInbox.artifactRequirements(listOf(missing, gated), gated))
        assertNull(TaskInbox.prepare(gated, SessionKind.CODEX, 160, listOf(missing, gated), verifiedArtifacts = listOf(check)))
        val incomplete = complete.copy(state = TaskInbox.State.QUEUED)
        assertNull(TaskInbox.prepare(gated, SessionKind.CODEX, 160, listOf(incomplete, gated), verifiedArtifacts = listOf(check)))
    }

    @Test fun portableRequirementsSurviveWithoutExportingEvidence() {
        val task = TaskInbox.requireArtifacts(TaskInbox.create("Review", TaskInbox.Priority.NORMAL, 100)!!, true, 110)!!
        val rows = PortableTaskMetadata.select(listOf(task), setOf(task.id), false)!!
        val imported = PortableTaskMetadata.instantiate(PortableTaskMetadata.decode(PortableTaskMetadata.encode(rows))!!, 200)!!.single()
        assertTrue(imported.requirePrerequisiteArtifacts)
        assertTrue(imported.artifacts.isEmpty())
        assertNotEquals(task.id, imported.id)
    }
}
