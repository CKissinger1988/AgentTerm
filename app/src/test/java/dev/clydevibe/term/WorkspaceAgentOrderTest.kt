package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class WorkspaceAgentOrderTest {
    @Test fun preferredOrderNeverAddsFilteredProviders() {
        val eligible = listOf(SessionKind.CODEX, SessionKind.CLAUDE, SessionKind.OPENCODE)
        val preferred = listOf(SessionKind.GROK, SessionKind.OPENCODE)
        assertEquals(listOf(SessionKind.OPENCODE, SessionKind.CODEX, SessionKind.CLAUDE),
            WorkspaceAgentOrder.rank(eligible, preferred))
        assertEquals(eligible, WorkspaceAgentOrder.rank(eligible, emptyList()))
        assertEquals(emptyList<SessionKind>(), WorkspaceAgentOrder.rank(emptyList(), preferred))
    }

    @Test fun portableMetadataPreservesOrderAndExplicitEmptyList() {
        val preferred = listOf(SessionKind.GROK, SessionKind.CODEX)
        assertEquals(preferred, WorkspaceAgentOrder.decodePreferences(WorkspaceAgentOrder.export(preferred)!!))
        assertEquals(emptyList<SessionKind>(), WorkspaceAgentOrder.decodePreferences(WorkspaceAgentOrder.export(emptyList())!!))
        assertNull(WorkspaceAgentOrder.export(listOf(SessionKind.SHELL)))
        assertNull(WorkspaceAgentOrder.decodePreferences("3\tDEFAULT\tCODEX\tGROK\t"))
    }
}
