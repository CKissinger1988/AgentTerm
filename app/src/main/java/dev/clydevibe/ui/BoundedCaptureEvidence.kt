package dev.clydevibe.ui

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest

/** Reads only bounded, stable, regular capture files. The caller confines the project directory. */
internal object BoundedCaptureEvidence {
    fun read(file: File, limit: Long): String {
        val bytes = ByteArrayOutputStream()
        consume(file, limit) { buffer, size -> bytes.write(buffer, 0, size) }
        return bytes.toByteArray().toString(Charsets.UTF_8)
    }

    fun digest(file: File, limit: Long): String {
        val digest = MessageDigest.getInstance("SHA-256")
        consume(file, limit) { buffer, size -> digest.update(buffer, 0, size) }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun consume(file: File, limit: Long, accept: (ByteArray, Int) -> Unit) {
        val path = file.toPath()
        fun attributes(): BasicFileAttributes {
            require(file.canonicalFile == file.absoluteFile)
            return Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                .also { require(it.isRegularFile && it.size() in 1..limit) }
        }
        val before = attributes()
        var total = 0L
        Files.newInputStream(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= limit)
                accept(buffer, count)
            }
        }
        val after = attributes()
        require(total == before.size() && total == after.size() &&
            before.fileKey() == after.fileKey() && before.lastModifiedTime() == after.lastModifiedTime())
    }
}
