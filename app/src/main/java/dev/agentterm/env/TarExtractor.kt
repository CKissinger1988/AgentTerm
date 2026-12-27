package dev.agentterm.env

import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.util.zip.GZIPInputStream

/**
 * Minimal, dependency-free tar(.gz) extractor that understands what rootfs tarballs use:
 * regular files, directories, symlinks, hard links, GNU long names and pax headers.
 *
 * It refuses entries that would be written outside [dest], including through symlinked parent
 * directories, because the archive comes from the network.
 */
object TarExtractor {
    class UnsafeArchiveException(message: String) : IOException(message)

    private class Counting(s: InputStream) : FilterInputStream(s) {
        var count = 0L
        override fun read(): Int = super.read().also { if (it >= 0) count++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int =
            super.read(b, off, len).also { if (it > 0) count += it }
    }

    fun extractTarGz(archive: File, dest: File, onProgress: (Float) -> Unit = {}) {
        val total = archive.length().coerceAtLeast(1L)
        FileInputStream(archive).use { fis ->
            extractTarGz(fis, dest, total, onProgress)
        }
    }

    fun extractTarGz(source: InputStream, dest: File, totalCompressedBytes: Long, onProgress: (Float) -> Unit = {}) {
        val counting = Counting(source.buffered(64 * 1024))
        // Android's asset packaging can inflate .tar.gz assets and drop the .gz suffix.
        // Accept both the original gzip stream and the raw TAR stored in the APK.
        counting.mark(2)
        val first = counting.read()
        val second = counting.read()
        counting.reset()
        counting.count = 0L
        val archive = if (first == 0x1f && second == 0x8b) GZIPInputStream(counting, 64 * 1024) else counting
        DataInputStream(archive).use { tar ->
            extract(tar, dest) { onProgress((counting.count.toFloat() / totalCompressedBytes).coerceIn(0f, 1f)) }
        }
        onProgress(1f)
    }

