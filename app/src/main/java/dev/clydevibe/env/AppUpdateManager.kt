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

    fun check(
        context: Context,
        currentVersion: String,
        channel: ReleaseChannel.Channel = ReleaseChannel.Channel.AUTO,
        onResult: (String?, Exception?) -> Unit,
    ) {
        Thread({
            try {
                val base = "https://api.github.com/repos/CKissinger1988/ClydeVibe"
                val releases = JSONArray(Downloader.fetchText("$base/releases?per_page=50"))
                val installed = context.packageManager.getPackageInfo(context.packageName, 0)
                val installedCode = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(installed)
                val candidates = (0 until releases.length()).mapNotNull { i ->
                    val release = releases.optJSONObject(i) ?: return@mapNotNull null
                    if (release.optBoolean("draft")) return@mapNotNull null
                    val tag = release.optString("tag_name")
                    val assets = release.optJSONArray("assets") ?: JSONArray()
                    val apks = (0 until assets.length()).mapNotNull assetLoop@{ index ->
                        val asset = assets.optJSONObject(index) ?: return@assetLoop null
                        val url = asset.optString("browser_download_url")
                        url.takeIf { asset.optString("name").endsWith(".apk", true) &&
                            it.startsWith("https://github.com/CKissinger1988/ClydeVibe/releases/download/$tag/") &&
                            ReleaseChannel.versionForDownloadUrl(it) != null }
                    }
                    if (apks.size != 1) return@mapNotNull null
                    ReleaseChannel.Candidate(tag, release.optBoolean("prerelease"), apks.single())
                }
                val selected = ReleaseChannel.select(currentVersion, installedCode, candidates, channel)
                onResult(selected?.let { "${it.version}|${it.url}" }, null)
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
            var downloaded: File? = null
            var handedOff = false
            try {
                if (ReleaseChannel.versionForDownloadUrl(apkUrl) == null) throw IOException("Invalid ClydeVibe release asset.")
                // A second concurrent update must not replace the already-validated
                // file handed to Android's package installer.
                val apk = File.createTempFile("ClydeVibe-update-", ".apk", context.cacheDir)
                downloaded = apk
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
                validateUpdateApk(context, apk, apkUrl)
                onProgress("Opening Android package installer…", 1f)
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
                val intent = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(intent)
                handedOff = true
                onFinished(null)
            } catch (e: Exception) {
                onFinished(e)
            } finally {
                if (!handedOff) downloaded?.let { file ->
                    file.delete()
                    File(file.parentFile, file.name + ".part").delete()
                }
                // Keep handed-off APKs while the package installer may still read them.
                // Android may reclaim the cache; otherwise age out old update files.
                val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
                context.cacheDir.listFiles()?.filter { it.name.startsWith("ClydeVibe-update-") &&
                    (it.name.endsWith(".apk") || it.name.endsWith(".apk.part")) &&
                    it.lastModified() in 1L until cutoff }?.forEach { it.delete() }
            }
        }, "clydevibe-app-update-download").start()
    }

    @Suppress("DEPRECATION")
    private fun validateUpdateApk(context: Context, apk: File, apkUrl: String) {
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
        val candidateCode = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(candidate)
        if (!ReleaseChannel.matchesDownload(apkUrl, candidate.versionName, candidateCode)) {
            throw IOException("Downloaded APK version does not match the selected GitHub release.")
        }
        if (candidateCode <=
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
