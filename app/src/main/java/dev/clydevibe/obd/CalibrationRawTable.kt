package dev.clydevibe.obd

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Explicit user-defined raw file offsets only; no guessed maps, scaling, addresses or ECU operations. */
internal object CalibrationRawTable {
    private const val MAX_FILE_BYTES = 128L * 1024 * 1024
    enum class Encoding(val bytes: Int, val title: String) {
        U8(1, "Unsigned 8-bit"), I8(1, "Signed 8-bit"),
        U16_LE(2, "Unsigned 16-bit LE"), U16_BE(2, "Unsigned 16-bit BE"),
        I16_LE(2, "Signed 16-bit LE"), I16_BE(2, "Signed 16-bit BE"),
        U32_LE(4, "Unsigned 32-bit LE"), U32_BE(4, "Unsigned 32-bit BE"),
        I32_LE(4, "Signed 32-bit LE"), I32_BE(4, "Signed 32-bit BE"),
    }
    data class Spec(val offset: Long, val rows: Int, val columns: Int, val encoding: Encoding)
    data class Table(val spec: Spec, val sha256: String, val values: List<List<Long>>)

    fun spec(offset: String, rows: String, columns: String, encoding: Encoding): Spec? {
        val clean = offset.trim()
        val position = if (clean.startsWith("0x", true)) clean.drop(2).takeIf { it.matches(Regex("[0-9a-fA-F]{1,16}")) }?.toLongOrNull(16)
            else clean.takeIf { it.matches(Regex("[0-9]{1,12}")) }?.toLongOrNull()
        val r = rows.toIntOrNull()
        val c = columns.toIntOrNull()
        if (position == null || position !in 0..MAX_FILE_BYTES || r == null || r !in 1..32 || c == null || c !in 1..16) return null
        return Spec(position, r, c, encoding)
    }

    fun inspect(file: File, expectedSha256: String, spec: Spec): Table {
        require(file.isFile && !java.nio.file.Files.isSymbolicLink(file.toPath()))
        require(expectedSha256.matches(Regex("[a-f0-9]{64}")))
        require(spec.rows in 1..32 && spec.columns in 1..16 && spec.offset in 0..MAX_FILE_BYTES)
        val count = spec.rows * spec.columns * spec.encoding.bytes
        val digest = MessageDigest.getInstance("SHA-256")
        RandomAccessFile(file, "r").use { input ->
            val size = input.length()
            require(size in 1..MAX_FILE_BYTES && spec.offset <= size - count) { "Table exceeds the file bounds." }
            val buffer = ByteArray(64 * 1024)
            // Capture the table bytes from the exact stream being hashed; no second mutable-file read.
            val tableBytes = ByteArray(count)
            var position = 0L
            while (position < size) {
                val read = minOf(buffer.size.toLong(), size - position).toInt()
                input.readFully(buffer, 0, read)
                digest.update(buffer, 0, read)
                val start = maxOf(position, spec.offset)
                val end = minOf(position + read, spec.offset + count)
                if (start < end) buffer.copyInto(tableBytes, (start - spec.offset).toInt(),
                    (start - position).toInt(), (end - position).toInt())
                position += read
            }
            require(input.length() == size && input.read() == -1) { "File changed during inspection." }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            require(actual == expectedSha256) { "File digest changed. Import the intended image again." }
            val data = ByteBuffer.wrap(tableBytes).order(if (spec.encoding.name.endsWith("_LE")) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
            val values = List(spec.rows) {
                List(spec.columns) {
                    when (spec.encoding) {
                        Encoding.U8 -> (data.get().toInt() and 0xff).toLong()
                        Encoding.I8 -> data.get().toLong()
                        Encoding.U16_LE, Encoding.U16_BE -> (data.short.toInt() and 0xffff).toLong()
                        Encoding.I16_LE, Encoding.I16_BE -> data.short.toLong()
                        Encoding.U32_LE, Encoding.U32_BE -> data.int.toLong() and 0xffffffffL
                        Encoding.I32_LE, Encoding.I32_BE -> data.int.toLong()
                    }
                }
            }
            return Table(spec, actual, values)
        }
    }
}
