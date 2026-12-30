package dev.clydevibe.ui

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Test

class ApkSigningLineageTest {
    private val oldCert = "569bc5206579e55364e6b19cd79408e5952ed5e44fa54fa015584bf63bb6a588"
    private val newCert = "a153beedf1a96e52e5a56fc25580fc2c514dd02a5eaf65465e344a9474cd3d0b"
    private val multiOldCert = "334e5846363808272637160604d2444a6b72781c8705ddfb226c91260593d20e"
    private val multiMidCert = "e58867a0ab2f1c036db14a8900b5cf4a62b415dd264760e651f464118764686e"
    private val multiNewCert = "40d521c93440ded6d480d9215a210fb069282e53520f9544f5a196add03c35d8"
    private val attrId = intArrayOf(0x8c, 0x6f, 0xa0, 0x3b) // 1000370060 little-endian

    private fun rotationMinValueOffset(apk: ByteArray, rotationMin: Int = 33): Int {
        val id = intArrayOf(0x02, 0x8b, 0x9f, 0x55) // 0x559f8b02 little-endian
        for (i in 0..apk.size - 8) {
            if (id.indices.all { apk[i + it] == id[it].toByte() } &&
                (apk[i + 4].toInt() and 0xff) == (rotationMin and 0xff) &&
                apk[i + 5].toInt() == 0 && apk[i + 6].toInt() == 0 && apk[i + 7].toInt() == 0) {
                return i + 4
            }
        }
        error("rotation-min-sdk-version attribute not found in fixture")
    }

    private fun fixture(name: String): ByteArray =
        javaClass.classLoader?.getResourceAsStream("signing/$name")?.use { it.readBytes() }
            ?: error("Missing signing fixture $name")

    private fun projectWith(name: String, bytes: ByteArray): Pair<File, File> {
        val root = Files.createTempDirectory("lineage-test").toFile().canonicalFile
        val apk = File(root, name).apply { writeBytes(bytes) }
        return root to apk
    }

