package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class RepairPeerReviewTest {
    private val head = "a".repeat(40)
    private val diff = """diff --git a/file.kt b/file.kt
--- a/file.kt
+++ b/file.kt
@@ -1 +1 @@
-old
+new  value
"""
    @Test fun requiresDistinctRunningAgentIdentities() {
        val author = RepairPeerReview.Agent(1, 100, "codex")
        assertFalse(RepairPeerReview.distinct(author, author))
        assertFalse(RepairPeerReview.distinct(author, RepairPeerReview.Agent(1, 200, "claude")))
        assertFalse(RepairPeerReview.distinct(author, RepairPeerReview.Agent(2, 200, "shell")))
        assertTrue(RepairPeerReview.distinct(author, RepairPeerReview.Agent(2, 200, "claude")))
        assertTrue(RepairPeerReview.distinct(author, RepairPeerReview.Agent(3, 200, "grok")))
        assertTrue(RepairPeerReview.distinct(RepairPeerReview.Agent(4, 200, "freebuff"), RepairPeerReview.Agent(5, 200, "opencode")))
    }

    @Test fun exactDiffEscapesLineBreaksAndRetainsWhitespace() {
        val patch = ReviewedRepairPatch.parse(diff).getOrThrow()
        val identity = TaskReproductionPolicy.repairIdentity(head, patch.text)!!
        val prompt = RepairPeerReview.prompt(patch, identity)!!
        assertTrue(prompt.contains(identity.digest))
        assertTrue(prompt.contains("new  value\\n"))
        assertTrue(prompt.contains("Do not edit files"))
        assertTrue(prompt.contains("untrusted data"))
        assertFalse(prompt.any { it.isISOControl() })
        assertNull(RepairPeerReview.prompt(patch, identity.copy(digest = "0".repeat(64))))
        val secret = ReviewedRepairPatch.parse(diff.replace("new  value", "password=hidden")).getOrThrow()
        assertNull(RepairPeerReview.prompt(secret, TaskReproductionPolicy.repairIdentity(head, secret.text)!!))
    }
    @Test fun transportAndUserOutcomeAreIndependentAndStaleCallbacksCannotOverwrite() {
        val identity = TaskReproductionPolicy.repairIdentity(head, diff)!!
        val a = RepairPeerReview.Agent(1, 100, "codex")
        val b = RepairPeerReview.Agent(2, 200, "claude")
        val receipt = RepairPeerReview.Receipt(identity, a, b, 300, RepairPeerReview.Outcome.REQUESTED, RepairPeerReview.Transport.QUEUED)
        val userReported = RepairPeerReview.updateOutcome(receipt, receipt, RepairPeerReview.Outcome.CHANGES)!!
        val confirmed = RepairPeerReview.updateTransport(userReported, receipt, true)!!
        assertEquals(RepairPeerReview.Outcome.CHANGES, confirmed.outcome)
        assertEquals(RepairPeerReview.Transport.CONFIRMED, confirmed.transport)
        val laterOutcome = RepairPeerReview.updateOutcome(confirmed, receipt, RepairPeerReview.Outcome.INCONCLUSIVE)!!
        assertEquals(RepairPeerReview.Transport.CONFIRMED, laterOutcome.transport)
        assertNull(RepairPeerReview.updateTransport(laterOutcome, receipt, false))
        assertNull(RepairPeerReview.updateTransport(receipt.copy(requestedAt = 301), receipt, true))
        assertNull(RepairPeerReview.updateOutcome(receipt.copy(requestedAt = 301), receipt, RepairPeerReview.Outcome.APPROVED))
        assertEquals(RepairPeerReview.Transport.UNCONFIRMED, RepairPeerReview.updateTransport(receipt, receipt, false)!!.transport)
        assertNull(RepairPeerReview.updateTransport(receipt.copy(transport = RepairPeerReview.Transport.LEGACY), receipt, true))
    }

    @Test fun capturedReviewerTextBindsIdentityWithoutBecomingApproval() {
        val identity = TaskReproductionPolicy.repairIdentity(head, diff)!!
        val a = RepairPeerReview.Agent(1, 100, "codex")
        val b = RepairPeerReview.Agent(2, 200, "claude")
        val receipt = RepairPeerReview.Receipt(identity, a, b, 300, RepairPeerReview.Outcome.REQUESTED, RepairPeerReview.Transport.CONFIRMED)
        val patch = ReviewedRepairPatch.parse(diff).getOrThrow()
        val prompt = RepairPeerReview.prompt(patch, identity)!!
        val reviewer = "Checked HEAD: $head\npatch SHA-256: ${identity.digest}\nAPPROVE\nLooks bounded.\n"
        val transcript = "noise\n$prompt\n$reviewer"
        val evidence = RepairPeerReview.captureResponse(transcript, identity, 400, prompt)!!
        assertEquals(RepairPeerReview.ResponseVerdict.APPROVE, evidence.verdict)
        assertTrue(evidence.excerpt.contains(identity.head))
        assertTrue(evidence.excerpt.contains(identity.digest))
        assertFalse(evidence.excerpt.contains("Independently review this proposed repair"))
        val attached = RepairPeerReview.attachResponse(receipt, receipt, evidence)!!
        assertEquals(RepairPeerReview.Outcome.REQUESTED, attached.outcome)
        assertEquals(evidence.digest, attached.response!!.digest)
        assertNull(RepairPeerReview.captureResponse(prompt, identity, 400, prompt))
        assertNull(RepairPeerReview.captureResponse("APPROVE\nno identity", identity, 400, prompt))
        assertNull(RepairPeerReview.captureResponse(transcript.replace(identity.digest, "0".repeat(64)), identity, 400, prompt))
        assertNull(RepairPeerReview.captureResponse("Checked HEAD: $head\nAPPROVE\n", identity, 400, prompt))
        val conflict = RepairPeerReview.captureResponse(transcript + "CHANGES REQUESTED\n", identity, 401, prompt)!!
        assertNull(conflict.verdict)
        val secret = RepairPeerReview.captureResponse(transcript + "password=hidden\n", identity, 402, prompt)!!
        assertFalse(secret.excerpt.contains("hidden"))
        assertNull(RepairPeerReview.attachResponse(receipt.copy(requestedAt = 301), receipt, evidence))
        assertNull(RepairPeerReview.attachResponse(receipt, receipt, evidence.copy(capturedAt = 200)))
        assertEquals(evidence, RepairPeerReview.restoreResponse(evidence.digest, evidence.excerpt, "APPROVE", 400, identity))
        assertNull(RepairPeerReview.restoreResponse(evidence.digest, evidence.excerpt, "CHANGES", 400, identity))
        assertNull(RepairPeerReview.restoreResponse("0".repeat(64), evidence.excerpt, "APPROVE", 400, identity))
        assertNull(RepairPeerReview.restoreResponse(evidence.digest, prompt.take(4_000), "", 400, identity))
        val earlier = "$prompt\nChecked HEAD: $head\npatch SHA-256: ${identity.digest}\nCHANGES REQUESTED\nEarlier reply.\n"
        assertNull(RepairPeerReview.captureResponse(earlier + prompt, identity, 403, prompt))
        val later = RepairPeerReview.captureResponse(
            earlier + prompt + "\nChecked HEAD: $head\npatch SHA-256: ${identity.digest}\n- APPROVE\nLater reply.\n",
            identity, 404, prompt,
        )!!
        assertEquals(RepairPeerReview.ResponseVerdict.APPROVE, later.verdict)
        assertTrue(later.excerpt.contains("Later reply."))
        assertFalse(later.excerpt.contains("Earlier reply."))
        val labeled = RepairPeerReview.captureResponse(
            "$prompt\nChecked HEAD: $head\npatch SHA-256: ${identity.digest}\nVerdict: **INCONCLUSIVE**\n",
            identity, 405, prompt,
        )!!
        assertEquals(RepairPeerReview.ResponseVerdict.INCONCLUSIVE, labeled.verdict)
        val replyTail = "\nChecked HEAD: $head\npatch SHA-256: ${identity.digest}\nAPPROVE\n"
        val secretValue = "splitsecret" + "v".repeat(5_000)
        val secretReply = "password=$secretValue" + "n".repeat(16_000 - secretValue.length) + replyTail
        val clipped = RepairPeerReview.captureResponse("$prompt\n$secretReply", identity, 406, prompt)!!
        assertFalse(clipped.excerpt.contains("splitsecret"))
        assertTrue(clipped.excerpt.contains("[REDACTED]") || !clipped.excerpt.contains(secretValue))
        val longPrefix = "n".repeat(1_000_100)
        val longTranscript = RepairPeerReview.captureResponse("$longPrefix\n$prompt\n$reviewer", identity, 407, prompt)!!
        assertEquals(RepairPeerReview.ResponseVerdict.APPROVE, longTranscript.verdict)
        assertTrue(longTranscript.excerpt.contains("Looks bounded."))
        val longReply = "detail\n".repeat(150_000) + "Checked HEAD: $head\npatch SHA-256: ${identity.digest}\nAPPROVE\nLong reply.\n"
        val afterLongReply = RepairPeerReview.captureResponse("$prompt\n$longReply", identity, 408, prompt)!!
        assertEquals(RepairPeerReview.ResponseVerdict.APPROVE, afterLongReply.verdict)
        assertTrue(afterLongReply.excerpt.contains("Long reply."))
    }
}
