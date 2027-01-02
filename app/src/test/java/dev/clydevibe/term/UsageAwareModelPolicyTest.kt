package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Assert.assertThrows

class UsageAwareModelPolicyTest {
    private val agentKinds = ProviderOrder.defaults

    @Test
    fun allDefaultPreferencesAreUnverifiedWithNoCostClaim() {
        assertEquals(agentKinds.toSet(), UsageAwareModelPolicy.defaultPreferences.keys)
        UsageAwareModelPolicy.defaultPreferences.values.forEach { preference ->
            assertFalse("kind=${preference.kind}", preference.verified)
            assertNull("kind=${preference.kind}", preference.preferredModel)
            assertTrue("kind=${preference.kind}", preference.costAssumption.isNotEmpty())
            assertFalse("kind=${preference.kind} claims savings",
                preference.costAssumption.lowercase().contains("save") ||
                preference.costAssumption.lowercase().contains("cheaper") ||
                preference.costAssumption.lowercase().contains("free"))
        }
    }

    @Test
    fun manualOverrideTakesPrecedenceAndCarriesNoVerificationClaim() {
        val text = UsageAwareModelPolicy.selectModelGuidance(
            kind = SessionKind.OPENCODE,
            usageClass = UsageAwareModelPolicy.UsageClass.ROUTINE,
            manualOverride = "claude-3-opus",
        )
        assertTrue(text, text.startsWith("Owner override: claude-3-opus — no verification claim"))
        assertFalse(text.lowercase().contains("verified"))
        assertFalse(text.lowercase().contains("save"))

        val guidance = UsageAwareModelPolicy.guidance(
            kind = SessionKind.CLAUDE,
            usageClass = UsageAwareModelPolicy.UsageClass.VISUAL,
            manualOverride = "grok-2",
        )
        assertEquals(SessionKind.CLAUDE, guidance.kind)
        assertTrue(guidance.usesManualOverride)
        assertFalse(guidance.verified)
        assertTrue(guidance.text.startsWith("Owner override: grok-2 — no verification claim"))
    }

    @Test
    fun temporaryModelOverrideRejectsUnboundedOrMultilineInput() {
        for (invalid in listOf("a".repeat(81), "model\ncommand", "model name")) {
            assertThrows(IllegalArgumentException::class.java) {
                UsageAwareModelPolicy.guidance(SessionKind.CODEX, UsageAwareModelPolicy.UsageClass.ROUTINE, invalid)
            }
        }
    }

    @Test
    fun routineWorkOnUnverifiedKindDirectsOwnerToCLI() {
        agentKinds.forEach { kind ->
            val text = UsageAwareModelPolicy.selectModelGuidance(
                kind = kind,
                usageClass = UsageAwareModelPolicy.UsageClass.ROUTINE,
                manualOverride = null,
            )
            assertEquals("No verified low-cost model for ${kind.name}; choose inside CLI", text)
            assertFalse(text.lowercase().contains("save"))
        }
    }

    @Test
    fun nonRoutineWorkReturnsBoundedUnverifiedLabel() {
        val text = UsageAwareModelPolicy.selectModelGuidance(
            kind = SessionKind.OPENCODE,
            usageClass = UsageAwareModelPolicy.UsageClass.COMPLEX,
            manualOverride = null,
        )
        assertTrue(text.lowercase().contains("unverified"))
        assertTrue(text.contains("owner chooses inside cli") || text.contains("owner chooses inside CLI"))
        assertFalse(text.lowercase().contains("save"))
        assertTrue(text.length <= 240)
    }

    @Test
    fun unsupportedKindFailsClosed() {
        val failure = assertThrows(IllegalArgumentException::class.java) {
            UsageAwareModelPolicy.selectModelGuidance(
                kind = SessionKind.SHELL,
                usageClass = UsageAwareModelPolicy.UsageClass.ROUTINE,
                manualOverride = null,
            )
        }
        assertTrue(failure.message!!.contains("Unsupported session kind"))
    }

    @Test
    fun emptyUsageClassFailsClosed() {
        val failure = assertThrows(IllegalArgumentException::class.java) {
            UsageAwareModelPolicy.selectModelGuidance(
                kind = SessionKind.OPENCODE,
                usageClass = null,
                manualOverride = null,
            )
        }
        assertTrue(failure.message!!.contains("Usage class must not be empty"))
    }

    @Test
    fun guidanceTextContainsNoCredentialsOrPromptContent() {
        val sensitive = listOf("password", "api_key", "token=", "secret", "bearer ", "prompt:", "http://", "https://")
        val cases = mutableListOf<String>()
        for (kind in agentKinds) {
            for (usageClass in UsageAwareModelPolicy.UsageClass.entries) {
                cases.add(UsageAwareModelPolicy.selectModelGuidance(kind, usageClass, null))
                cases.add(UsageAwareModelPolicy.selectModelGuidance(kind, usageClass, "some-model"))
            }
        }

        cases.forEach { text ->
            assertTrue("too long: $text", text.length <= 240)
            assertFalse("newline: $text", text.contains('\n'))
            val lower = text.lowercase()
            sensitive.forEach { marker ->
                assertFalse("marker=$marker text=$text", lower.contains(marker))
            }
        }
    }
}
