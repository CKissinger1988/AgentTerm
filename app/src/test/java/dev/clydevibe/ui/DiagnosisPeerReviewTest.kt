package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class DiagnosisPeerReviewTest {
    private val task = "test"
    private val startedAt = 1_700_000_000_000L
    private val exitCode = 1
    private val failureOutput = "AssertionError: expected 2 but was 1"
    private val diagnosisPrompt = requireNotNull(
        DebugAssist.createPrompt("demo", task, exitCode, null, failureOutput),
    )

    @Test fun identityRejectsBadDigestBinding() {
        val identity = DiagnosisPeerReview.identity(task, startedAt, exitCode, diagnosisPrompt)!!
        assertEquals(64, identity.digest.length)
        assertTrue(identity.digest.matches(Regex("[0-9a-f]{64}")))
        assertNull(DiagnosisPeerReview.identity("", startedAt, exitCode, diagnosisPrompt))
        assertNull(DiagnosisPeerReview.identity(task, 0L, exitCode, diagnosisPrompt))
        assertNull(DiagnosisPeerReview.identity(task, startedAt, exitCode, ""))
        assertNull(DiagnosisPeerReview.prompt(diagnosisPrompt, identity.copy(digest = "0".repeat(64))))
        assertNull(DiagnosisPeerReview.prompt(diagnosisPrompt + "\npassword=visible", identity))
    }

    @Test fun reviewPromptIsSingleLineAndCitesIdentity() {
        val identity = DiagnosisPeerReview.identity(task, startedAt, exitCode, diagnosisPrompt)!!
        val prompt = DiagnosisPeerReview.prompt(diagnosisPrompt, identity)!!
        assertFalse(prompt.contains("\n"))
        assertFalse(prompt.any { it.isISOControl() })
        assertTrue(prompt.contains("Task: $task"))
        assertTrue(prompt.contains("run startedAt: $startedAt"))
        assertTrue(prompt.contains("exit code: $exitCode"))
        assertTrue(prompt.contains("diagnosis prompt SHA-256: ${identity.digest}"))
        assertTrue(prompt.contains("advisory"))
        assertTrue(prompt.contains("does not apply a patch"))
        assertTrue(prompt.contains("does not prove reviewer origin"))
        assertTrue(prompt.contains("Exact diagnosis JSON string:"))
        assertTrue(prompt.contains("Diagnose a failed project task."))
        assertTrue(prompt.contains(failureOutput))
        assertFalse(prompt.contains("press Enter", ignoreCase = true))
    }

    @Test fun requiresDistinctAgentSessionsAndRejectsSelfReview() {
        val author = DiagnosisPeerReview.Agent(1, 100, "codex")
        assertFalse(DiagnosisPeerReview.distinct(author, author))
        assertFalse(DiagnosisPeerReview.distinct(author, DiagnosisPeerReview.Agent(1, 100, "claude")))
        assertFalse(DiagnosisPeerReview.distinct(author, DiagnosisPeerReview.Agent(2, 200, "shell")))
        assertFalse(DiagnosisPeerReview.distinct(author, DiagnosisPeerReview.Agent(1, 200, "claude")))
        assertTrue(DiagnosisPeerReview.distinct(author, DiagnosisPeerReview.Agent(2, 100, "claude")))
    }

    @Test fun capturedReviewerTextRequiresCitationsAfterHandoff() {
        val identity = DiagnosisPeerReview.identity(task, startedAt, exitCode, diagnosisPrompt)!!
        val author = DiagnosisPeerReview.Agent(1, 100, "codex")
        val reviewer = DiagnosisPeerReview.Agent(2, 200, "claude")
        val receipt = DiagnosisPeerReview.Receipt(identity, author, reviewer, 300, DiagnosisPeerReview.Outcome.REQUESTED)
        val handoff = DiagnosisPeerReview.prompt(diagnosisPrompt, identity)!!
        val cited = "Task: $task\nrun startedAt: $startedAt\ndiagnosis prompt SHA-256: ${identity.digest}\nAPPROVE\nBounded analysis.\n"
        val transcript = "noise\n$handoff\n$cited"
        val evidence = DiagnosisPeerReview.captureResponse(transcript, identity, 400, handoff)!!
        assertEquals(DiagnosisPeerReview.ResponseVerdict.APPROVE, evidence.verdict)
        assertFalse(evidence.excerpt.contains(handoffPrefix()))
        assertNull(DiagnosisPeerReview.captureResponse(handoff, identity, 400, handoff))
        assertNull(DiagnosisPeerReview.captureResponse("APPROVE\nno identity", identity, 400, handoff))
        assertNull(DiagnosisPeerReview.captureResponse(transcript.replace(identity.digest, "0".repeat(64)), identity, 400, handoff))
        assertNull(DiagnosisPeerReview.captureResponse("Task: $task\nrun startedAt: $startedAt\nAPPROVE\n", identity, 400, handoff))
        val attached = DiagnosisPeerReview.attachResponse(receipt, receipt, evidence)!!
        assertEquals(DiagnosisPeerReview.Outcome.REQUESTED, attached.outcome)
        assertNull(DiagnosisPeerReview.restoreResponse(evidence.digest, evidence.excerpt + " altered", "APPROVE", 400, identity))
        assertEquals(evidence, DiagnosisPeerReview.restoreResponse(evidence.digest, evidence.excerpt, "APPROVE", 400, identity))
    }

    @Test fun lateTransportUpdateIsIgnored() {
        val identity = DiagnosisPeerReview.identity(task, startedAt, exitCode, diagnosisPrompt)!!
        val author = DiagnosisPeerReview.Agent(1, 100, "codex")
        val reviewer = DiagnosisPeerReview.Agent(2, 200, "claude")
        val receipt = DiagnosisPeerReview.Receipt(identity, author, reviewer, 300, DiagnosisPeerReview.Outcome.REQUESTED, DiagnosisPeerReview.Transport.QUEUED)
        val userReported = DiagnosisPeerReview.updateOutcome(receipt, receipt, DiagnosisPeerReview.Outcome.CHANGES)!!
        val confirmed = DiagnosisPeerReview.updateTransport(userReported, receipt, true)!!
        assertEquals(DiagnosisPeerReview.Outcome.CHANGES, confirmed.outcome)
        assertEquals(DiagnosisPeerReview.Transport.CONFIRMED, confirmed.transport)
        assertNull(DiagnosisPeerReview.updateTransport(confirmed, receipt, false))
        assertNull(DiagnosisPeerReview.updateTransport(receipt.copy(requestedAt = 301), receipt, true))
        assertNull(DiagnosisPeerReview.updateOutcome(receipt.copy(requestedAt = 301), receipt, DiagnosisPeerReview.Outcome.APPROVED))
    }

    private fun handoffPrefix() = "Independently review this checked failure diagnosis prompt"
}