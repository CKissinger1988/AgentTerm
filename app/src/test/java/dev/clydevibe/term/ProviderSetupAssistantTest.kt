package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class ProviderSetupAssistantTest {
    private val supported = listOf(
        SessionKind.CODEX,
        SessionKind.CLAUDE,
        SessionKind.OPENCODE,
        SessionKind.GROK,
        SessionKind.FREEBUFF,
    )

    private fun entry(
        kind: SessionKind,
        found: Boolean,
        version: String? = null,
        architecture: ProviderLocalStatus.Architecture = ProviderLocalStatus.Architecture.UNKNOWN,
    ) = ProviderLocalStatus.Entry(kind, found, version, architecture)

    @Test fun eachSupportedKindProducesGuidance() {
        for (kind in supported) {
            val guidance = ProviderSetupAssistant.guidance(
                kind,
                entry(kind, found = true, version = "1.2.3", architecture = ProviderLocalStatus.Architecture.MATCHING_ELF),
            )
            assertNotNull(kind.name, guidance)
            assertEquals(kind, guidance!!.kind)
            assertTrue(guidance.diagnostics.isNotEmpty())
            assertTrue(guidance.steps.isNotEmpty())
        }
    }

    @Test fun missingCommandStateIsActionableAndDoesNotClaimSuccess() {
        val guidance = ProviderSetupAssistant.guidance(
            SessionKind.CODEX,
            entry(SessionKind.CODEX, found = false),
        )!!
        assertEquals(ProviderSetupAssistant.SetupState.MISSING_COMMAND, guidance.state)
        assertTrue(guidance.diagnostics.any { it.contains("not found", ignoreCase = true) })
        assertTrue(guidance.steps.any { it.title.contains("Install", ignoreCase = true) })
        assertNoSuccessClaims(guidance)
        assertNoCommandOrCredentialContent(guidance)
    }

    @Test fun architectureMismatchIsReported() {
        val guidance = ProviderSetupAssistant.guidance(
            SessionKind.CLAUDE,
            entry(SessionKind.CLAUDE, found = true, version = "1.0.0", architecture = ProviderLocalStatus.Architecture.MISMATCH),
        )!!
        assertEquals(ProviderSetupAssistant.SetupState.ARCHITECTURE_MISMATCH, guidance.state)
        assertTrue(guidance.diagnostics.any { it.contains("architecture", ignoreCase = true) })
        assertTrue(guidance.steps.any { it.instruction.contains("architecture", ignoreCase = true) })
        assertNoSuccessClaims(guidance)
    }

    @Test fun versionUnknownIsReportedWithoutFailureClaim() {
        val guidance = ProviderSetupAssistant.guidance(
            SessionKind.OPENCODE,
            entry(SessionKind.OPENCODE, found = true, version = null, architecture = ProviderLocalStatus.Architecture.MATCHING_ELF),
        )!!
        assertEquals(ProviderSetupAssistant.SetupState.VERSION_UNKNOWN, guidance.state)
        assertTrue(guidance.diagnostics.any { it.contains("version is unknown", ignoreCase = true) })
        assertTrue(guidance.diagnostics.none { it.contains("failed", ignoreCase = true) })
        assertNoSuccessClaims(guidance)
    }

    @Test fun presentButUnverifiedArchitectureStatesAreConservative() {
        val launcher = ProviderSetupAssistant.guidance(
            SessionKind.GROK,
            entry(SessionKind.GROK, found = true, version = "0.1.0", architecture = ProviderLocalStatus.Architecture.LAUNCHER),
        )!!
        assertEquals(ProviderSetupAssistant.SetupState.PRESENT_UNVERIFIED, launcher.state)
        assertTrue(launcher.diagnostics.any { it.contains("unverified", ignoreCase = true) })

        val unknown = ProviderSetupAssistant.guidance(
            SessionKind.FREEBUFF,
            entry(SessionKind.FREEBUFF, found = true, version = "0.1.0", architecture = ProviderLocalStatus.Architecture.UNKNOWN),
        )!!
        assertEquals(ProviderSetupAssistant.SetupState.PRESENT_UNVERIFIED, unknown.state)
        assertNoSuccessClaims(launcher)
        assertNoSuccessClaims(unknown)
    }

    @Test fun matchingElfWithVersionIsAuthUnverifiedOnly() {
        val guidance = ProviderSetupAssistant.guidance(
            SessionKind.CODEX,
            entry(SessionKind.CODEX, found = true, version = "1.2.3", architecture = ProviderLocalStatus.Architecture.MATCHING_ELF),
        )!!
        assertEquals(ProviderSetupAssistant.SetupState.AUTH_UNVERIFIED, guidance.state)
        assertTrue(guidance.diagnostics.any { it.contains("authentication is unverified", ignoreCase = true) })
        assertTrue(guidance.steps.any { it.instruction.contains("provider's own", ignoreCase = true) })
        assertTrue(guidance.steps.any { it.instruction.contains("does not read credentials", ignoreCase = true) })
        assertNoSuccessClaims(guidance)
    }

    @Test fun shellIsExcludedAndMismatchedEvidenceFailsClosed() {
        assertFalse(ProviderSetupAssistant.supported(SessionKind.SHELL))
        assertNull(ProviderSetupAssistant.guidance(SessionKind.SHELL, entry(SessionKind.SHELL, found = false)))
        assertNull(ProviderSetupAssistant.guidance(SessionKind.CODEX, null))
        assertNull(ProviderSetupAssistant.guidance(SessionKind.CODEX, entry(SessionKind.CLAUDE, found = false)))
    }

    @Test fun observationsAreBoundedAndLocalOnly() {
        val observations = (1..100).map { i ->
            ProviderInventoryHistory.Observation(
                at = i.toLong(),
                kind = SessionKind.OPENCODE,
                found = i % 2 == 0,
                version = if (i % 2 == 0) "1.0.$i" else null,
                architecture = if (i % 2 == 0) ProviderLocalStatus.Architecture.MATCHING_ELF else ProviderLocalStatus.Architecture.UNKNOWN,
            )
        } + ProviderInventoryHistory.Observation(999L, SessionKind.CODEX, true, "9.9.9", ProviderLocalStatus.Architecture.MATCHING_ELF)

        val guidance = ProviderSetupAssistant.guidance(
            SessionKind.OPENCODE,
            entry(SessionKind.OPENCODE, found = true, version = "1.2.3", architecture = ProviderLocalStatus.Architecture.MATCHING_ELF),
            observations,
        )!!
        assertTrue(guidance.diagnostics.size <= 5)
        assertTrue(guidance.steps.size <= 4)
        assertTrue(guidance.diagnostics.any { it.contains("local metadata only", ignoreCase = true) })
        assertFalse(guidance.diagnostics.any { it.contains("9.9.9") })
    }

    @Test fun boundedInstructionTextHasNoCommandOrCredentialCollection() {
        for (kind in supported) {
            val cases = listOf(
                entry(kind, found = false),
                entry(kind, found = true, version = "1.0.0", architecture = ProviderLocalStatus.Architecture.MISMATCH),
                entry(kind, found = true, version = null, architecture = ProviderLocalStatus.Architecture.MATCHING_ELF),
                entry(kind, found = true, version = "1.0.0", architecture = ProviderLocalStatus.Architecture.LAUNCHER),
                entry(kind, found = true, version = "1.0.0", architecture = ProviderLocalStatus.Architecture.MATCHING_ELF),
            )
            for (case in cases) {
                val guidance = ProviderSetupAssistant.guidance(kind, case)!!
                assertBounded(guidance)
                assertNoCommandOrCredentialContent(guidance)
                assertNoSuccessClaims(guidance)
            }
        }
    }

    private fun assertBounded(guidance: ProviderSetupAssistant.Guidance) {
        assertTrue(guidance.diagnostics.size in 1..5)
        assertTrue(guidance.steps.size in 1..4)
        guidance.diagnostics.forEach {
            assertTrue(it.length <= 240)
            assertTrue(it.isNotBlank())
        }
        guidance.steps.forEach {
            assertTrue(it.title.length <= 80)
            assertTrue(it.instruction.length <= 320)
            assertTrue(it.title.isNotBlank())
            assertTrue(it.instruction.isNotBlank())
        }
    }

    private fun assertNoCommandOrCredentialContent(guidance: ProviderSetupAssistant.Guidance) {
        val forbidden = listOf(
            "pkg install", "apt install", "npm install", "pip install", "cargo install", "curl ", "wget ",
            "adb ", "$(", "`", "&&", "||", "sudo ",
            "enter your password", "enter your token", "enter your api key", "paste your token",
            "paste your api key", "export ", "echo ", "run: ", "execute: ",
        )
        val allText = (guidance.diagnostics + guidance.steps.flatMap { listOf(it.title, it.instruction) })
            .joinToString("\n")
            .lowercase()
        for (pattern in forbidden) {
            assertFalse("Forbidden content '$pattern' in: $allText", allText.contains(pattern.lowercase()))
        }
    }

    private fun assertNoSuccessClaims(guidance: ProviderSetupAssistant.Guidance) {
        val forbidden = listOf(
            "signed in", "authenticated", "working provider", "ready to use",
            "successfully installed", "verified working", "login successful",
            "is healthy", "provider is available",
        )
        val allText = (guidance.diagnostics + guidance.steps.flatMap { listOf(it.title, it.instruction) })
            .joinToString("\n")
            .lowercase()
        for (pattern in forbidden) {
            assertFalse("Success claim '$pattern' in: $allText", allText.contains(pattern.lowercase()))
        }
    }
}
