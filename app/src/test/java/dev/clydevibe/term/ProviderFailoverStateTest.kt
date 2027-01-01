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

    @Test fun persistedCooldownsAreBoundedAndClockRollbackFailsOpen() {
        val now = 1_000_000L
        val atLimit = ProviderFailoverState.Cooldown(
            SessionKind.GROK, now + ProviderFailoverState.MAX_COOLDOWN_MS,
        )
        val beyondLimit = ProviderFailoverState.Cooldown(
            SessionKind.FREEBUFF, now + ProviderFailoverState.MAX_COOLDOWN_MS + 1L,
        )

        assertEquals(listOf(atLimit), ProviderFailoverState.activeCooldowns(listOf(atLimit), now))
        assertTrue(ProviderFailoverState.activeCooldowns(listOf(beyondLimit), now).isEmpty())
        assertTrue(ProviderFailoverState.activeCooldowns(listOf(atLimit), -1L).isEmpty())

        // A wall-clock rollback cannot stretch a persisted expiry beyond the
        // maximum duration the app itself can create.
        val rollbackNow = 0L
        val originallyValid = ProviderFailoverState.Cooldown(
            SessionKind.GROK, rollbackNow + ProviderFailoverState.MAX_COOLDOWN_MS + 1L,
        )
        assertTrue(ProviderFailoverState.activeCooldowns(listOf(originallyValid), rollbackNow).isEmpty())
    }

    @Test fun attemptedProvidersAreBoundToTask() {
        val encoded = ProviderFailoverState.encodeAttempted("task-1", listOf(SessionKind.GROK, SessionKind.FREEBUFF))
        assertEquals(setOf(SessionKind.GROK, SessionKind.FREEBUFF), ProviderFailoverState.decodeAttempted(encoded, "task-1"))
        assertTrue(ProviderFailoverState.decodeAttempted(encoded, "task-2").isEmpty())
        assertTrue(ProviderFailoverState.decodeAttempted("{bad", "task-1").isEmpty())
    }

    @Test fun attemptsSurviveOtherTaskUpdatesAndLegacyMigration() {
        val legacy = ProviderFailoverState.encodeAttempted("first", listOf(SessionKind.CODEX))
        val second = ProviderFailoverState.recordAttempts(legacy, "second", setOf(SessionKind.CLAUDE))
        val updated = ProviderFailoverState.recordAttempts(second, "first", setOf(SessionKind.GROK))
        assertEquals(setOf(SessionKind.CODEX, SessionKind.GROK), ProviderFailoverState.decodeAttempted(updated, "first"))
        assertEquals(setOf(SessionKind.CLAUDE), ProviderFailoverState.decodeAttempted(updated, "second"))
        val order = listOf(SessionKind.OPENCODE, SessionKind.CODEX, SessionKind.GROK, SessionKind.FREEBUFF)
            .map { ProviderFailoverPolicy.Provider(it) }
        assertEquals(SessionKind.FREEBUFF, ProviderFailoverPolicy.next(order, SessionKind.OPENCODE, 1_000L,
            ProviderFailoverState.decodeAttempted(updated, "first")))
    }

    @Test fun nextProviderCannotRepeatAcrossRecipientTaskLineage() {
        val original = AgentTaskIdentity.create("source", 100L)!!
        val stored = ProviderFailoverState.recordAttempts(null, original, setOf(SessionKind.OPENCODE, SessionKind.CODEX))
        val received = AgentTaskIdentity.forUpdate(null, null, "Continue work", "recipient", 101L, original)!!
        val order = listOf(SessionKind.CODEX, SessionKind.OPENCODE, SessionKind.CLAUDE)
            .map { ProviderFailoverPolicy.Provider(it) }
        assertEquals(SessionKind.CLAUDE, ProviderFailoverPolicy.next(
            order, SessionKind.CODEX, 1_000L, ProviderFailoverState.decodeAttempted(stored, received)))
        val unrelated = AgentTaskIdentity.forUpdate(received, "Continue work", "Unrelated", "recipient", 102L)!!
        assertEquals(SessionKind.OPENCODE, ProviderFailoverPolicy.next(
            order, SessionKind.CODEX, 1_000L, ProviderFailoverState.decodeAttempted(stored, unrelated)))
    }

    @Test fun attemptHistoryIsBoundedAndDoesNotAcceptMalformedKinds() {
        var history: String? = null
        for (i in 1..33) {
            history = ProviderFailoverState.recordAttempts(history, "task-$i", setOf(SessionKind.CODEX))
        }
        assertTrue(ProviderFailoverState.decodeAttempted(history, "task-1").isEmpty())
        assertEquals(setOf(SessionKind.CODEX), ProviderFailoverState.decodeAttempted(history, "task-2"))
        assertEquals(setOf(SessionKind.CODEX), ProviderFailoverState.decodeAttempted(history, "task-33"))
        assertTrue(ProviderFailoverState.decodeAttempted(
            """{"tasks":[{"taskId":"bad","kinds":"CODEX,SHELL"}]}""", "bad").isEmpty())
    }

    @Test fun checkpointFieldsRoundTripWithoutSecrets() {
        val checkpoint = ProviderFailoverCheckpoint.create("task-1", 100L, mapOf(
            ProviderFailoverCheckpoint.Field.GOAL to "Fix quota",
            ProviderFailoverCheckpoint.Field.FAILURE to "usage limit reached",
        ))
        val encoded = ProviderFailoverState.encodeCheckpoint(checkpoint, SessionKind.OPENCODE)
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
            ProviderFailoverState.encodeCheckpoint(checkpoint, SessionKind.CODEX))
        val restored = decoded?.restore("task-1", 150L, 100L)
        assertNotNull(restored)
        assertNull(decoded?.restore("task-2", 150L, 100L))
        assertNull(decoded?.restore("task-1", 250L, 100L))
    }

    @Test fun checkpointExpiresDuringPickerOrEditorDelayAndKeepsTaskRevisionBinding() {
        val checkpoint = ProviderFailoverCheckpoint.create(
            "session-1:revision-7", 1_000L,
            mapOf(ProviderFailoverCheckpoint.Field.GOAL to "Review the patch"),
        )
        val stored = ProviderFailoverState.decodeCheckpoint(
            ProviderFailoverState.encodeCheckpoint(checkpoint, SessionKind.CODEX),
        )

        // It may be restored when the owner selects a provider, but a delay
        // through the editor must not let preview refresh the saved age.
        val selectedAt = 1_100L
        val restored = stored?.restore("session-1:revision-7", selectedAt, 300L)
        assertNotNull(restored)
        assertTrue(restored!!.isCurrent("session-1:revision-7", 1_299L, 300L))
        assertFalse(restored.isCurrent("session-1:revision-7", 1_300L, 300L))
        assertNull(stored.restore("session-1:revision-8", selectedAt, 300L))
    }

    @Test fun retainedCheckpointsMigrateAndStayBoundToExactRevision() {
        val first = ProviderFailoverCheckpoint.create("source:1", 50, mapOf(
            ProviderFailoverCheckpoint.Field.GOAL to "Goal",
            ProviderFailoverCheckpoint.Field.DIRECTIONS to "Keep existing features",
            ProviderFailoverCheckpoint.Field.COMPLETED to "Unit tests",
            ProviderFailoverCheckpoint.Field.FILES to "README.md",
            ProviderFailoverCheckpoint.Field.NEXT to "Review",
        ))
        val legacy = ProviderFailoverState.encodeCheckpoint(first, SessionKind.CODEX)
        val copy = ProviderFailoverCheckpoint.create("target:2", first.savedAtMs, first.preview())
        val history = ProviderFailoverState.recordCheckpoint(legacy, copy, SessionKind.CODEX)
        assertEquals(first.preview(), ProviderFailoverState.checkpointForTask(history, "source:1")!!.fields)
        assertEquals(first.preview(), ProviderFailoverState.checkpointForTask(history, "target:2")!!.fields)
        assertNull(ProviderFailoverState.checkpointForTask(history, "target:3"))
        assertEquals(50L, ProviderFailoverState.checkpointForTask(history, "target:2")!!.savedAtMs)
        val cleared = ProviderFailoverState.removeCheckpoint(history, "target:2")
        assertNull(ProviderFailoverState.checkpointForTask(cleared, "target:2"))
        assertNotNull(ProviderFailoverState.checkpointForTask(cleared, "source:1"))
    }

    @Test fun checkpointRetentionIsBoundedAndDuplicateIdentityFailsClosed() {
        var history: String? = null
        for (i in 1..33) {
            val checkpoint = ProviderFailoverCheckpoint.create("task:$i", i.toLong(),
                mapOf(ProviderFailoverCheckpoint.Field.GOAL to "Goal $i"))
            history = ProviderFailoverState.recordCheckpoint(history, checkpoint, SessionKind.CLAUDE)
        }
        assertEquals(32, ProviderFailoverState.retainedCheckpoints(history).size)
        assertNull(ProviderFailoverState.checkpointForTask(history, "task:1"))
        assertNotNull(ProviderFailoverState.checkpointForTask(history, "task:33"))
        val one = ProviderFailoverState.encodeCheckpoint(
            ProviderFailoverCheckpoint.create("dup", 1, mapOf(ProviderFailoverCheckpoint.Field.GOAL to "x")),
            SessionKind.CODEX)
        assertTrue(ProviderFailoverState.retainedCheckpoints("{\"checkpoints\":[$one,$one]}").isEmpty())
    }
}