    private fun withLeafChildAlgorithm(value: ByteArray): ByteArray {
        val out = value.copyOf()
        var position = 4 // lineage version
        var lastNodeStart = -1
        var lastSignedLength = 0
        while (position < out.size) {
            val nodeLength = (out[position].toInt() and 0xff) or
                ((out[position + 1].toInt() and 0xff) shl 8) or
                ((out[position + 2].toInt() and 0xff) shl 16) or
                ((out[position + 3].toInt() and 0xff) shl 24)
            position += 4
            lastNodeStart = position
            lastSignedLength = (out[position].toInt() and 0xff) or
                ((out[position + 1].toInt() and 0xff) shl 8) or
                ((out[position + 2].toInt() and 0xff) shl 16) or
                ((out[position + 3].toInt() and 0xff) shl 24)
            position += nodeLength
        }
        check(lastNodeStart >= 0 && position == out.size)
        val childAlgorithmOffset = lastNodeStart + 4 + lastSignedLength + 4
        out[childAlgorithmOffset] = 0x03 // 0x103 RSA-PKCS1-SHA256 little-endian
        out[childAlgorithmOffset + 1] = 0x01
        out[childAlgorithmOffset + 2] = 0
        out[childAlgorithmOffset + 3] = 0
        return out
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
            assertTrue(report.contains("APK Signature Scheme block carrying lineage: v3.1"))
            assertTrue(report.contains("v2 block signer · legacy v2 signer"))
            assertTrue(report.contains("v3 block signer · SDK 24–32"))
            assertTrue(report.contains("v3.1 block signer · SDK 33–2147483647 · $newCert · matches Android-reported signer"))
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
        val badLeafAlgorithm = withLeafChildAlgorithm(value)
        val leafError = runCatching { ApkSigningLineage.verifyLineageForTest(badLeafAlgorithm) }.exceptionOrNull()
        assertTrue(leafError?.message?.contains("newest lineage node must not specify a child signing algorithm") == true)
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

    @Test fun verifiesSdkTargetedMultiSignerRotationAcrossV2V3AndV31Blocks() {
        val bytes = fixture("multi-signer-v31.apk")
        val (root, apk) = projectWith("multi-signer-v31.apk", bytes)
        try {
            val newest = ApkSigningLineage.verify(root, apk, setOf(multiNewCert))
            assertEquals(ApkSigningLineage.Status.VERIFIED, newest.status)
            assertEquals("v3.1", newest.block)
            val chain = newest.chain ?: error("Expected verified chain")
            assertEquals(3, chain.nodes.size)
            assertEquals(listOf("CN=ClydeVibe old", "CN=ClydeVibe mid", "CN=ClydeVibe new"),
                chain.nodes.map { it.subject })
            assertEquals(listOf(multiOldCert, multiMidCert, multiNewCert), chain.nodes.map { it.sha256 })
            assertEquals(multiNewCert, chain.currentSignerSha256)
            assertEquals(listOf("v2", "v3", "v3.1"), newest.bindings.map { it.block })
            val v2 = newest.bindings.first { it.block == "v2" }
            assertEquals(multiOldCert, v2.sha256)
            assertNull(v2.minSdk)
            val v3 = newest.bindings.first { it.block == "v3" }
            assertEquals(multiMidCert, v3.sha256)
            assertEquals(24, v3.minSdk)
            assertEquals(32, v3.maxSdk)
            val v31 = newest.bindings.first { it.block == "v3.1" }
            assertEquals(multiNewCert, v31.sha256)
            assertEquals(33, v31.minSdk)
            assertTrue(v31.matchesExpected)
            assertFalse(v3.matchesExpected)
            assertTrue(newest.detail.contains("Older SDK-targeted bindings in the same lineage"))
            val report = ApkSigningLineage.format(newest)
            assertTrue(report.contains("v2 block signer · legacy v2 signer"))
            assertTrue(report.contains("v3 block signer · SDK 24–32 · $multiMidCert"))
            assertTrue(report.contains("v3.1 block signer · SDK 33–2147483647 · $multiNewCert"))

            val legacyV3 = ApkSigningLineage.verify(root, apk, setOf(multiMidCert))
            assertEquals(ApkSigningLineage.Status.VERIFIED, legacyV3.status)
            assertTrue(legacyV3.detail.contains("match the v3 block signer"))
            assertTrue(legacyV3.bindings.first { it.block == "v3" }.matchesExpected)
            assertFalse(legacyV3.bindings.first { it.block == "v3.1" }.matchesExpected)

            val legacyV2 = ApkSigningLineage.verify(root, apk, setOf(multiOldCert))
            assertEquals(ApkSigningLineage.Status.VERIFIED, legacyV2.status)
            assertTrue(legacyV2.detail.contains("match the v2 block signer"))
            assertTrue(legacyV2.detail.contains("does not verify the APK content signature"))

            val wrong = ApkSigningLineage.verify(root, apk, setOf("c".repeat(64)))
            assertEquals(ApkSigningLineage.Status.SIGNER_MISMATCH, wrong.status)
            assertEquals(3, wrong.bindings.size)
            assertTrue(wrong.bindings.none { it.matchesExpected })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun verifiesLegacyV2AndV3SignerBindingsForTwoKeyRotation() {
        val bytes = fixture("rotation-v3.apk")
        val (root, apk) = projectWith("rotation-v3.apk", bytes)
        try {
            val legacy = ApkSigningLineage.verify(root, apk, setOf(oldCert))
            assertEquals(ApkSigningLineage.Status.VERIFIED, legacy.status)
            assertEquals("v3.1", legacy.block)
            assertTrue(legacy.detail.contains("match the v2 and v3 block signer"))
            assertTrue(legacy.bindings.first { it.block == "v3" }.matchesExpected)
            assertTrue(legacy.bindings.first { it.block == "v2" }.matchesExpected)
            assertFalse(legacy.bindings.first { it.block == "v3.1" }.matchesExpected)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun rejectsMismatchedRotationMinSdkAttributeWithoutOverlap() {
        val original = fixture("multi-signer-v31.apk")
        val offset = rotationMinValueOffset(original, 33)
        val mutated = original.copyOf()
        mutated[offset] = 34
        val (root, apk) = projectWith("rotation-min-mismatch.apk", mutated)
        try {
            val result = ApkSigningLineage.verify(root, apk, setOf(multiNewCert))
            assertEquals(ApkSigningLineage.Status.INVALID, result.status)
            assertTrue(result.detail.contains("rotation-min-sdk-version 34 does not match the v3.1 signer minSdk 33"))
            assertEquals(3, result.chain?.nodes?.size)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun reportsSignerMismatchAndChangedOrUnavailableEvidenceWithoutApproval() {
        val bytes = fixture("rotation-v3.apk")
        val (root, apk) = projectWith("rotation-v3.apk", bytes)
        try {
            val wrongSigner = ApkSigningLineage.verify(root, apk, setOf("b".repeat(64)))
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
