package dev.clydevibe.env

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption

object Downloader {
    private const val UA = "ClydeVibe/Android"
    private const val MAX_TEXT_BYTES = 8L * 1024 * 1024
    private const val MAX_DOWNLOAD_BYTES = 2L * 1024 * 1024 * 1024

    private fun open(url: String): HttpURLConnection {
        var u = url
        repeat(6) {
            if (!u.startsWith("https://")) throw IOException("Refusing non-HTTPS download.")
            val c = URL(u).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 15_000
                c.readTimeout = 30_000
                c.setRequestProperty("User-Agent", UA)
                // Length validation must refer to the actual bytes received.
                c.setRequestProperty("Accept-Encoding", "identity")
                c.instanceFollowRedirects = false
                val code = c.responseCode
                if (code == 200) return c
                if (code !in 300..399) throw IOException("HTTP $code for download.")
                val loc = c.getHeaderField("Location") ?: throw IOException("Redirect without Location.")
                u = URL(URL(u), loc).toString()
            } catch (e: Exception) {
                c.disconnect()
                throw e
            }
            c.disconnect()
        }
        throw IOException("Too many download redirects.")
    }

    fun fetchText(url: String): String {
        val c = open(url)
        try {
            val bytes = ByteArrayOutputStream()
            c.inputStream.use { copyBounded(it, bytes, c.contentLengthLong, MAX_TEXT_BYTES) }
            return bytes.toByteArray().toString(Charsets.UTF_8)
        } finally { c.disconnect() }
    }

    /** Downloads to an isolated sibling file, then atomically replaces the destination. */
    fun download(url: String, dest: File, onProgress: (Long, Long) -> Unit) {
        val destination = dest.absoluteFile
        val directory = destination.parentFile ?: throw IOException("Missing download directory.")
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Could not create download directory.")
        val part = File.createTempFile(destination.name + "-", ".part", directory)
        try {
            val c = open(url)
            try {
                c.inputStream.use { input ->
                    part.outputStream().use { out ->
                        copyBounded(input, out, c.contentLengthLong, MAX_DOWNLOAD_BYTES, onProgress)
                    }
                }
                Files.move(part.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING)
            } finally { c.disconnect() }
        } finally { part.delete() }
    }

    /** Reject oversized, empty, or length-mismatched transport before publication. */
    internal fun copyBounded(input: InputStream, output: OutputStream, total: Long, limit: Long,
                             onProgress: (Long, Long) -> Unit = { _, _ -> }) {
        if (total == 0L || total > limit) throw IOException("Invalid or oversized download.")
        var done = 0L
        var last = 0L
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count.toLong() > limit - done || (total >= 0 && count.toLong() > total - done)) {
                throw IOException("Download exceeds the expected size.")
            }
            output.write(buffer, 0, count)
            done += count
            val now = System.nanoTime()
            if (now - last > 100_000_000L) {
                onProgress(done, total)
                last = now
            }
        }
        if (done == 0L || (total >= 0 && done != total)) throw IOException("Download was incomplete.")
        onProgress(done, total)
    }
}
