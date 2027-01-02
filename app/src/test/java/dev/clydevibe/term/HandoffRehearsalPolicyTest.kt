package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class HandoffRehearsalPolicyTest {
    private val draft = HandoffRehearsalPolicy.RehearsalDraft(
        revisionId = "profile:task:123", sourceKind = SessionKind.OPENCODE,
        destKind = SessionKind.CODEX, createdAtMs = 1000L, expiresAtMs = 2000L,
        contextSummary = "Owner reviewed checkpoint; no PTY opened."
    )

    @Test fun validDraft() {
        assertTrue(HandoffRehearsalPolicy.isValid(draft))
        assertFalse(HandoffRehearsalPolicy.isValid(draft.copy(revisionId = "a".repeat(100))))
        assertFalse(HandoffRehearsalPolicy.isValid(draft.copy(expiresAtMs = 999L)))
        assertFalse(HandoffRehearsalPolicy.isValid(draft.copy(expiresAtMs = 1000L + 31L * 86400000L)))
        assertFalse(HandoffRehearsalPolicy.isValid(draft.copy(sourceKind = SessionKind.SHELL)))
        assertFalse(HandoffRehearsalPolicy.isValid(draft.copy(contextSummary = "bad\tfield")))
    }

    @Test fun encodeDecodeRoundTrip() {
        listOf(HandoffRehearsalPolicy.DraftState.DRAFT, HandoffRehearsalPolicy.DraftState.REVIEWED,
            HandoffRehearsalPolicy.DraftState.DISCARDED).forEach { state ->
            val original = draft.copy(state = state)
            assertEquals(original, HandoffRehearsalPolicy.decode(HandoffRehearsalPolicy.encode(original)))
        }
    }

    @Test fun decodeRejectsMalformed() {
        listOf(null, "", "bad", "profile:task:123\tSHELL\tCODEX\t1\t2\tDRAFT\t",
            "profile:task:123\tOPENCODE\tCODEX\t1\t2\tUNKNOWN\t").forEach {
            assertNull(HandoffRehearsalPolicy.decode(it))
        }
    }

    @Test fun separationStatementPreserved() {
        assertTrue(HandoffRehearsalPolicy.separationStatement.contains("does not establish"))
        assertTrue(HandoffRehearsalPolicy.separationStatement.contains("original task progress"))
    }
}
