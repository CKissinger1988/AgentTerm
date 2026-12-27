package dev.agentterm.env

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest

object FileUtil {
    /**
     * Deletes a directory tree WITHOUT following symlinks. (A rootfs is full of absolute symlinks
     * such as /etc/mtab -> /proc/mounts; File.deleteRecursively could chase those.)
     */
    fun deleteTree(root: File) {
        val p = root.toPath()
        if (!Files.exists(p, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return
        Files.walkFileTree(p, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                dir.toFile().apply { setReadable(true, true); setWritable(true, true); setExecutable(true, true) }
                return FileVisitResult.CONTINUE
            }
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.delete(file); return FileVisitResult.CONTINUE
            }
            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                Files.delete(dir); return FileVisitResult.CONTINUE
            }
        })
    }

    /** Copies user data without following symlinks, preserving links and POSIX modes where supported. */
    fun copyTree(source: File, destination: File) {
        val src = source.toPath()
        val dst = destination.toPath()
        if (!Files.exists(src, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return
        Files.walkFileTree(src, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                val target = dst.resolve(src.relativize(dir))
                Files.createDirectories(target)
                return FileVisitResult.CONTINUE
            }
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                val target = dst.resolve(src.relativize(file))
                Files.createDirectories(target.parent)
                if (Files.isSymbolicLink(file)) {
                    Files.createSymbolicLink(target, Files.readSymbolicLink(file))
                } else if (attrs.isRegularFile) {
                    Files.copy(file, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.COPY_ATTRIBUTES)
                } // Skip sockets, FIFOs and device nodes; they are not portable user data.
                return FileVisitResult.CONTINUE
            }
        })
    }

    fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
