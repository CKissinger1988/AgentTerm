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
}
