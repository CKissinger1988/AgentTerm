package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgentProfileRulesTest {
    @Test fun supportedKindsAllowOptionalModel() {
        listOf(SessionKind.OPENCODE, SessionKind.CODEX, SessionKind.CLAUDE).forEach { kind ->
            assertNull("kind=$kind", AgentProfileRules.modelError(kind, ""))
            assertNull("kind=$kind", AgentProfileRules.modelError(kind, "  "))
            assertNull("kind=$kind", AgentProfileRules.modelError(kind, "free-model"))
        }
    }

    @Test fun unsupportedKindsRejectNonBlankModel() {
        listOf(SessionKind.GROK, SessionKind.FREEBUFF, SessionKind.SHELL).forEach { kind ->
            assertNull("kind=$kind", AgentProfileRules.modelError(kind, ""))
            assertNull("kind=$kind", AgentProfileRules.modelError(kind, "   "))
            assertEquals("Leave the model blank for ${kind.displayName}. Choose it inside the CLI.",
                AgentProfileRules.modelError(kind, "  custom-model  "))
        }
    }

    @Test fun everySessionKindIsCoveredBySupportsModelFlag() {
        assertEquals(setOf(SessionKind.OPENCODE, SessionKind.CODEX, SessionKind.CLAUDE),
            SessionKind.entries.filter { it.supportsModelFlag }.toSet())
        SessionKind.entries.filterNot { it.supportsModelFlag }.forEach { kind ->
            assertEquals("kind=$kind", "Leave the model blank for ${kind.displayName}. Choose it inside the CLI.",
                AgentProfileRules.modelError(kind, "x"))
        }
    }
}
