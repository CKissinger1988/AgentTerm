package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderCapabilityPolicyTest {
    private val enabled = ProviderOrder.defaults

    @Test
    fun defaultCapabilitiesAreUnverifiedAndEmpty() {
        assertEquals(ProviderOrder.defaults.toSet(), ProviderCapabilityPolicy.defaultCapabilities.keys)
        ProviderCapabilityPolicy.defaultCapabilities.values.forEach { record ->
            assertFalse("kind=${record.kind}", record.verified)
            assertTrue("kind=${record.kind}", record.domains.isEmpty())
        }
    }

    @Test
    fun emptyEvidenceProducesNoRecommendation() {
        val result = ProviderCapabilityPolicy.recommend(
            domain = ProviderCapabilityPolicy.TaskDomain.ANDROID,
            enabledOrder = enabled,
            capabilities = ProviderCapabilityPolicy.defaultCapabilities,
        )

        assertNull(result.recommended)
        assertTrue(result.ranked.isEmpty())
        assertFalse(result.verifiedEvidenceUsed)
        assertNull(result.ownerOverride)
        assertTrue(result.reason.contains("Unverified; no recommendation for Android."))
        assertTrue(result.reason.contains("No verified provider/model capability evidence is recorded on this device."))
        assertTrue(result.reason.contains("Owner chooses."))
    }

    @Test
    fun verifiedCapabilityMatchesOnlyEnabledProvidersInOrder() {
        val capabilities = ProviderCapabilityPolicy.normalizeCapabilities(
            listOf(
                ProviderCapabilityPolicy.CapabilityRecord(
                    kind = SessionKind.CODEX,
                    verified = true,
                    domains = setOf(ProviderCapabilityPolicy.TaskDomain.CODING),
                ),
                ProviderCapabilityPolicy.CapabilityRecord(
                    kind = SessionKind.OPENCODE,
                    verified = true,
                    domains = setOf(ProviderCapabilityPolicy.TaskDomain.CODING),
                ),
                ProviderCapabilityPolicy.CapabilityRecord(
                    kind = SessionKind.GROK,
                    verified = true,
                    domains = setOf(ProviderCapabilityPolicy.TaskDomain.RESEARCH),
                ),
            )
        )

        val result = ProviderCapabilityPolicy.recommend(
            domain = ProviderCapabilityPolicy.TaskDomain.CODING,
            enabledOrder = listOf(SessionKind.OPENCODE, SessionKind.CLAUDE, SessionKind.CODEX),
            capabilities = capabilities,
        )

        // Preserves enabled order (tie-breaking is owner order), skips disabled/unmatched.
        assertEquals(SessionKind.OPENCODE, result.recommended)
        assertEquals(listOf(SessionKind.OPENCODE, SessionKind.CODEX), result.ranked)
        assertTrue(result.verifiedEvidenceUsed)
        assertTrue(result.reason.contains("Recommended OpenCode for Coding"))
        assertTrue(result.reason.contains("Verified alternatives: Codex"))
        assertTrue(result.reason.contains("Owner may override."))
    }

    @Test
    fun unverifiedRecordsCannotCreateRecommendation() {
        val capabilities = mapOf(
            SessionKind.OPENCODE to ProviderCapabilityPolicy.CapabilityRecord(
                kind = SessionKind.OPENCODE,
                verified = false,
                domains = emptySet(),
            ),
        )

        val result = ProviderCapabilityPolicy.recommend(
            domain = ProviderCapabilityPolicy.TaskDomain.VISUAL,
            enabledOrder = enabled,
            capabilities = capabilities,
        )

        assertNull(result.recommended)
        assertTrue(result.ranked.isEmpty())
        assertFalse(result.verifiedEvidenceUsed)
    }

    @Test
    fun unavailableAgentsAreSkipped() {
        val capabilities = ProviderCapabilityPolicy.normalizeCapabilities(
            listOf(
                ProviderCapabilityPolicy.CapabilityRecord(
                    kind = SessionKind.FREEBUFF,
                    verified = true,
                    domains = setOf(ProviderCapabilityPolicy.TaskDomain.RESEARCH),
                ),
            )
        )

        val result = ProviderCapabilityPolicy.recommend(
            domain = ProviderCapabilityPolicy.TaskDomain.RESEARCH,
            enabledOrder = listOf(SessionKind.OPENCODE, SessionKind.CODEX), // FREEBUFF not enabled
            capabilities = capabilities,
        )

        assertNull(result.recommended)
        assertTrue(result.ranked.isEmpty())
        assertTrue(result.reason.contains("Unverified; no recommendation"))
    }

    @Test
    fun ownerOverrideTakesPrecedenceAndDoesNotFabricateEvidence() {
        val capabilities = ProviderCapabilityPolicy.normalizeCapabilities(
            listOf(
                ProviderCapabilityPolicy.CapabilityRecord(
                    kind = SessionKind.CODEX,
                    verified = true,
                    domains = setOf(ProviderCapabilityPolicy.TaskDomain.CODING),
                ),
            )
        )

        val result = ProviderCapabilityPolicy.applyOwnerOverride(
            domain = ProviderCapabilityPolicy.TaskDomain.CODING,
            enabledOrder = enabled,
            capabilities = capabilities,
            ownerOverride = SessionKind.CLAUDE,
        )

        assertEquals(SessionKind.CLAUDE, result.recommended)
        assertEquals(SessionKind.CLAUDE, result.ownerOverride)
        assertFalse(result.verifiedEvidenceUsed)
        // Ranked still reports verified matches for transparency, but no evidence used for choice.
        assertEquals(listOf(SessionKind.CODEX), result.ranked)
        assertTrue(result.reason.contains("Owner override selected Claude Code for Coding."))
        assertTrue(result.reason.contains("Capability evidence was not used to choose this provider."))
    }

    @Test
    fun invalidOwnerOverrideFailsClosed() {
        val result = ProviderCapabilityPolicy.applyOwnerOverride(
            domain = ProviderCapabilityPolicy.TaskDomain.RESEARCH,
            enabledOrder = listOf(SessionKind.OPENCODE, SessionKind.CODEX),
            capabilities = ProviderCapabilityPolicy.defaultCapabilities,
            ownerOverride = SessionKind.GROK, // not enabled
        )

        assertNull(result.recommended)
        assertNull(result.ownerOverride)
        assertFalse(result.verifiedEvidenceUsed)
        assertTrue(result.reason.contains("Owner override unavailable; GROK is not an enabled agent provider."))
        assertTrue(result.reason.contains("Unverified; no recommendation for Research."))
    }

    @Test
    fun shellCannotBeOverrideOrCapabilityTarget() {
        val result = ProviderCapabilityPolicy.recommend(
            domain = ProviderCapabilityPolicy.TaskDomain.CODING,
            enabledOrder = listOf(SessionKind.SHELL, SessionKind.OPENCODE),
            capabilities = ProviderCapabilityPolicy.defaultCapabilities,
            ownerOverride = SessionKind.SHELL,
        )

        assertNull(result.recommended)
        assertNull(result.ownerOverride)
        assertTrue(result.reason.contains("Owner override unavailable"))
    }

    @Test
    fun reasonTextIsBoundedAndContainsNoCredentialsOrPromptContent() {
        val sensitive = listOf("password", "api_key", "token=", "secret", "Bearer ", "prompt:", "http://", "https://")
        val cases = listOf(
            ProviderCapabilityPolicy.recommend(
                ProviderCapabilityPolicy.TaskDomain.VISUAL, enabled, ProviderCapabilityPolicy.defaultCapabilities,
            ),
            ProviderCapabilityPolicy.recommend(
                ProviderCapabilityPolicy.TaskDomain.CODING,
                enabled,
                ProviderCapabilityPolicy.normalizeCapabilities(
                    listOf(
                        ProviderCapabilityPolicy.CapabilityRecord(
                            SessionKind.OPENCODE, true, setOf(ProviderCapabilityPolicy.TaskDomain.CODING),
                        ),
                        ProviderCapabilityPolicy.CapabilityRecord(
                            SessionKind.CODEX, true, setOf(ProviderCapabilityPolicy.TaskDomain.CODING),
                        ),
                    )
                ),
            ),
            ProviderCapabilityPolicy.applyOwnerOverride(
                ProviderCapabilityPolicy.TaskDomain.RESEARCH,
                listOf(SessionKind.GROK),
                ProviderCapabilityPolicy.defaultCapabilities,
                SessionKind.GROK,
            ),
        )

        cases.forEach { result ->
            assertTrue("too long: ${result.reason.length}", result.reason.length <= 280)
            assertFalse("newline", result.reason.contains('\n'))
            val lower = result.reason.lowercase()
            sensitive.forEach { marker ->
                assertFalse("marker=$marker reason=${result.reason}", lower.contains(marker.lowercase()))
            }
        }
    }

    @Test
    fun malformedCapabilityInputsFailClosed() {
        // Duplicate records rejected by normalizeCapabilities.
        val duplicate = runCatching {
            ProviderCapabilityPolicy.normalizeCapabilities(
                listOf(
                    ProviderCapabilityPolicy.CapabilityRecord(SessionKind.CODEX, true, setOf(ProviderCapabilityPolicy.TaskDomain.CODING)),
                    ProviderCapabilityPolicy.CapabilityRecord(SessionKind.CODEX, true, setOf(ProviderCapabilityPolicy.TaskDomain.ANDROID)),
                )
            )
        }
        assertTrue(duplicate.isFailure)

        // Unverified record cannot claim domains.
        val unverifiedWithDomains = runCatching {
            ProviderCapabilityPolicy.CapabilityRecord(
                SessionKind.CODEX, verified = false, domains = setOf(ProviderCapabilityPolicy.TaskDomain.CODING),
            )
        }
        assertTrue(unverifiedWithDomains.isFailure)

        // Verified record must declare domains.
        val verifiedEmpty = runCatching {
            ProviderCapabilityPolicy.CapabilityRecord(SessionKind.CODEX, verified = true, domains = emptySet())
        }
        assertTrue(verifiedEmpty.isFailure)
    }

    @Test
    fun ambiguousOrUnknownEnabledOrderDoesNotRecommend() {
        val capabilities = ProviderCapabilityPolicy.normalizeCapabilities(
            listOf(
                ProviderCapabilityPolicy.CapabilityRecord(
                    SessionKind.OPENCODE, true, setOf(ProviderCapabilityPolicy.TaskDomain.CODING),
                ),
            )
        )

        val duplicateOrder = ProviderCapabilityPolicy.recommend(
            domain = ProviderCapabilityPolicy.TaskDomain.CODING,
            enabledOrder = listOf(SessionKind.OPENCODE, SessionKind.OPENCODE),
            capabilities = capabilities,
        )
        assertNull(duplicateOrder.recommended)
        assertTrue(duplicateOrder.ranked.isEmpty())

        val unknownOnly = ProviderCapabilityPolicy.recommend(
            domain = ProviderCapabilityPolicy.TaskDomain.CODING,
            enabledOrder = listOf(SessionKind.SHELL),
            capabilities = capabilities,
        )
        assertNull(unknownOnly.recommended)
    }
}
