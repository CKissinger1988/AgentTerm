package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceProfileV3Test {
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
        assertEquals("layout", original.layout, decoded.get().layout)
        assertEquals("preferredAgents", original.preferredAgents.size, decoded.get().preferredAgents.size)
        assertEquals("failoverOrder", original.failoverOrder, decoded.get().failoverOrder)
        assertEquals("toolSettings", original.toolSettings, decoded.get().toolSettings)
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

    @Test fun invalid_agent_kind_filtered() {
        val profile = WorkspaceProfileV3.Profile(
            layout = WorkspaceProfileV3.LayoutPreference.DEFAULT,
            preferredAgents = listOf(SessionKind.OPENCODE, SessionKind.SHELL), // SHELL is not an agent kind
            failoverOrder = "",
            toolSettings = mapOf()
        )
        val encoded = WorkspaceProfileV3.encode(profile)
        val decoded = WorkspaceProfileV3.decode(encoded)
        assertNotNull("decode not null", decoded)
        assertTrue("SHELL filtered out", decoded.get().preferredAgents.contains(SessionKind.OPENCODE))
        assertFalse("SHELL present", decoded.get().preferredAgents.contains(SessionKind.SHELL))
    }

    @Test fun too_many_tool_settings() {
        val profile = WorkspaceProfileV3.Profile(
            layout = WorkspaceProfileV3.LayoutPreference.DEFAULT,
            preferredAgents = listOf(SessionKind.OPENCODE),
            failoverOrder = "",
            toolSettings = mapOf("a" to "1", "b" to "2", "c" to "3", "d" to "4", "e" to "5", "f" to "6")
        )
        val encoded = WorkspaceProfileV3.encode(profile)
        val decoded = WorkspaceProfileV3.decode(encoded)
        assertNull("6 tool settings fail-closed returns null", decoded)
    }

    @Test fun empty_profile_defaults() {
        val original = WorkspaceProfileV3.Profile()
        val encoded = WorkspaceProfileV3.encode(original)
        val decoded = WorkspaceProfileV3.decode(encoded)
        assertNotNull("decode not null", decoded)
        assertEquals("default layout", WorkspaceProfileV3.LayoutPreference.DEFAULT, decoded.get().layout)
        assertTrue("empty preferred agents", decoded.get().preferredAgents.isEmpty())
        assertTrue("empty failover order", decoded.get().failoverOrder.isEmpty())
        assertTrue("empty tool settings", decoded.get().toolSettings.isEmpty())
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
        assertTrue("has unsupported reason", result.reasons.any { it.contains("Unsupported") })
    }
}