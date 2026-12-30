package dev.clydevibe.ui

import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

/** Read-only artifact metadata. Reported certs are not a complete APK signature verification. */
internal object ApkReleaseLab {
    const val MAX_INSPECT_BYTES = 512L * 1024L * 1024L

    data class Fingerprint(val size: Long, val modifiedAt: Long, val sha256: String)
    data class Metadata(
        val relativePath: String,
        val fingerprint: Fingerprint,
        val packageName: String?,
        val versionName: String?,
        val versionCode: Long?,
        val minSdk: Int?,
        val targetSdk: Int?,
        val signingCertificates: List<String>,
    )

    enum class Match { SAME, DIFFERENT, UNAVAILABLE }
    data class Comparison(val bytes: Match, val packageId: Match, val version: Match, val signer: Match)
    data class SigningLineage(
        val match: Match,
        val reviewedCertificates: Set<String>,
        val referenceCertificates: Set<String>,
        val explanation: String,
    )

    /** Files must be regular APKs inside the selected project, never symlink aliases. */
    fun safeApk(root: File, file: File): File {
        val boundary = root.canonicalFile
        val canonical = file.canonicalFile
        require(canonical == file.absoluteFile && canonical.path.startsWith(boundary.path + File.separator) &&
            canonical.isFile && canonical.extension.equals("apk", true)) { "APK must be a regular file inside this project." }
        return canonical
    }

    internal fun fingerprint(root: File, file: File, maxBytes: Long = MAX_INSPECT_BYTES): Fingerprint {
        val apk = safeApk(root, file)
        val size = apk.length()
        val modified = apk.lastModified()
        require(size in 1L..maxBytes) { "APK is empty or exceeds the inspection size limit." }
        val digest = MessageDigest.getInstance("SHA-256")
        var read = 0L
        apk.inputStream().use { stream ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                check(!Thread.currentThread().isInterrupted) { "Inspection cancelled." }
                val count = stream.read(buffer)
                if (count < 0) break
                read += count
                require(read <= maxBytes) { "APK grew beyond the inspection limit." }
                digest.update(buffer, 0, count)
            }
        }
        require(read == size && apk.length() == size && apk.lastModified() == modified) {
            "APK changed during inspection. Refresh and try again."
        }
        return Fingerprint(size, modified, hex(digest.digest()))
    }

    @Suppress("DEPRECATION")
    fun inspect(root: File, file: File, packageManager: PackageManager): Metadata {
        val apk = safeApk(root, file)
        val fingerprint = fingerprint(root, apk)
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val signedInfo = runCatching { packageManager.getPackageArchiveInfo(apk.path, flags) }.getOrNull()
        val info = signedInfo ?: runCatching { packageManager.getPackageArchiveInfo(apk.path, 0) }.getOrNull()
        val signers = runCatching {
            val signatures = if (Build.VERSION.SDK_INT >= 28) signedInfo?.signingInfo?.apkContentsSigners else signedInfo?.signatures
            signatures.orEmpty().map { certificateSha256(it.toByteArray()) }.distinct().sorted()
        }.getOrDefault(emptyList())
        require(apk.length() == fingerprint.size && apk.lastModified() == fingerprint.modifiedAt) {
            "APK changed during package inspection. Refresh and try again."
        }
        return Metadata(
            apk.relativeTo(root.canonicalFile).path,
            fingerprint,
            info?.packageName,
            info?.versionName,
            info?.let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong() },
            info?.applicationInfo?.minSdkVersion,
            info?.applicationInfo?.targetSdkVersion,
            signers,
        )
    }

    /** SHA-256 fingerprints of the currently installed ClydeVibe signer certificates. */
    @Suppress("DEPRECATION")
    fun installedCertificates(packageManager: PackageManager, packageName: String): List<String> {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        return runCatching {
            val info = packageManager.getPackageInfo(packageName, flags) ?: return emptyList()
            val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
            signatures.orEmpty().map { certificateSha256(it.toByteArray()) }.distinct().sorted()
        }.getOrDefault(emptyList())
    }

    internal fun certificateSha256(bytes: ByteArray): String =
        hex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun match(a: Any?, b: Any?): Match = when {
        a == null || b == null -> Match.UNAVAILABLE
        a == b -> Match.SAME
        else -> Match.DIFFERENT
    }

    /**
     * Compares reviewed APK signer certificate SHA-256 fingerprints with a reference set
     * (the installed app or a previously inspected APK). This is fingerprint lineage
     * evidence, not apksigner verification, signing-key trust or update approval.
     */
    fun signingLineage(reviewed: List<String>, reference: List<String>): SigningLineage {
        val left = reviewed.takeIf { it.all(sha::matches) }.orEmpty().toSet()
        val right = reference.takeIf { it.all(sha::matches) }.orEmpty().toSet()
        val match = when {
            left.isEmpty() || right.isEmpty() -> Match.UNAVAILABLE
            left == right -> Match.SAME
            else -> Match.DIFFERENT
        }
        val explanation = when (match) {
            Match.SAME -> "Reviewed APK signer certificates match the reference fingerprints. Fingerprint comparison only; it does not establish signing-key lineage beyond the observed certificates, apksigner validity, or update compatibility."
            Match.DIFFERENT -> "Reviewed APK signer certificates differ from the reference fingerprints. Do not treat this APK as same-signer; fingerprint comparison alone does not establish update compatibility."
            Match.UNAVAILABLE -> "Signer certificate fingerprints are unavailable for the reviewed APK or the reference. Signing lineage could not be compared."
        }
        return SigningLineage(match, left, right, explanation)
    }

    private val sha = Regex("[0-9a-f]{64}")

    fun compare(a: Metadata, b: Metadata): Comparison {
        val packageMatch = match(a.packageName, b.packageName)
        val versionMatch = if (packageMatch == Match.SAME) {
            match(a.versionCode, b.versionCode)
        } else Match.UNAVAILABLE
        return Comparison(
            match(a.fingerprint.sha256, b.fingerprint.sha256),
            packageMatch,
            versionMatch,
            match(a.signingCertificates.toSet().takeIf { it.isNotEmpty() }, b.signingCertificates.toSet().takeIf { it.isNotEmpty() }),
        )
    }
}
