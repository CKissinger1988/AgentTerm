package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64

class SignedReviewAssertionTest {
    @Test fun signatureBindsExactSubjectAndVerdict() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val key = Base64.getEncoder().encodeToString(pair.public.encoded)
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(pair.public.encoded)
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        val id = TaskReproductionPolicy.RepairIdentity("a".repeat(40), "b".repeat(64))
        val approve = SignedReviewAssertion.Verdict.APPROVE
        val statement = SignedReviewAssertion.repair(id, approve)
        val sig = Signature.getInstance("SHA256withRSA").run {
            initSign(pair.private); update(statement.toByteArray(Charsets.UTF_8))
            Base64.getEncoder().encodeToString(sign())
        }
        assertTrue(SignedReviewAssertion.verify(statement, key, fingerprint, sig))
        assertFalse(SignedReviewAssertion.verify(SignedReviewAssertion.repair(id, SignedReviewAssertion.Verdict.CHANGES_REQUESTED), key, fingerprint, sig))
        assertFalse(SignedReviewAssertion.verify(SignedReviewAssertion.repair(id.copy(digest = "c".repeat(64)), approve), key, fingerprint, sig))
        assertFalse(SignedReviewAssertion.verify(SignedReviewAssertion.diagnosis(DiagnosisPeerReview.Identity("build", 1, 1, id.digest), approve), key, fingerprint, sig))
    }
}
