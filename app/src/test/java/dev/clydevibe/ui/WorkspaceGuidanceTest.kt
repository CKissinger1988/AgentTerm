package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class WorkspaceGuidanceTest {
    @Test fun prioritizesSetupBeforeProjectAndSession() {
        assertEquals(WorkspaceGuidance.Next.SETUP, WorkspaceGuidance.next(false, true, true))
        assertEquals(WorkspaceGuidance.Next.PROJECT, WorkspaceGuidance.next(true, false, true))
        assertEquals(WorkspaceGuidance.Next.SESSION, WorkspaceGuidance.next(true, true, false))
        assertEquals(WorkspaceGuidance.Next.REVIEW, WorkspaceGuidance.next(true, true, true))
    }
}
