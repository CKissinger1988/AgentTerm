package dev.clydevibe.ui

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Test

class ApkSigningLineageTest {
    private val oldCert = "569bc5206579e55364e6b19cd79408e5952ed5e44fa54fa015584bf63bb6a588"
    private val newCert = "a153beedf1a96e52e5a56fc25580fc2c514dd02a5eaf65465e344a9474cd3d0b"
    private val attrId = intArrayOf(0x8c, 0x6f, 0xa0, 0x3b) // 1000370060 little-endian

    private fun fixture(name: String): ByteArray =
        javaClass.classLoader?.getResourceAsStream("signing/$name")?.use { it.readBytes() }
            ?: error("Missing signing fixture $name")

    private fun projectWith(name: String, bytes: ByteArray): Pair<File, File> {
        val root = Files.createTempDirectory("lineage-test").toFile().canonicalFile
        val apk = File(root, name).apply { writeBytes(bytes) }
        return root to apk
    }

    private fun proofAttributeRange(apk: ByteArray): IntRange {
        var found = -1
        for (i in 0..apk.size - attrId.size) {
            if (attrId.indices.all { apk[i + it] == attrId[it].toByte() }) {
                found = i
                break
            }
        }
        check(found >= 0) { "Proof-of-rotation attribute not found in fixture" }
        val declaredLength = (apk[found - 4].toInt() and 0xff) or
            ((apk[found - 3].toInt() and 0xff) shl 8) or
            ((apk[found - 2].toInt() and 0xff) shl 16) or
            ((apk[found - 1].toInt() and 0xff) shl 24)
        val valueLength = declaredLength - 4
        return (found + 4) until (found + 4 + valueLength)
    }

    @Test fun verifiesRealApksignerProofOfRotationFixtureAndBindsCurrentSigner() {
        val bytes = fixture("rotation-v3.apk")
        val (root, apk) = projectWith("rotation-v3.apk", bytes)
        try {
            assertTrue(ZipFile(apk).use { it.getEntry("AndroidManifest.xml") != null })
            val result = ApkSigningLineage.verify(root, apk, setOf(newCert),
                expectedSha256 = ApkReleaseLab.fingerprint(root, apk).sha256)
            assertEquals(ApkSigningLineage.Status.VERIFIED, result.status)
            assertEquals("v3.1", result.block)
            val chain = result.chain ?: error("Expected verified chain")
            assertEquals(2, chain.nodes.size)
            assertEquals("CN=ClydeVibe old", chain.nodes[0].subject)
            assertEquals(oldCert, chain.nodes[0].sha256)
            assertNull(chain.nodes[0].signedByParentAlgorithm)
            assertFalse(chain.nodes[0].isLeaf)
            assertEquals("CN=ClydeVibe new", chain.nodes[1].subject)
            assertEquals(newCert, chain.nodes[1].sha256)
            assertEquals("RSA-PKCS1-SHA256", chain.nodes[1].signedByParentAlgorithm)
            assertTrue(chain.nodes[1].isLeaf)
            assertEquals(newCert, chain.currentSignerSha256)
            val report = ApkSigningLineage.format(result)
            assertTrue(report.contains("Proof-of-rotation verification: Verified"))
            assertTrue(report.contains("APK Signature Scheme block: v3.1"))
            assertTrue(report.contains("CN=ClydeVibe old"))
            assertTrue(report.contains("Scope: this verifies"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun extractsAndVerifiesEncodedLineageValueDirectly() {
        val apk = fixture("rotation-v3.apk")
        val range = proofAttributeRange(apk)
        val value = apk.copyOfRange(range.first, range.last + 1)
        val chain = ApkSigningLineage.verifyLineageForTest(value)
        assertEquals(2, chain.nodes.size)
        assertEquals(newCert, chain.currentSignerSha256)

        val tampered = value.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0x01).toByte()
        assertTrue(runCatching { ApkSigningLineage.verifyLineageForTest(tampered) }.isFailure)
        val truncated = value.copyOf(value.size - 1)
        assertTrue(runCatching { ApkSigningLineage.verifyLineageForTest(truncated) }.isFailure)
    }

    @Test fun singleKeyApkHasNoProofOfRotationAndReportsItSeparately() {
        val bytes = fixture("single-key-v3.apk")
        val (root, apk) = projectWith("single-key-v3.apk", bytes)
        try {
            val result = ApkSigningLineage.verify(root, apk, setOf(newCert))
            assertEquals(ApkSigningLineage.Status.NO_PROOF_OF_ROTATION, result.status)
            assertEquals("v3", result.block)
            assertNull(result.chain)
            assertTrue(result.detail.contains("does not prove the signing key was never rotated"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun rejectsTamperedLineageSignatureAndMalformedOrNonZipFiles() {
        val original = fixture("rotation-v3.apk")
        val range = proofAttributeRange(original)
        val tampered = original.copyOf()
        tampered[range.last] = (tampered[range.last].toInt() xor 0x01).toByte()
        val (root, apk) = projectWith("tampered.apk", tampered)
        try {
            val result = ApkSigningLineage.verify(root, apk, setOf(newCert))
            assertEquals(ApkSigningLineage.Status.INVALID, result.status)
            assertNull(result.chain)
            assertTrue(result.detail.contains("failed cryptographic or structural validation") ||
                result.detail.contains("could not be accepted"))
            val text = File(root, "not-an-apk.apk").apply { writeText("plain text") }
            assertEquals(ApkSigningLineage.Status.INVALID,
                ApkSigningLineage.verify(root, text, setOf(newCert)).status)
            val truncated = File(root, "truncated.apk").apply { writeBytes(original.copyOf(120)) }
            assertEquals(ApkSigningLineage.Status.INVALID,
                ApkSigningLineage.verify(root, truncated, setOf(newCert)).status)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun reportsSignerMismatchAndChangedOrUnavailableEvidenceWithoutApproval() {
        val bytes = fixture("rotation-v3.apk")
        val (root, apk) = projectWith("rotation-v3.apk", bytes)
        try {
            val wrongSigner = ApkSigningLineage.verify(root, apk, setOf(oldCert))
            assertEquals(ApkSigningLineage.Status.SIGNER_MISMATCH, wrongSigner.status)
            assertEquals(2, wrongSigner.chain?.nodes?.size)
            assertTrue(wrongSigner.detail.contains("Android-reported current signer fingerprints"))

            assertEquals(ApkSigningLineage.Status.UNAVAILABLE,
                ApkSigningLineage.verify(root, apk, setOf(newCert), expectedSha256 = "0".repeat(64)).status)
            assertEquals(ApkSigningLineage.Status.UNAVAILABLE,
                ApkSigningLineage.verify(root, apk, emptySet()).status)
            assertEquals(ApkSigningLineage.Status.UNAVAILABLE,
                ApkSigningLineage.verify(root, apk, setOf("not-a-fingerprint")).status)

            val outsideRoot = Files.createTempDirectory("lineage-outside").toFile().canonicalFile
            try {
                val outside = File(outsideRoot, "outside.apk").apply { writeBytes(bytes) }
                assertEquals(ApkSigningLineage.Status.UNAVAILABLE,
                    ApkSigningLineage.verify(root, outside, setOf(newCert)).status)
            } finally {
                outsideRoot.deleteRecursively()
            }
        } finally {
            root.deleteRecursively()
        }
    }

}
