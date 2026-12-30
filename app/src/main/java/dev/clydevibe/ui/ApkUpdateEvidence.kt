package dev.clydevibe.ui

/**
 * Combines reviewed APK content-signature verification with proof-of-rotation lineage evidence.
 * It reports evidence only; it does not install the APK, prove signer trust or establish update acceptance.
 */
internal object ApkUpdateEvidence {
    enum class Status(val label: String) {
        VERIFIED_ROTATED("Signature verified; rotation lineage verified"),
        VERIFIED_NO_LINEAGE("Signature verified; no rotation lineage recorded"),
        VERIFIED_LINEAGE_UNAVAILABLE("Signature verified; lineage unavailable"),
        LINEAGE_ONLY("Lineage verified; signature not verified"),
        SIGNER_MISMATCH("Reviewed signer does not match verified lineage"),
        INVALID_LINEAGE("Invalid, changed or tampered lineage evidence"),
        NOT_VERIFIED("Signature and lineage not verified"),
    }

    data class Assessment(
        val status: Status,
        val reviewedSha256: String,
        val apksignerPassed: Boolean,
        val summary: String,
        val guidance: String,
    )

    fun assess(
        reviewedSha256: String,
        apksignerPassed: Boolean,
        lineage: ApkSigningLineage.Result,
    ): Assessment {
        val digestMatches = lineage.apkSha256 == null || lineage.apkSha256 == reviewedSha256
        val status = when {
            !digestMatches -> Status.INVALID_LINEAGE
            lineage.status == ApkSigningLineage.Status.INVALID -> Status.INVALID_LINEAGE
            lineage.status == ApkSigningLineage.Status.SIGNER_MISMATCH -> Status.SIGNER_MISMATCH
            lineage.status == ApkSigningLineage.Status.VERIFIED ->
                if (apksignerPassed) Status.VERIFIED_ROTATED else Status.LINEAGE_ONLY
            lineage.status == ApkSigningLineage.Status.NO_PROOF_OF_ROTATION ->
                if (apksignerPassed) Status.VERIFIED_NO_LINEAGE else Status.NOT_VERIFIED
            else -> if (apksignerPassed) Status.VERIFIED_LINEAGE_UNAVAILABLE else Status.NOT_VERIFIED
        }
        val summary = when (status) {
            Status.VERIFIED_ROTATED ->
                "apksigner verified the APK content signature, and proof-of-rotation lineage verification bound the reviewed signer to the verified certificate history."
            Status.VERIFIED_NO_LINEAGE ->
                "apksigner verified the APK content signature. No proof-of-rotation lineage was recorded, so no signing-key rotation is established."
            Status.VERIFIED_LINEAGE_UNAVAILABLE ->
                "apksigner verified the APK content signature, but proof-of-rotation lineage evidence is unavailable or could not be checked."
            Status.LINEAGE_ONLY ->
                "Proof-of-rotation lineage verified, but apksigner did not verify the APK content signature."
            Status.SIGNER_MISMATCH ->
                "Proof-of-rotation lineage is cryptographically valid, but Android-reported signer fingerprints do not match a verified v2/v3/v3.1 block signer."
            Status.INVALID_LINEAGE ->
                if (!digestMatches) "The lineage result SHA-256 differs from the reviewed APK SHA-256."
                else "Proof-of-rotation lineage evidence is invalid, tampered or malformed."
            Status.NOT_VERIFIED ->
                "apksigner did not verify the APK content signature, and no verified rotation lineage supports the APK."
        }
        val guidance = when (status) {
            Status.VERIFIED_ROTATED ->
                "Both checks passed for the exact reviewed SHA-256. This does not establish that Android will accept an update: package ID, version code, installed signer or history, downgrade rules and device policy also matter."
            Status.VERIFIED_NO_LINEAGE ->
                "Treat this as a same-signer candidate only if the reference installed app has the same signer. Key rotation is not established."
            Status.VERIFIED_LINEAGE_UNAVAILABLE ->
                "Do not claim a signing-key history or update compatibility from this result."
            Status.LINEAGE_ONLY ->
                "Do not install or treat this APK as signature-verified. Investigate the apksigner failure first."
            Status.SIGNER_MISMATCH ->
                "Do not treat this APK as update-compatible with the reported signer."
            Status.INVALID_LINEAGE ->
                "Do not trust the rotation claim. Re-inspect the APK and verify the reviewed SHA-256."
            Status.NOT_VERIFIED ->
                "Do not install, publish or treat this APK as signed."
        }
        return Assessment(status, reviewedSha256, apksignerPassed, summary, guidance)
    }

    fun format(
        assessment: Assessment,
        lineage: ApkSigningLineage.Result,
        apksignerExitCode: Int?,
        apksignerError: String?,
        apksignerOutput: String,
    ): String = buildString {
        appendLine("APK update evidence")
        appendLine("Status: ${assessment.status.label}")
        appendLine("Reviewed SHA-256: ${assessment.reviewedSha256}")
        appendLine()
        appendLine("Signature check (apksigner): ${if (assessment.apksignerPassed) "passed" else "not verified"} (exit ${apksignerExitCode ?: "unknown"})")
        apksignerError?.takeIf { it.isNotBlank() }?.let {
            appendLine("Error: ${DebugAssist.redact(it).take(2_000)}")
        }
        val output = DebugAssist.redact(apksignerOutput.trim()).takeLast(12_000)
        if (output.isNotEmpty()) appendLine(output)
        appendLine()
        appendLine(ApkSigningLineage.format(lineage))
        appendLine()
        appendLine("Combined assessment: ${assessment.summary}")
        appendLine("Next step: ${assessment.guidance}")
        appendLine("Scope: this combined report binds both checks to the reviewed SHA-256. It does not install the APK, establish signer trust, guarantee update acceptance, or authorize publication.")
    }
}
