package dev.clydevibe.term

import org.junit.Assert.*
import org.junit.Test

class WorkspaceNamePolicyTest {
    @Test fun validatesLabelsAndReservedNames() {
        assertEquals("Feature work", WorkspaceNamePolicy.normalize("  Feature work  "))
        assertNull(WorkspaceNamePolicy.normalize("bad\nname"))
        assertNull(WorkspaceNamePolicy.normalize("x".repeat(49)))
        assertTrue(WorkspaceNamePolicy.isReserved("remote"))
        assertTrue(WorkspaceNamePolicy.isReserved("Default"))
    }

    @Test fun renameAndRemovalDoNotOverwriteGroupsOrLosePendingProfiles() {
        val known = listOf("Default", "Remote", "Feature work", "Review")
        assertTrue(WorkspaceNamePolicy.canRename("Feature work", "feature work", known))
        assertTrue(WorkspaceNamePolicy.canRename("Feature work", "New feature", known))
        assertFalse(WorkspaceNamePolicy.canRename("Feature work", "review", known))
        assertFalse(WorkspaceNamePolicy.canRename("Feature work", "Remote", known))
        assertFalse(WorkspaceNamePolicy.canRename("Remote", "New remote", known))
        assertTrue(WorkspaceNamePolicy.canRemove("Review", known, 0, 0))
        assertFalse(WorkspaceNamePolicy.canRemove("Review", known, 1, 0))
        assertFalse(WorkspaceNamePolicy.canRemove("Review", known, 0, 1))
        assertFalse(WorkspaceNamePolicy.canRemove("Default", known, 0, 0))
    }
}
