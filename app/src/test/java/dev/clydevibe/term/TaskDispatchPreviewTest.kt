package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class TaskDispatchPreviewTest {
    @Test fun previewReportsActualGatesWithoutAllocatingAttempt() {
        val upstream = TaskInbox.create("Build", TaskInbox.Priority.NORMAL, 100)!!
        val request = TaskInbox.create("Review", TaskInbox.Priority.NORMAL, 100)!!
        val linked = TaskInbox.changeDependencies(listOf(upstream, request), request, setOf(upstream.id), 110)!!
        val gated = TaskInbox.requireArtifacts(linked, true, 120)!!
        val entries = listOf(upstream, gated)
        val before = TaskInbox.encode(entries)
        val preview = TaskDispatchPreview.inspect(entries, gated,
            listOf(SessionKind.SHELL, SessionKind.CODEX, SessionKind.CODEX), 130)!!
        assertEquals("Review", preview.exactText)
        assertEquals(listOf(SessionKind.CODEX), preview.destinations)
        assertEquals(setOf(upstream.id), preview.blockers)
        assertNull(preview.requiredArtifacts)
        assertEquals(TaskWorkWindow.Window.OPEN, preview.timing.window)
        assertEquals(before, TaskInbox.encode(entries))
        assertNull(gated.attempt)
        assertNull(TaskDispatchPreview.inspect(entries, request, emptyList(), 130))
    }

    @Test fun previewSeparatesClockAndInactiveDestination() {
        val entry = TaskInbox.create("Review", TaskInbox.Priority.NORMAL, 100)!!
        val preview = TaskDispatchPreview.inspect(listOf(entry), entry, emptyList(), 99)!!
        assertEquals(TaskWorkWindow.Window.CLOCK_INVALID, preview.timing.window)
        assertTrue(preview.destinations.isEmpty())
        assertEquals(0, preview.requiredArtifacts)
    }
}
