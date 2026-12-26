package dev.agentterm.env

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

object Downloader {
    private const val UA = "AgentTerm/0.1 (Android)"

    private fun open(url: String): HttpURLConnection {
        var u = url
        repeat(6) {
            val c = URL(u).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", UA)
            c.instanceFollowRedirects = false
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw IOException("Redirect without Location from $u")
                c.disconnect()
                u = URL(URL(u), loc).toString()
                if (!u.startsWith("https://")) throw IOException("Refusing non-HTTPS redirect to $u")
            } else if (code == 200) {
                return c
            } else {
                c.disconnect()
                throw IOException("HTTP $code for $u")
            }
        }
        throw IOException("Too many redirects for $url")
    }

    fun fetchText(url: String): String {
        val c = open(url)
        try { return c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
    }

    /** Downloads [url] to [dest] via a .part file. [onProgress] gets (bytesDone, bytesTotalOrMinus1). */
    fun download(url: String, dest: File, onProgress: (Long, Long) -> Unit) {
        val part = File(dest.parentFile, dest.name + ".part")
        dest.parentFile?.mkdirs()
        val c = open(url)
        try {
            val total = c.contentLengthLong
            var done = 0L
            c.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var last = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val now = System.nanoTime()
                        if (now - last > 100_000_000L) { onProgress(done, total); last = now }
                    }
                }
            }
            onProgress(done, total)
            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) throw IOException("Could not move download into place")
        } finally {
            c.disconnect()
        }
    }
}
