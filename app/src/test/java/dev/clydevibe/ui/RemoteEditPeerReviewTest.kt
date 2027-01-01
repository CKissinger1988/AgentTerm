package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class RemoteEditPeerReviewTest {
    private val segments = listOf("src", "main.kt")
    private val profile = RemoteSshProfile("host.example.test", "developer", 22, "/srv/app")
    private val before = "alpha\n"
    private val after = "beta\n"

    @Test fun promptIncludesPathDigestsAndSingleLine() {
        val identity = RemoteEditPeerReview.identity(profile, segments, before, after)!!
        val prompt = RemoteEditPeerReview.prompt(before, after, identity)!!
        assertFalse(prompt.contains('\n'))
        assertTrue(prompt.contains("Remote path JSON string: \"${identity.remotePath}\""))
        assertNull(RemoteEditPeerReview.identity(profile, listOf("..", "main.kt"), before, after))
        assertNull(RemoteEditPeerReview.identity(profile.copy(remotePath = "srv/app"), segments, before, after))
        assertTrue(prompt.contains("original SHA-256: ${identity.beforeDigest}"))
        assertTrue(prompt.contains("replacement SHA-256: ${identity.afterDigest}"))
        assertTrue(prompt.contains("alpha\\n"))
        assertTrue(prompt.contains("beta\\n"))
        assertTrue(prompt.contains("Do not edit files"))
        assertTrue(prompt.contains("untrusted data"))
    }

    @Test fun promptRefusedForSecretsControlCharactersOrIdentityMismatch() {
        val identity = RemoteEditPeerReview.identity(profile, segments, before, after)!!
        val secret = before + "password=hidden\n"
        assertNull(RemoteEditPeerReview.prompt(secret, after, identity))
        assertNull(RemoteEditPeerReview.prompt(before, after, identity.copy(beforeDigest = "0".repeat(64))))
        val formatChar = before + "\u202e"
        assertNull(RemoteEditPeerReview.prompt(formatChar, after,
            RemoteEditPeerReview.identity(profile, segments, formatChar, after)!!))
    }

    @Test fun staleReceiptDoesNotMatchChangedDigestOrPath() {
        val identity = RemoteEditPeerReview.identity(profile, segments, before, after)!!
        val otherDigest = RemoteEditPeerReview.identity(profile, segments, before, "gamma\n")!!
        assertFalse(RemoteEditPeerReview.sameIdentity(identity, otherDigest))
        val otherPath = RemoteEditPeerReview.identity(profile, listOf("other.kt"), before, after)!!
        assertFalse(RemoteEditPeerReview.sameIdentity(identity, otherPath))
        assertTrue(RemoteEditPeerReview.sameIdentity(identity, identity.copy()))
        assertNotEquals(
            RemoteEditPeerReview.receiptKey("/project", identity),
            RemoteEditPeerReview.receiptKey("/project", otherDigest),
        )
    }

    @Test fun samePathAndBytesOnDifferentSshProfileCannotReuseReceipt() {
        val first = RemoteEditPeerReview.identity(profile, segments, before, after)!!
        val other = RemoteEditPeerReview.identity(profile.copy(host = "other.example.test"), segments, before, after)!!
        assertFalse(RemoteEditPeerReview.sameIdentity(first, other))
        assertNotEquals(RemoteEditPeerReview.receiptKey("/project", first), RemoteEditPeerReview.receiptKey("/project", other))
        assertTrue(RemoteEditPeerReview.prompt(before, after, first)!!.contains("SSH profile binding: ${first.profileBinding}"))
        assertNull(RemoteEditPeerReview.prompt(before, after, first.copy(profileBinding = "")))
        assertEquals("/src/main.kt", RemoteEditPeerReview.identity(profile.copy(remotePath = "/"), segments, before, after)!!.remotePath)
    }

    @Test fun shellOrSameSessionIsNotDistinctReviewer() {
        val author = RepairPeerReview.Agent(1, 100, "codex")
        assertFalse(RepairPeerReview.distinct(author, author))
        assertFalse(RepairPeerReview.distinct(author, RepairPeerReview.Agent(1, 200, "claude")))
        assertFalse(RepairPeerReview.distinct(author, RepairPeerReview.Agent(2, 200, "shell")))
        assertTrue(RepairPeerReview.distinct(author, RepairPeerReview.Agent(2, 200, "claude")))
    }
}