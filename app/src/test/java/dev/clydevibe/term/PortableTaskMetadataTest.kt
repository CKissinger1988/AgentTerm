package dev.clydevibe.term

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

class PortableTaskMetadataTest {
    @Test fun explicitSelectionPreservesDependenciesButResetsIdentityAndEvidence() {
        val prerequisite = TaskInbox.create("Review baseline", TaskInbox.Priority.NORMAL, 100)!!
        val task = TaskInbox.create("Implement feature", TaskInbox.Priority.HIGH, 100)!!
        val dependent = TaskInbox.changeDependencies(listOf(prerequisite, task), task, setOf(prerequisite.id), 101)!!
        val criterion = TaskInbox.addCriterion(dependent, "Tests pass", 102)!!
        val withNote = TaskInbox.updateDecision(criterion, null, TaskDecisionLog.Kind.CONSTRAINT, "Preserve APIs", 103)!!
        val scheduled = TaskInbox.changeSchedule(withNote, TaskWorkWindow.Schedule(1000, 2000, 3000), 104)!!
        val entries = listOf(prerequisite, scheduled)
        assertNull(PortableTaskMetadata.select(entries, setOf(scheduled.id), false))
        val rows = PortableTaskMetadata.select(entries, entries.map { it.id }.toSet(), false)!!
        assertTrue(rows[1].notes.isEmpty())
        val packed = PortableTaskMetadata.encode(rows)
        assertFalse(packed.contains(prerequisite.id))
        assertFalse(packed.contains(scheduled.id))
        assertFalse(packed.contains("Preserve APIs"))
        assertEquals(rows, PortableTaskMetadata.read(ByteArrayInputStream(packed.toByteArray(Charsets.UTF_8))))
        val restored = PortableTaskMetadata.instantiate(rows, 500)!!
        assertEquals(setOf(restored[0].id), restored[1].prerequisites)
        assertTrue(restored.all { it.state == TaskInbox.State.QUEUED && it.attempt == null && it.provider == null })
        assertNotEquals(prerequisite.id, restored[0].id)
        assertEquals(TaskAcceptance.Verdict.PENDING, restored[1].criteria.single().verdict)
        assertEquals(scheduled.schedule, restored[1].schedule)
        val withNotes = PortableTaskMetadata.select(entries, entries.map { it.id }.toSet(), true)!!
        assertEquals("Preserve APIs", PortableTaskMetadata.instantiate(withNotes, 500)!![1].decisions.single().text)
    }

    @Test fun rejectsCyclesExtraAuthorityFieldsOversizedAndMalformedBytes() {
        val entry = TaskInbox.create("Review", TaskInbox.Priority.NORMAL, 100)!!
        val rows = PortableTaskMetadata.select(listOf(entry), setOf(entry.id), false)!!
        assertNull(PortableTaskMetadata.instantiate(listOf(rows.single().copy(prerequisites = setOf(0))), 200))
        assertNull(PortableTaskMetadata.instantiate(listOf(rows.single().copy(text = "password=private")), 200))
        val payload = PortableTaskMetadata.encode(rows)
        assertNull(PortableTaskMetadata.decode(payload.replace("\"format\"", "\"provider\":\"CODEX\",\"format\"")))
        assertNull(PortableTaskMetadata.read(ByteArrayInputStream(ByteArray(PortableTaskMetadata.MAX_BYTES + 1))))
        assertNull(PortableTaskMetadata.read(ByteArrayInputStream(byteArrayOf(0xc3.toByte(), 0x28))))
    }
    @Test fun repeatRuleSurvivesExplicitExportAndImport() {
        val entry = TaskInbox.create("Review", TaskInbox.Priority.NORMAL, 100)!!
        val scheduled = TaskInbox.changeSchedule(entry, TaskWorkWindow.Schedule(1000), 101)!!
            .copy(repeat = TaskRepeat.Interval.WEEKLY)
        val rows = PortableTaskMetadata.select(listOf(scheduled), setOf(scheduled.id), false)!!
        val decoded = PortableTaskMetadata.decode(PortableTaskMetadata.encode(rows))!!
        assertEquals(TaskRepeat.Interval.WEEKLY, PortableTaskMetadata.instantiate(decoded, 200)!!.single().repeat)
    }
    @Test fun portableTemplateResetsApprovals() {
        val entry = TaskInbox.create("Inspect", TaskInbox.Priority.NORMAL, 100)!!
            .copy(template = TaskTemplates.Progress(TaskTemplates.Template.INSPECT, listOf(101)), updatedAt = 101)
        val rows = PortableTaskMetadata.select(listOf(entry), setOf(entry.id), false)!!
        val restored = PortableTaskMetadata.instantiate(PortableTaskMetadata.decode(PortableTaskMetadata.encode(rows))!!, 200)!!.single()
        assertEquals(TaskTemplates.Template.INSPECT, restored.template!!.template)
        assertTrue(restored.template!!.approved.isEmpty())
    }
}
