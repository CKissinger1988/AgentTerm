package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandoffRehearsalPolicyTest {
    @Test fun validDraft() {
        val draft = HandoffRehearsalPolicy.RehearsalDraft(
            revisionId = "rev-001",
            sourceKind = SessionKind.OPENCODE,
            destKind = SessionKind.CODEX,
            createdAtMs = System.currentTimeMillis(),
            expiresAtMs = System.currentTimeMillis() + 24 * 60 * 60 * 1000,
            state = HandoffRehearsalPolicy.DraftState.DRAFT,
            contextSummary = "Owner reviewed checkpoint; no PTY opened."
        )
        assertNotNull("draft valid", HandoffRehearsalPolicy.isValid(draft))
    }

    @Test fun invalidRevisionId_tooLong() {
        val draft = HandoffRehearsalPolicy.RehearsalDraft(
            revisionId = "a" * 100, // exceeds MAX_REVISION_ID=64
            sourceKind = SessionKind.OPENCODE,
            destKind = SessionKind.CODEX,
            createdAtMs = 1L,
            expiresAtMs = 2L,
            state = HandoffRehearsalPolicy.DraftState.DRAFT,
            contextSummary = ""
        )
        assertNull("invalid revision id", HandoffRehearsalPolicy.isValid(draft))
    }

    @Test fun invalid_expiryBeforeCreation() {
        val draft = HandoffRehearsalPolicy.RehearsalDraft(
            revisionId = "rev-001",
            sourceKind = SessionKind.OPENCODE,
            destKind = SessionKind.CODEX,
            createdAtMs = 2L,
            expiresAtMs = 1L,
            state = HandoffRehearsalPolicy.DraftState.DRAFT,
            contextSummary = ""
        )
        assertNull("expiry before creation", HandoffRehearsalPolicy.isValid(draft))
    }

    @Test fun encodeDecodeRoundTrip() {
        val original = HandoffRehearsalPolicy.RehearsalDraft(
            revisionId = "rev-002",
            sourceKind = SessionKind.CLAUDE,
            destKind = SessionKind.OPENCODE,
            createdAtMs = 1000L,
            expiresAtMs = 2000L,
            state = HandoffRehearsalPolicy.DraftState.REVIEWED,
            contextSummary = "Checkpoint comparison only; no paths or credentials."
        )
        val encoded = HandoffRehearsalPolicy.encode(original)
        val decoded = HandoffRehearsalPolicy.decode(encoded)
        assertNotNull("decode not null", decoded)
        assertEquals("round-trip revisionId", original.revisionId, decoded.get()!!.revisionId)
        assertEquals("round-trip sourceKind", original.sourceKind.name, decoded.get()!!.sourceKind.name)
        assertEquals("round-trip destKind", original.destKind.name, decoded.get()!!.destKind.name)
        assertEquals("round-trip createdAtMs", original.createdAtMs, decoded.get()!!.createdAtMs)
        assertEquals("round-trip expiresAtMs", original.expiresAtMs, decoded.get()!!.expiresAtMs)
        assertEquals("round-trip state", original.state, decoded.get()!!.state)
        assertEquals("round-trip context", original.contextSummary, decoded.get()!!.contextSummary)
    }

    @Test fun decode_nullAndBlank() {
        assertNull("null", HandoffRehearsalPolicy.decode(null))
        assertNull("blank", HandoffRehearsalPolicy.decode(""))
    }

    @Test fun separationStatementPreserved() {
        val outcome = HandoffRehearsalPolicy.RehearsalOutcome(
            draft = HandoffRehearsalPolicy.RehearsalDraft(
                revisionId = "rev-003",
                sourceKind = SessionKind.GROK,
                destKind = SessionKind.FREEBUFF,
                createdAtMs = 1L,
                expiresAtMs = 2L,
                state = HandoffRehearsalPolicy.DraftState.DRAFT,
                contextSummary = "summary"
            ),
            separationStatement = HandoffRehearsalPolicy.separationStatement,
            reviewOk = true
        )
        assertTrue("separation states output is not progress",
            outcome.separationStatement.contains("does not establish") &&
                outcome.separationStatement.contains("original task progress"))
    }
}