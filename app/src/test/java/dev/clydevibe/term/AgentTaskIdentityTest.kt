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

    @Test fun lineageSurvivesHandoffAndSameTitleEditsButNotNewTask() {
        val initial = AgentTaskIdentity.create("source", 100L)!!
        val recipient = AgentTaskIdentity.forUpdate(null, null, "Review patch", "target", 200L, initial)
        assertEquals(initial, recipient)
        assertEquals(initial, AgentTaskIdentity.forUpdate(recipient, "Review patch", "Review patch", "target", 201L))
        assertEquals("profile:target:202", AgentTaskIdentity.forUpdate(recipient, "Review patch", "New task", "target", 202L))
        assertNull(AgentTaskIdentity.forUpdate(recipient, "Review patch", null, "target", 203L))
        org.junit.Assert.assertNotEquals(initial, AgentTaskIdentity.create("target", 200L))
    }

    @Test fun invalidOrNoncanonicalLineageFallsBackToLocalRevision() {
        for (invalid in listOf("profile:source:-1", "profile:source:01", "profile:source:9223372036854775808", "other")) {
            assertNull(AgentTaskIdentity.validLineage(invalid))
            assertEquals("profile:local:99", AgentTaskIdentity.lineage(invalid, "local", 99L))
        }
        assertEquals("profile:source:100", AgentTaskIdentity.lineage("profile:source:100", "local", 99L))
    }

    @Test fun rejectsInvalidStableProfileIdentityAndRevision() {
        assertNull(AgentTaskIdentity.create(null, 1L))
        assertNull(AgentTaskIdentity.create("", 1L))
        assertNull(AgentTaskIdentity.create("profile:with:delimiter", 1L))
        assertNull(AgentTaskIdentity.create("valid-profile", -1L))
    }
}
