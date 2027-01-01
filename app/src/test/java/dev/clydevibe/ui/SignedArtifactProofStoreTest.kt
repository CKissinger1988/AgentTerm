package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class SignedArtifactProofStoreTest {
    private fun proof(n: Int) = SignedArtifactProofStore.Proof("out$n.bin", "out/artifact.bin", "ci/$n",
        "AAAA", "BBBB", "a".repeat(64), 42L, "b".repeat(64))

    @Test fun roundTripAndBoundedAppend() {
        val first = proof(1)
        val all = (1..SignedArtifactProofStore.MAX_PROOFS).map(::proof)
        assertEquals(all, SignedArtifactProofStore.read(SignedArtifactProofStore.encode(all)))
        assertEquals(all, SignedArtifactProofStore.append(all, first))
        assertNull(SignedArtifactProofStore.append(all, proof(11)))
        assertEquals(emptyList<SignedArtifactProofStore.Proof>(), SignedArtifactProofStore.read(null))
    }

    @Test fun rejectsMalformedOrAmbiguousRecords() {
        val first = proof(1)
        val raw = SignedArtifactProofStore.encode(listOf(first))
        assertNull(SignedArtifactProofStore.read(raw.replace("42", "\"42\"")))
        assertNull(SignedArtifactProofStore.read(raw.replace("out/artifact.bin", "../artifact.bin")))
        assertNull(SignedArtifactProofStore.read(raw.replace(first.observedSha256, "wrong")))
        assertNull(SignedArtifactProofStore.read(raw.replace("AAAA", "invalid key")))
        assertTrue(runCatching { SignedArtifactProofStore.encode(listOf(first, first)) }.isFailure)
    }
}
