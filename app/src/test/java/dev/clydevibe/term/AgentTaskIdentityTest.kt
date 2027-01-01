package dev.clydevibe.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgentTaskIdentityTest {
    @Test fun profileAndRevisionIdentitySurvivesRuntimeSessionIdChanges() {
        val beforeRestart = AgentTaskIdentity.create("c34a1f36-832a-4f9e-8b3e-104f90c2710a", 1_700_000_000_000L)
        val afterRestart = AgentTaskIdentity.create("c34a1f36-832a-4f9e-8b3e-104f90c2710a", 1_700_000_000_000L)

        assertEquals(beforeRestart, afterRestart)
        assertEquals(
            "profile:c34a1f36-832a-4f9e-8b3e-104f90c2710a:1700000000000",
            afterRestart,
        )
        org.junit.Assert.assertNotEquals(AgentTaskIdentity.create("c34a1f36-832a-4f9e-8b3e-104f90c2710a", 1_700_000_000_000L), AgentTaskIdentity.create("c34a1f36-832a-4f9e-8b3e-104f90c2710a", 1_700_000_000_001L))
    }

    @Test fun rejectsInvalidStableProfileIdentityAndRevision() {
        assertNull(AgentTaskIdentity.create(null, 1L))
        assertNull(AgentTaskIdentity.create("", 1L))
        assertNull(AgentTaskIdentity.create("profile:with:delimiter", 1L))
        assertNull(AgentTaskIdentity.create("valid-profile", -1L))
    }
}
