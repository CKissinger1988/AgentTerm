package dev.clydevibe.env

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONArray
import java.io.File
import java.io.IOException

object AppUpdateManager {
    data class Update(val version: String, val apk: File)

    fun check(context: Context, currentVersion: String, onResult: (String?, Exception?) -> Unit) {
        Thread({
            try {
                val base = "https://api.github.com/repos/CKissinger1988/ClydeVibe"
                val testReleases = JSONArray(Downloader.fetchText("$base/releases?per_page=20"))
                var selected: org.json.JSONObject? = null
                for (i in 0 until testReleases.length()) {
                    val release = testReleases.optJSONObject(i) ?: continue
                    val releaseTag = release.optString("tag_name").removePrefix("v").trim()
                    if (release.optBoolean("prerelease") && releaseTag.startsWith("test-v")) {
                        selected = release
                        break
                    }
                }

                var candidate = selected
                var tag = candidate?.optString("tag_name")?.removePrefix("test-v")?.trim().orEmpty()
                if (tag.isEmpty() || VersionComparator.compare(tag, currentVersion) <= 0) {
                    candidate = org.json.JSONObject(Downloader.fetchText("$base/releases/latest"))
                    tag = candidate.optString("tag_name").removePrefix("v").trim()
                }
                if (tag.isEmpty() || VersionComparator.compare(tag, currentVersion) <= 0) {
                    onResult(null, null)
                    return@Thread
                }

                val assets = candidate?.optJSONArray("assets") ?: JSONArray()
                var apkUrl: String? = null
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    if (asset.optString("name").endsWith(".apk")) {
                        apkUrl = asset.optString("browser_download_url")
                        break
                    }
                }
                onResult(tag + (if (apkUrl == null) "|no-apk" else "|$apkUrl"), null)
            } catch (e: Exception) {
                onResult(null, e)
            }
        }, "clydevibe-app-update-check").start()
    }

    fun downloadAndInstall(
        context: Context,
        apkUrl: String,
        onProgress: (String, Float) -> Unit,
        onFinished: (Exception?) -> Unit,
    ) {
        Thread({
            try {
                val apk = File(context.cacheDir, "ClydeVibe-update.apk")
                apk.delete()
                onProgress("Connecting to update server…", -1f)
                Downloader.download(apkUrl, apk) { done, total ->
                    val fraction = if (total > 0) done.toFloat() / total else -1f
                    val detail = if (total > 0) {
                        "Downloading update (%.1f / %.1f MB)".format(done / 1_048_576f, total / 1_048_576f)
                    } else {
                        "Downloading update (%.1f MB)".format(done / 1_048_576f)
                    }
                    onProgress(detail, fraction)
                }
                onProgress("Verifying downloaded APK and signing certificate…", -1f)
                validateUpdateApk(context, apk)
                onProgress("Opening Android package installer…", 1f)
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
                val intent = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(intent)
                onFinished(null)
            } catch (e: Exception) {
                onFinished(e)
            }
        }, "clydevibe-app-update-download").start()
    }

    @Suppress("DEPRECATION")
    private fun validateUpdateApk(context: Context, apk: File) {
        val packageManager = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val installed = packageManager.getPackageInfo(context.packageName, flags)
        val candidate = packageManager.getPackageArchiveInfo(apk.absolutePath, flags)
            ?: throw IOException("Downloaded file is not a valid Android APK.")
        if (candidate.packageName != context.packageName) {
            throw IOException("Downloaded APK is for a different app.")
        }
        if (androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(candidate) <=
            androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(installed)
        ) {
            throw IOException("Downloaded APK is not newer than the installed ClydeVibe version.")
        }
        val installedSigners = signingCertificates(installed)
        val candidateSigners = signingCertificates(candidate)
        val sameSigner = installedSigners.isNotEmpty() && installedSigners.size == candidateSigners.size &&
            installedSigners.all { installedSigner ->
                candidateSigners.any { candidateSigner -> installedSigner.contentEquals(candidateSigner) }
            }
        if (!sameSigner) {
            throw SecurityException("Downloaded APK uses a different signing key. Android cannot update this installation.")
        }
    }

    @Suppress("DEPRECATION")
    private fun signingCertificates(info: PackageInfo): List<ByteArray> {
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.apkContentsSigners
        } else {
            info.signatures
        }
        return signatures?.map { it.toByteArray() } ?: emptyList()
    }

    fun installPermissionIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT >= 26 &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            return Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                .setData(Uri.parse("package:${context.packageName}"))
        }
        return null
    }
}
