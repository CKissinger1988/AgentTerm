package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceProfileV3Test {
    @Test fun portableHandoffPreferencesContainOnlySupportedOrder() {
        val order = listOf(SessionKind.CLAUDE, SessionKind.CODEX)
        val profile = WorkspaceProfileV3.handoffPreferences(order)!!
        assertEquals(order, WorkspaceProfileV3.reviewedHandoffOrder(
            WorkspaceProfileV3.decode(WorkspaceProfileV3.encode(profile))!!))
        assertTrue(profile.toolSettings.isEmpty())
        assertNull(WorkspaceProfileV3.handoffPreferences(emptyList()))
        assertNull(WorkspaceProfileV3.handoffPreferences(listOf(SessionKind.SHELL)))
        assertNull(WorkspaceProfileV3.reviewedHandoffOrder(WorkspaceProfileV3.Profile()))
    }

    @Test fun encodeDecodeRoundTrip() {
        val original = WorkspaceProfileV3.Profile(
            layout = WorkspaceProfileV3.LayoutPreference.WORKBENCH,
            preferredAgents = listOf(SessionKind.OPENCODE, SessionKind.CODEX),
            failoverOrder = "CODEX,OPENCODE",
            toolSettings = mapOf("theme" to "dark", "fontSize" to "14")
        )
        val encoded = WorkspaceProfileV3.encode(original)
        val decoded = WorkspaceProfileV3.decode(encoded)
        assertNotNull("decode not null", decoded)
        val d = decoded!!
        assertEquals("layout", original.layout, d.layout)
        assertEquals("preferredAgents", original.preferredAgents.size, d.preferredAgents.size)
        assertEquals("failoverOrder", original.failoverOrder, d.failoverOrder)
        assertEquals("toolSettings", original.toolSettings, d.toolSettings)
    }

    @Test fun decode_version_mismatch() {
        val bad = "4\tWORKBENCH\tOPENCODE\t\t"
        val result = WorkspaceProfileV3.decode(bad)
        assertNull("version mismatch returns null", result)
    }

    @Test fun decode_wrong_field_count() {
        val bad = "3\tWORKBENCH\tOPENCODE"
        val result = WorkspaceProfileV3.decode(bad)
        assertNull("wrong field count returns null", result)
    }

    @Test fun invalidAgentAndTooManySettingsFailClosed() {
        assertNull(WorkspaceProfileV3.encode(WorkspaceProfileV3.Profile(
            preferredAgents = listOf(SessionKind.OPENCODE, SessionKind.SHELL))))
        val settings = (1..6).associate { "tool$it" to "yes" }
        assertNull(WorkspaceProfileV3.encode(WorkspaceProfileV3.Profile(toolSettings = settings)))
    }

    @Test fun rejectsMalformedAndAmbiguousFields() {
        val invalid = listOf(
            "3\tUNKNOWN\t\t\t",
            "3\tDEFAULT\tCODEX,UNKNOWN\t\t",
            "3\tDEFAULT\tCODEX,CODEX\t\t",
            "3\tDEFAULT\tSHELL\t\t",
            "3\tDEFAULT\t\tCODEX,UNKNOWN\t",
            "3\tDEFAULT\t\tCODEX,CODEX\t",
            "3\tDEFAULT\t\t\ttheme=dark,theme=light",
            "3\tDEFAULT\t\t\tbroken",
            "3\tDEFAULT\t\t\ttheme=dark=extra",
            "3\tDEFAULT\t\t\ttheme=",
            "3\tDEFAULT\t\t\ttheme=" + "x".repeat(3000)
        )
        invalid.forEach { assertNull(it, WorkspaceProfileV3.decode(it)) }
        assertNull(WorkspaceProfileV3.encode(WorkspaceProfileV3.Profile(toolSettings = mapOf("x" to "a\tb"))))
    }

    @Test fun multipleAgentsAndSettingsRoundTrip() {
        val profile = WorkspaceProfileV3.Profile(WorkspaceProfileV3.LayoutPreference.IDE,
            listOf(SessionKind.CODEX, SessionKind.CLAUDE), "CODEX,CLAUDE",
            mapOf("theme" to "dark", "fontSize" to "14"))
        assertEquals(profile, WorkspaceProfileV3.decode(WorkspaceProfileV3.encode(profile)))
    }

    @Test fun empty_profile_defaults() {
        val original = WorkspaceProfileV3.Profile()
        val encoded = WorkspaceProfileV3.encode(original)
        val decoded = WorkspaceProfileV3.decode(encoded)
        assertNotNull("decode not null", decoded)
        val d = decoded!!
        assertEquals("default layout", WorkspaceProfileV3.LayoutPreference.DEFAULT, d.layout)
        assertTrue("empty preferred agents", d.preferredAgents.isEmpty())
        assertTrue("empty failover order", d.failoverOrder.isEmpty())
        assertTrue("empty tool settings", d.toolSettings.isEmpty())
    }

    @Test fun compatibility_compatible() {
        val currentLayout = WorkspaceProfileV3.LayoutPreference.DEFAULT
        val currentOrder = listOf(SessionKind.OPENCODE, SessionKind.CODEX)
        val candidate = WorkspaceProfileV3.Profile(
            layout = WorkspaceProfileV3.LayoutPreference.DEFAULT,
            preferredAgents = listOf(SessionKind.OPENCODE)
        )
        val result = WorkspaceProfileV3.compatibility(currentLayout, currentOrder, candidate)
        assertEquals("compatible level", WorkspaceProfileV3.CompatibilityLevel.COMPATIBLE, result.level)
        assertTrue("no reasons", result.reasons.isEmpty())
    }

    @Test fun compatibility_unsupported_agent() {
        val currentLayout = WorkspaceProfileV3.LayoutPreference.DEFAULT
        val currentOrder = listOf(SessionKind.OPENCODE)
        val candidate = WorkspaceProfileV3.Profile(
            layout = WorkspaceProfileV3.LayoutPreference.DEFAULT,
            preferredAgents = listOf(SessionKind.SHELL) // not an agent kind
        )
        val result = WorkspaceProfileV3.compatibility(currentLayout, currentOrder, candidate)
        assertEquals("incompatible level", WorkspaceProfileV3.CompatibilityLevel.INCOMPATIBLE, result.level)
        assertTrue("has unsupported reason", result.reasons.any { it.contains("invalid") })
    }

    @Test fun differencesRequireReviewEvenWhenLayoutMatches() {
        val candidate = WorkspaceProfileV3.Profile(WorkspaceProfileV3.LayoutPreference.DEFAULT,
            listOf(SessionKind.CLAUDE), "CLAUDE,CODEX")
        val result = WorkspaceProfileV3.compatibility(WorkspaceProfileV3.LayoutPreference.DEFAULT,
            listOf(SessionKind.CODEX), candidate)
        assertEquals(WorkspaceProfileV3.CompatibilityLevel.REQUIRES_REVIEW, result.level)
        assertEquals(2, result.reasons.size)
    }
}
