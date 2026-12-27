package dev.agentterm.env

import android.content.Context
import android.content.Intent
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
                val api = "https://api.github.com/repos/CKissinger1988/AgentTerm/releases/latest"
                val json = org.json.JSONObject(Downloader.fetchText(api))
                val tag = json.optString("tag_name").removePrefix("v").trim()
                if (tag.isEmpty() || compareVersions(tag, currentVersion) <= 0) {
                    onResult(null, null)
                    return@Thread
                }
                val assets = json.optJSONArray("assets") ?: JSONArray()
                var apkUrl: String? = null
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val name = asset.optString("name")
                    if (name.endsWith(".apk")) {
                        apkUrl = asset.optString("browser_download_url")
                        break
                    }
                }
                onResult(tag + (if (apkUrl == null) "|no-apk" else "|$apkUrl"), null)
            } catch (e: Exception) {
                onResult(null, e)
            }
        }, "agentterm-app-update-check").start()
    }

    fun downloadAndInstall(context: Context, apkUrl: String, onProgress: (Float) -> Unit) {
        Thread({
            try {
                val apk = File(context.cacheDir, "AgentTerm-update.apk")
                apk.delete()
                Downloader.download(apkUrl, apk) { done, total ->
                    onProgress(if (total > 0) done.toFloat() / total else -1f)
                }
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
                val intent = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(intent)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }, "agentterm-app-update-download").start()
    }

    fun openInstallPermission(context: Context) {
        if (Build.VERSION.SDK_INT >= 26 &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                    .setData(Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    private fun compareVersions(a: String, b: String): Int {
        fun parts(v: String) = v.split('.', '-', '+').map { it.filter(Char::isDigit).takeIf(String::isNotEmpty)?.toIntOrNull() ?: 0 }
        val aa = parts(a); val bb = parts(b)
        val n = maxOf(aa.size, bb.size)
        for (i in 0 until n) {
            val av = aa.getOrElse(i) { 0 }; val bv = bb.getOrElse(i) { 0 }
            if (av != bv) return av.compareTo(bv)
        }
        return 0
    }
}
