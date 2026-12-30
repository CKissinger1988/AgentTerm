package dev.clydevibe.ui

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class ApkReleaseLabTest {
    @Test fun fingerprintsBoundedProjectFilesWithoutFollowingSymlinks() {
        val root = Files.createTempDirectory("release-lab").toFile().canonicalFile
        val outside = Files.createTempFile("outside-apk", ".apk").toFile().canonicalFile
        try {
            val apk = File(root, "build.apk").apply { writeText("abc") }
            val result = ApkReleaseLab.fingerprint(root, apk)
            assertEquals(3L, result.size)
            assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", result.sha256)
            assertEquals(result.sha256, ApkReleaseLab.certificateSha256("abc".toByteArray()))
            assertTrue(runCatching { ApkReleaseLab.fingerprint(root, apk, maxBytes = 2) }.isFailure)
            assertTrue(runCatching { ApkReleaseLab.safeApk(root, outside) }.isFailure)
            val link = File(root, "alias.apk")
            if (runCatching { Files.createSymbolicLink(link.toPath(), apk.toPath()) }.isSuccess) {
                assertTrue(runCatching { ApkReleaseLab.safeApk(root, link) }.isFailure)
                link.delete()
            }
        } finally {
            root.deleteRecursively()
            outside.delete()
        }
    }

    private fun metadata(
        digest: String = "hash-a",
        packageName: String? = "dev.example",
        version: Long? = 1L,
        certs: List<String> = listOf("cert-a"),
    ) = ApkReleaseLab.Metadata("build.apk", ApkReleaseLab.Fingerprint(100, 1, digest),
        packageName, "1.0", version, 26, 35, certs)

    @Test fun distinguishesMatchingDifferentAndUnknownArtifactFields() {
        val a = metadata()
        val same = ApkReleaseLab.compare(a, metadata())
        assertEquals(ApkReleaseLab.Match.SAME, same.bytes)
        assertEquals(ApkReleaseLab.Match.SAME, same.packageId)
        assertEquals(ApkReleaseLab.Match.SAME, same.version)
        assertEquals(ApkReleaseLab.Match.SAME, same.signer)
        val b = ApkReleaseLab.compare(a, metadata(digest = "hash-b", version = 2, certs = listOf("cert-b")))
        assertEquals(ApkReleaseLab.Match.DIFFERENT, b.bytes)
        assertEquals(ApkReleaseLab.Match.DIFFERENT, b.version)
        assertEquals(ApkReleaseLab.Match.DIFFERENT, b.signer)
        val other = ApkReleaseLab.compare(a, metadata(packageName = "dev.other"))
        assertEquals(ApkReleaseLab.Match.DIFFERENT, other.packageId)
        assertEquals(ApkReleaseLab.Match.UNAVAILABLE, other.version)
        val unknown = ApkReleaseLab.compare(a, metadata(packageName = null, version = null, certs = emptyList()))
        assertEquals(ApkReleaseLab.Match.UNAVAILABLE, unknown.packageId)
        assertEquals(ApkReleaseLab.Match.UNAVAILABLE, unknown.version)
        assertEquals(ApkReleaseLab.Match.UNAVAILABLE, unknown.signer)
    }

    @Test fun comparesSigningLineageFingerprintsWithoutTrustingUnknownCerts() {
        val a = "a".repeat(64)
        val b = "b".repeat(64)
        val same = ApkReleaseLab.signingLineage(listOf(a), listOf(a, a))
        assertEquals(ApkReleaseLab.Match.SAME, same.match)
        assertEquals(setOf(a), same.reviewedCertificates)
        assertEquals(setOf(a), same.referenceCertificates)
        assertTrue(same.explanation.contains("Fingerprint comparison only"))

        val different = ApkReleaseLab.signingLineage(listOf(a), listOf(b))
        assertEquals(ApkReleaseLab.Match.DIFFERENT, different.match)
        assertTrue(different.explanation.contains("Do not treat this APK as same-signer"))
        assertEquals(ApkReleaseLab.Match.UNAVAILABLE, ApkReleaseLab.signingLineage(listOf(a, "malformed"), listOf(a)).match)

        assertEquals(ApkReleaseLab.Match.UNAVAILABLE,
            ApkReleaseLab.signingLineage(listOf("not-a-fingerprint"), listOf(a)).match)
        assertEquals(ApkReleaseLab.Match.UNAVAILABLE,
            ApkReleaseLab.signingLineage(listOf(a), emptyList()).match)
    }
}
