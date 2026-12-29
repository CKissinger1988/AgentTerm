package dev.clydevibe.obd

import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/** Read-only calibration image inspection and byte-level comparison. */
object CalibrationFileAnalyzer {
    data class FileInfo(
        val name: String,
        val sizeBytes: Long,
        val sha256: String,
        val headerHex: String,
        val printableHeader: String,
        val firmwareRecord: FirmwareRecordParser.Result? = null,
    )

    data class Comparison(
        val identical: Boolean,
        val differentByteCount: Long,
        val firstDifferenceOffset: Long?,
        val originalSize: Long,
        val modifiedSize: Long,
    )

    fun inspect(file: File): FileInfo {
        require(file.isFile && file.canRead()) { "Calibration file is not readable" }
        val digest = MessageDigest.getInstance("SHA-256")
        val header = ByteArray(32)
        var headerCount = 0
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (headerCount < header.size) {
                    val copy = minOf(count, header.size - headerCount)
                    buffer.copyInto(header, headerCount, 0, copy)
                    headerCount += copy
                }
                digest.update(buffer, 0, count)
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        val headerHex = header.copyOf(headerCount).joinToString(" ") { "%02X".format(it) }
        val printable = header.copyOf(headerCount).map { byte ->
            val value = byte.toInt() and 0xFF
            if (value in 0x20..0x7E) value.toChar() else '.'
        }.joinToString("")
        return FileInfo(file.name, file.length(), hex, headerHex, printable, FirmwareRecordParser.parse(file))
    }

    fun compare(original: File, modified: File): Comparison {
        require(original.isFile && original.canRead()) { "Original calibration file is not readable" }
        require(modified.isFile && modified.canRead()) { "Modified calibration file is not readable" }
        val originalSize = original.length()
        val modifiedSize = modified.length()
        val total = maxOf(originalSize, modifiedSize)
        var offset = 0L
        var differences = 0L
        var firstDifference: Long? = null
        val left = ByteArray(64 * 1024)
        val right = ByteArray(64 * 1024)
        RandomAccessFile(original, "r").use { a ->
            RandomAccessFile(modified, "r").use { b ->
                while (offset < total) {
                    val count = minOf(left.size.toLong(), total - offset).toInt()
                    val leftCount = minOf(count.toLong(), (originalSize - offset).coerceAtLeast(0L)).toInt()
                    val rightCount = minOf(count.toLong(), (modifiedSize - offset).coerceAtLeast(0L)).toInt()
                    if (leftCount > 0) {
                        a.seek(offset)
                        a.readFully(left, 0, leftCount)
                    }
                    if (rightCount > 0) {
                        b.seek(offset)
                        b.readFully(right, 0, rightCount)
                    }
                    for (index in 0 until count) {
                        val differs = index >= leftCount || index >= rightCount ||
                            left[index] != right[index]
                        if (differs) {
                            differences++
                            if (firstDifference == null) firstDifference = offset + index
                        }
                    }
                    offset += count
                }
            }
        }
        return Comparison(
            identical = differences == 0L && originalSize == modifiedSize,
            differentByteCount = differences,
            firstDifferenceOffset = firstDifference,
            originalSize = originalSize,
            modifiedSize = modifiedSize,
        )
    }
}
