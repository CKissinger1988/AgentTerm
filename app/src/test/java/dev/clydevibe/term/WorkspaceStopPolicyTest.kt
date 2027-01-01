package dev.clydevibe.term

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceStopPolicyTest {
    @Test fun requiresSameRunningIdentityAndWorkspace() {
        val id = WorkspaceStopPolicy.Identity("profile", 123, "work")
        assertTrue(WorkspaceStopPolicy.canStop(id, id, true))
        assertFalse(WorkspaceStopPolicy.canStop(id, null, true))
        assertFalse(WorkspaceStopPolicy.canStop(id, id, false))
        assertFalse(WorkspaceStopPolicy.canStop(id, id.copy(startedAtMs = 124), true))
        assertFalse(WorkspaceStopPolicy.canStop(id, id.copy(workspace = "other"), true))
        assertFalse(WorkspaceStopPolicy.canStop(id, id.copy(profileId = "other"), true))
        assertFalse(WorkspaceStopPolicy.canStop(id.copy(startedAtMs = 0), id.copy(startedAtMs = 0), true))
    }
}