    private fun extract(tar: DataInputStream, destDir: File, tick: () -> Unit) {
        destDir.mkdirs()
        val root: Path = destDir.canonicalFile.toPath()
        val header = ByteArray(512)
        var longName: String? = null
        var longLink: String? = null
        var paxPath: String? = null
        var paxLink: String? = null
        var paxSize = -1L
        var entries = 0

        while (true) {
            if (!readBlock(tar, header)) break
            if (header.all { it == 0.toByte() }) break

            var size = parseNumber(header, 124, 12)
            val type = header[156].toInt().toChar()
            val mode = parseNumber(header, 100, 8).toInt()
            if (paxSize >= 0 && type != 'x' && type != 'g') { size = paxSize }

            when (type) {
                'x' -> {
                    val pax = parsePax(readBytes(tar, size))
                    paxPath = pax["path"]; paxLink = pax["linkpath"]
                    pax["size"]?.toLongOrNull()?.let { paxSize = it }
                    skipPadding(tar, size); continue
                }
                'g' -> { skipFully(tar, size); skipPadding(tar, size); continue }
                'L' -> { longName = cString(readBytes(tar, size)); skipPadding(tar, size); continue }
                'K' -> { longLink = cString(readBytes(tar, size)); skipPadding(tar, size); continue }
            }

            val name = paxPath ?: longName ?: run {
                val n = cString(header, 0, 100)
                val magic = String(header, 257, 5, Charsets.US_ASCII)
                val prefix = if (magic == "ustar") cString(header, 345, 155) else ""
                if (prefix.isNotEmpty()) "$prefix/$n" else n
            }
            val linkName = paxLink ?: longLink ?: cString(header, 157, 100)
            paxPath = null; paxLink = null; longName = null; longLink = null; paxSize = -1L

            val rel = name.trimStart('/').removePrefix("./").trimEnd('/')
            if (rel.isEmpty() || rel == ".") {
                skipFully(tar, size); skipPadding(tar, size); continue
            }
            val target = root.resolve(rel).normalize()
            if (!target.startsWith(root) || target == root) throw UnsafeArchiveException("Entry escapes destination: $name")

            when (type) {
                '5' -> {
                    Files.createDirectories(target)
                    checkInside(root, target)
                    applyMode(target.toFile(), mode, isDir = true)
                    skipFully(tar, size); skipPadding(tar, size)
                }
                '0', '\u0000', '7' -> {
                    prepareParent(root, target)
                    Files.deleteIfExists(target)
                    target.toFile().outputStream().use { out ->
                        var left = size
                        val buf = ByteArray(64 * 1024)
                        while (left > 0) {
                            val n = tar.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                            if (n < 0) throw EOFException("Truncated archive in $name")
                            out.write(buf, 0, n)
                            left -= n
                        }
                    }
                    skipPadding(tar, size)
                    applyMode(target.toFile(), mode, isDir = false)
                }
                '2' -> {
                    prepareParent(root, target)
                    Files.deleteIfExists(target)
                    Files.createSymbolicLink(target, Paths.get(linkName))
                    skipFully(tar, size); skipPadding(tar, size)
                }
                '1' -> {
                    prepareParent(root, target)
                    val src = root.resolve(linkName.trimStart('/').removePrefix("./")).normalize()
                    if (!src.startsWith(root)) throw UnsafeArchiveException("Hard link escapes destination: $name")
                    Files.deleteIfExists(target)
                    if (Files.isRegularFile(src, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                        Files.copy(src, target, StandardCopyOption.COPY_ATTRIBUTES)
                    } else {
                        Files.createSymbolicLink(target, target.parent.relativize(src))
                    }
                    skipFully(tar, size); skipPadding(tar, size)
                }
                else -> { skipFully(tar, size); skipPadding(tar, size) } // devices, fifos, ...
            }
            if (++entries % 50 == 0) tick()
        }
    }

    /** Creates parent directories and verifies none of them is a symlink leading outside [root]. */
    private fun prepareParent(root: Path, target: Path) {
        val parent = target.parent ?: return
        Files.createDirectories(parent)
        checkInside(root, parent)
    }

    private fun checkInside(root: Path, p: Path) {
        if (!p.toRealPath().startsWith(root)) throw UnsafeArchiveException("Path resolves outside destination: $p")
    }

    private fun applyMode(f: File, mode: Int, isDir: Boolean) {
        val m = (mode and 0xFFF) or (if (isDir) 0x1C0 else 0x180) // owner must keep rwx (dirs) / rw (files)
        val perms = HashSet<PosixFilePermission>()
        val all = arrayOf(
            PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE,
            PosixFilePermission.GROUP_READ, PosixFilePermission.GROUP_WRITE, PosixFilePermission.GROUP_EXECUTE,
            PosixFilePermission.OTHERS_READ, PosixFilePermission.OTHERS_WRITE, PosixFilePermission.OTHERS_EXECUTE,
        )
        for (i in 0 until 9) if ((m shr (8 - i)) and 1 == 1) perms.add(all[i])
        try {
            Files.setPosixFilePermissions(f.toPath(), perms)
        } catch (_: Exception) {
            f.setReadable(true, false); f.setWritable(true, true)
            if (isDir || (m and 0x49) != 0) f.setExecutable(true, false)
        }
    }

    // ---- low-level helpers -------------------------------------------------------------

    private fun readBlock(s: DataInputStream, buf: ByteArray): Boolean {
        var read = 0
        while (read < buf.size) {
            val n = s.read(buf, read, buf.size - read)
            if (n < 0) { if (read == 0) return false else throw EOFException("Truncated tar header") }
            read += n
        }
        return true
    }

    private fun readBytes(s: DataInputStream, size: Long): ByteArray {
        if (size < 0 || size > 1 shl 20) throw IOException("Unreasonable header size $size")
        val b = ByteArray(size.toInt())
        s.readFully(b)
        return b
    }

    private fun skipFully(s: DataInputStream, n0: Long) {
        var n = n0
        val buf = ByteArray(8192)
        while (n > 0) {
            val r = s.read(buf, 0, minOf(buf.size.toLong(), n).toInt())
            if (r < 0) throw EOFException("Truncated archive")
            n -= r
        }
    }

    private fun skipPadding(s: DataInputStream, size: Long) {
        val pad = ((512 - size % 512) % 512)
        if (pad > 0) skipFully(s, pad)
    }

    private fun cString(b: ByteArray, off: Int = 0, len: Int = b.size): String {
        var end = off
        while (end < off + len && b[end] != 0.toByte()) end++
        return String(b, off, end - off, Charsets.UTF_8)
    }

    /** Octal ASCII, or GNU base-256 when the high bit of the first byte is set. */
    private fun parseNumber(b: ByteArray, off: Int, len: Int): Long {
        if ((b[off].toInt() and 0x80) != 0) {
            var v = (b[off].toLong() and 0x7F)
            for (i in 1 until len) v = (v shl 8) or (b[off + i].toLong() and 0xFF)
            return v
        }
        var v = 0L
        for (i in off until off + len) {
            val c = b[i].toInt()
            if (c in '0'.code..'7'.code) v = v * 8 + (c - '0'.code)
            else if (v != 0L || c == 0) { if (c == 0 || c == ' '.code) break }
        }
        return v
    }

    private fun parsePax(data: ByteArray): Map<String, String> {
        val out = HashMap<String, String>()
        var pos = 0
        while (pos < data.size) {
            var sp = pos
            while (sp < data.size && data[sp] != ' '.code.toByte()) sp++
            val len = String(data, pos, sp - pos, Charsets.US_ASCII).toIntOrNull() ?: break
            if (len <= 0 || pos + len > data.size) break
            val rec = String(data, sp + 1, pos + len - sp - 2, Charsets.UTF_8) // minus space and newline
            val eq = rec.indexOf('=')
            if (eq > 0) out[rec.substring(0, eq)] = rec.substring(eq + 1)
            pos += len
        }
        return out
    }
}
