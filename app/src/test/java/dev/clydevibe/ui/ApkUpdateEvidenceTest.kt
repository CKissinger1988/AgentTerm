package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class ApkUpdateEvidenceTest {
    private val sha = "a".repeat(64)
    private val leaf = "b".repeat(64)
    private val old = "c".repeat(64)

    private fun lineage(
        status: ApkSigningLineage.Status,
        digest: String? = sha,
    ): ApkSigningLineage.Result {
        val chain = if (status == ApkSigningLineage.Status.VERIFIED) {
            ApkSigningLineage.Chain(leaf, listOf(
                ApkSigningLineage.Node(0, "CN=ClydeVibe old", old, null, false),
                ApkSigningLineage.Node(1, "CN=ClydeVibe new", leaf, "RSA-PKCS1-SHA256", true),
            ))
        } else null
        return ApkSigningLineage.Result(
            status,
            digest,
            if (status == ApkSigningLineage.Status.VERIFIED) "v3.1" else null,
            chain,
            "Lineage detail for $status.",
            emptyList(),
        )
    }

    @Test fun combinesPassingSignatureAndVerifiedRotationLineageWithoutApproval() {
        val assessment = ApkUpdateEvidence.assess(sha, true, lineage(ApkSigningLineage.Status.VERIFIED))
        assertEquals(ApkUpdateEvidence.Status.VERIFIED_ROTATED, assessment.status)
        assertTrue(assessment.apksignerPassed)
        assertTrue(assessment.summary.contains("apksigner verified"))
        assertTrue(assessment.summary.contains("proof-of-rotation lineage verification bound"))
        assertTrue(assessment.guidance.contains("does not establish that Android will accept an update"))

        val report = ApkUpdateEvidence.format(
            assessment,
            lineage(ApkSigningLineage.Status.VERIFIED),
            apksignerExitCode = 0,
            apksignerError = null,
            apksignerOutput = "Verifies\nVerified using v2 scheme: true",
        )
        assertTrue(report.contains("Status: Signature verified; rotation lineage verified"))
        assertTrue(report.contains("Signature check (apksigner): passed (exit 0)"))
        assertTrue(report.contains("Proof-of-rotation verification: Verified"))
        assertTrue(report.contains("Combined assessment:"))
        assertTrue(report.contains("Next step:"))
        assertTrue(report.contains("does not install the APK, establish signer trust, guarantee update acceptance"))
    }

    @Test fun reportsPassingSignatureWithoutRotationAsSameSignerCandidateOnly() {
        val assessment = ApkUpdateEvidence.assess(sha, true,
            lineage(ApkSigningLineage.Status.NO_PROOF_OF_ROTATION))
        assertEquals(ApkUpdateEvidence.Status.VERIFIED_NO_LINEAGE, assessment.status)
        assertTrue(assessment.summary.contains("No proof-of-rotation lineage"))
        assertTrue(assessment.guidance.contains("same-signer candidate"))
        assertTrue(assessment.guidance.contains("Key rotation is not established"))
    }

    @Test fun doesNotAcceptLineageWhenSignatureVerificationFails() {
        val assessment = ApkUpdateEvidence.assess(sha, false, lineage(ApkSigningLineage.Status.VERIFIED))
        assertEquals(ApkUpdateEvidence.Status.LINEAGE_ONLY, assessment.status)
        assertTrue(assessment.summary.contains("apksigner did not verify"))
        assertTrue(assessment.guidance.contains("Do not install or treat this APK as signature-verified"))
        val report = ApkUpdateEvidence.format(assessment, lineage(ApkSigningLineage.Status.VERIFIED),
            apksignerExitCode = 1, apksignerError = "apksigner failed", apksignerOutput = "")
        assertTrue(report.contains("Signature check (apksigner): not verified (exit 1)"))
        assertTrue(report.contains("Error: apksigner failed"))
    }

    @Test fun keepsSignerMismatchAndUnavailableEvidenceSeparate() {
        val mismatch = ApkUpdateEvidence.assess(sha, true, lineage(ApkSigningLineage.Status.SIGNER_MISMATCH))
        assertEquals(ApkUpdateEvidence.Status.SIGNER_MISMATCH, mismatch.status)
        assertTrue(mismatch.guidance.contains("Do not treat this APK as update-compatible"))

        val unavailable = ApkUpdateEvidence.assess(sha, true, lineage(ApkSigningLineage.Status.UNAVAILABLE))
        assertEquals(ApkUpdateEvidence.Status.VERIFIED_LINEAGE_UNAVAILABLE, unavailable.status)
        assertTrue(unavailable.guidance.contains("Do not claim a signing-key history"))

        val failedWithoutProof = ApkUpdateEvidence.assess(sha, false,
            lineage(ApkSigningLineage.Status.NO_PROOF_OF_ROTATION, digest = null))
        assertEquals(ApkUpdateEvidence.Status.NOT_VERIFIED, failedWithoutProof.status)
        assertTrue(failedWithoutProof.guidance.contains("Do not install, publish"))
    }

    @Test fun rejectsInvalidTamperedAndDigestChangedLineageEvidence() {
        val invalid = ApkUpdateEvidence.assess(sha, true, lineage(ApkSigningLineage.Status.INVALID))
        assertEquals(ApkUpdateEvidence.Status.INVALID_LINEAGE, invalid.status)
        assertTrue(invalid.summary.contains("invalid, tampered or malformed"))

        val changed = ApkUpdateEvidence.assess(sha, true, lineage(ApkSigningLineage.Status.VERIFIED, digest = "e".repeat(64)))
        assertEquals(ApkUpdateEvidence.Status.INVALID_LINEAGE, changed.status)
        assertTrue(changed.summary.contains("differs from the reviewed APK SHA-256"))
        assertTrue(changed.guidance.contains("Re-inspect the APK"))
    }

    @Test fun boundsAndRedactsApksignerOutputInReport() {
        val assessment = ApkUpdateEvidence.assess(sha, true, lineage(ApkSigningLineage.Status.VERIFIED))
        val output = "x".repeat(20_000) + "\napksigner output tail"
        val report = ApkUpdateEvidence.format(assessment, lineage(ApkSigningLineage.Status.VERIFIED),
            0, null, output)
        assertTrue(report.contains("apksigner output tail"))
        assertTrue(report.length < 16_000)
    }
}
