package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class ProviderFailoverStateTest {
    @Test fun cooldownRoundTripAndExpiry() {
        val now = 1_000L
        val saved = ProviderFailoverState.recordCooldown(emptyList(), SessionKind.GROK, now, 5_000L)
        val encoded = ProviderFailoverState.encodeCooldowns(saved)
        val decoded = ProviderFailoverState.decodeCooldowns(encoded)
        assertEquals(SessionKind.GROK, decoded.single().kind)
        assertEquals(6_000L, ProviderFailoverState.cooldownUntil(decoded, SessionKind.GROK, now))
        assertNull(ProviderFailoverState.cooldownUntil(decoded, SessionKind.GROK, 6_000L))
    }

    @Test fun malformedCooldownsFailClosed() {
        assertTrue(ProviderFailoverState.decodeCooldowns("{bad").isEmpty())
        assertTrue(ProviderFailoverState.decodeCooldowns("{\"SHELL\":1,\"GROK\":-1}").isEmpty())
    }

    @Test fun attemptedProvidersAreBoundToTask() {
        val encoded = ProviderFailoverState.encodeAttempted("task-1", listOf(SessionKind.GROK, SessionKind.FREEBUFF))
        assertEquals(setOf(SessionKind.GROK, SessionKind.FREEBUFF), ProviderFailoverState.decodeAttempted(encoded, "task-1"))
        assertTrue(ProviderFailoverState.decodeAttempted(encoded, "task-2").isEmpty())
        assertTrue(ProviderFailoverState.decodeAttempted("{bad", "task-1").isEmpty())
    }

    @Test fun checkpointFieldsRoundTripWithoutSecrets() {
        val checkpoint = ProviderFailoverCheckpoint.create("task-1", 100L, mapOf(
            ProviderFailoverCheckpoint.Field.GOAL to "Fix quota",
            ProviderFailoverCheckpoint.Field.FAILURE to "usage limit reached",
        ))
        val encoded = ProviderFailoverState.encodeCheckpoint(checkpoint, "task-1", 100L, SessionKind.OPENCODE)
        val decoded = ProviderFailoverState.decodeCheckpoint(encoded)
        assertNotNull(decoded)
        assertEquals("task-1", decoded?.taskId)
        assertEquals(SessionKind.OPENCODE, decoded?.sourceKind)
        assertEquals("Fix quota", decoded?.fields?.get(ProviderFailoverCheckpoint.Field.GOAL))
        assertFalse(encoded.contains("password"))
    }

    @Test fun staleOrWrongTaskCheckpointIsIgnored() {
        val checkpoint = ProviderFailoverCheckpoint.create("task-1", 100L, mapOf(ProviderFailoverCheckpoint.Field.GOAL to "Fix"))
        val decoded = ProviderFailoverState.decodeCheckpoint(
            ProviderFailoverState.encodeCheckpoint(checkpoint, "task-1", 100L, SessionKind.CODEX))
        val restored = decoded?.restore("task-1", 150L, 100L)
        assertNotNull(restored)
        assertNull(decoded?.restore("task-2", 150L, 100L))
        assertNull(decoded?.restore("task-1", 250L, 100L))
    }
}
