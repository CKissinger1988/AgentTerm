package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugAssistTest {
    @Test fun refusesToCreateDiagnosisForSuccessfulTask() {
        assertNull(DebugAssist.createPrompt("demo", "test", 0, null, "All tests passed"))
    }

    @Test fun createsAnalysisOnlyPromptForFailure() {
        val prompt = DebugAssist.createPrompt("demo", "test", 1, null, "AssertionError: expected 2 but was 1")
        requireNotNull(prompt)
        assertTrue(prompt.contains("AssertionError"))
        assertTrue(prompt.contains("unified diff"))
        assertTrue(prompt.contains("do not apply it"))
        assertTrue(prompt.contains("Wait for explicit user approval"))
    }

    @Test fun agentInputIsSingleLineAndCannotSubmitEmbeddedTerminalControls() {
        val input = DebugAssist.toAgentInput("first line\nsecond\rline\u001b[31m")
        assertTrue(input.contains("first line second line"))
        assertFalse(input.contains("\n"))
        assertFalse(input.contains("\r"))
        assertFalse(input.contains("\u001b"))
        val controls = DebugAssist.toAgentInput("safe\u0000text\u0008\u007f")
        assertEquals("safetext", controls)
    }

    @Test fun persistedTaskHistoryRedactsSecretsAndRemainsBounded() {
        val token = "github_pat_" + "z".repeat(30)
        val output = "x".repeat(70_000) + "\nclient_secret=\"private value\" token=$token"
        val safe = DebugAssist.safeHistoryOutput(output, "password=runner-secret")
        assertTrue(safe.length <= 60_000)
        assertFalse(safe.contains(token))
        assertFalse(safe.contains("private value"))
        assertFalse(safe.contains("runner-secret"))
        assertTrue(safe.contains("[REDACTED]"))
        assertTrue(safe.contains("[REDACTED_CREDENTIAL]"))
    }

    @Test fun redactsCommonCloudTokensJwtAndPrivateKeys() {
        val aws = "AKIA" + "A".repeat(16)
        val npm = "npm_" + "b".repeat(36)
        val jwt = "eyJ" + "a".repeat(20) + ".eyJ" + "b".repeat(20) + "." + "c".repeat(20)
        val pem = "-----BEGIN PRIVATE KEY-----\nsecret-material\n-----END PRIVATE KEY-----"
        val input = "AWS=$aws npm=$npm jwt=$jwt\nprivate=$pem"
        val safe = DebugAssist.redact(input)
        assertFalse(safe.contains(aws))
        assertFalse(safe.contains(npm))
        assertFalse(safe.contains(jwt))
        assertFalse(safe.contains("secret-material"))
        assertTrue(safe.contains("[REDACTED_PRIVATE_KEY]"))
        assertTrue(safe.contains("[REDACTED_CREDENTIAL]"))
    }

    @Test fun redactsQuotedCredentialAssignmentsAsAWholeValue() {
        val safe = DebugAssist.redact("client_secret=\"two words\" access_key='another secret'")
        assertFalse(safe.contains("two words"))
        assertFalse(safe.contains("another secret"))
        assertTrue(safe.contains("client_secret=[REDACTED]"))
        assertTrue(safe.contains("access_key=[REDACTED]"))
    }

    @Test fun redactsCredentialsAndBoundsCapturedOutput() {
        val token = "github_pat_" + "a".repeat(30)
        val output = "x".repeat(20_000) + "\ntoken=$token"
        val prompt = DebugAssist.createPrompt("demo", "build", 2, null, output)
        requireNotNull(prompt)
        assertFalse(prompt.contains(token))
        assertTrue(prompt.contains("[REDACTED_CREDENTIAL]"))
        assertTrue(prompt.length < 13_000)
    }
}
