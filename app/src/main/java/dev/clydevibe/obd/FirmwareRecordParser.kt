package dev.clydevibe.obd

import java.io.File
import java.util.TreeMap

/** Read-only parser for common Intel HEX and Motorola S-record firmware containers. */
object FirmwareRecordParser {
    const val MAX_RECORDS = 2_000_000
    const val MAX_DATA_BYTES = 128L * 1024L * 1024L
    private const val MAX_LINE_CHARS = 1024

    data class Result(
        val format: String,
        val valid: Boolean,
        val recordCount: Int,
        val dataBytes: Long,
        val segmentCount: Int,
        val startAddress: Long?,
        val endAddress: Long?,
        val entryPoint: Long?,
        val overlapBytes: Long,
        val error: String?,
    )

    fun parse(file: File): Result? {
        if (!file.isFile || !file.canRead()) return null
        val first = runCatching {
            file.bufferedReader().useLines { lines -> lines.firstOrNull { it.isNotBlank() }?.trim().orEmpty() }
        }.getOrNull() ?: return null
        val format = when {
            first.startsWith(":") -> "Intel HEX"
            first.length >= 4 && first[0] == 'S' && first[1] in '0'..'9' -> "Motorola S-record"
            else -> return null
        }
        return runCatching {
            file.bufferedReader().use { reader ->
                parseLines(format, reader.lineSequence())
            }
        }.getOrElse { failure ->
            Result(format, false, 0, 0L, 0, null, null, null, 0L,
                failure.message ?: "Could not read firmware records")
        }
    }

    private fun parseLines(format: String, lines: Sequence<String>): Result {
        val ranges = TreeMap<Long, Long>()
        var records = 0
        var dataRecords = 0
        var dataBytes = 0L
        var overlapBytes = 0L
        var baseAddress = 0L
        var entryPoint: Long? = null
        var terminated = false
        var declaredDataRecords: Long? = null
        var error: String? = null

        fun fail(line: Int, message: String) {
            if (error == null) error = "Line $line: $message"
        }

        lines.forEachIndexed { index, raw ->
            if (error != null) return@forEachIndexed
            val lineNumber = index + 1
            val line = raw.trim()
            if (line.isEmpty()) return@forEachIndexed
            if (line.length > MAX_LINE_CHARS) {
                fail(lineNumber, "record exceeds the $MAX_LINE_CHARS character limit")
                return@forEachIndexed
            }
            if (terminated) {
                fail(lineNumber, "record appears after the termination record")
                return@forEachIndexed
            }
            records++
            if (records > MAX_RECORDS) {
                fail(lineNumber, "record count exceeds the safety limit")
                return@forEachIndexed
            }

            if (format == "Intel HEX") {
                if (!line.startsWith(":")) {
                    fail(lineNumber, "Intel HEX record must begin with ':'")
                    return@forEachIndexed
                }
                val bytes = decodeHex(line.substring(1))
                if (bytes == null || bytes.size < 5) {
                    fail(lineNumber, "record contains invalid or incomplete hexadecimal data")
                    return@forEachIndexed
                }
                val count = bytes[0]
                if (bytes.size != count + 5) {
                    fail(lineNumber, "byte count does not match the record length")
                    return@forEachIndexed
                }
                if ((bytes.sum() and 0xFF) != 0) {
                    fail(lineNumber, "checksum mismatch")
                    return@forEachIndexed
                }
                val address = (bytes[1].toLong() shl 8) or bytes[2].toLong()
                val type = bytes[3]
                val payload = bytes.copyOfRange(4, 4 + count)
                when (type) {
                    0x00 -> {
                        if (count > 0) {
                            val start = baseAddress + address
                            val end = start + count
                            if (end > 0x1_0000_0000L) {
                                fail(lineNumber, "data address exceeds the 32-bit address space")
                                return@forEachIndexed
                            }
                            overlapBytes += addRange(ranges, start, end)
                            dataBytes += count
                            dataRecords++
                        }
                    }
                    0x01 -> {
                        if (count != 0 || address != 0L) {
                            fail(lineNumber, "invalid end-of-file record")
                            return@forEachIndexed
                        }
                        terminated = true
                    }
                    0x02 -> {
                        if (count != 2 || address != 0L) {
                            fail(lineNumber, "invalid extended segment address record")
                            return@forEachIndexed
                        }
                        baseAddress = readAddress(payload, 0, 2) shl 4
                    }
                    0x03 -> {
                        if (count != 4 || address != 0L) {
                            fail(lineNumber, "invalid start segment address record")
                            return@forEachIndexed
                        }
                        val cs = readAddress(payload, 0, 2)
                        val ip = readAddress(payload, 2, 2)
                        entryPoint = (cs shl 4) + ip
                    }
                    0x04 -> {
                        if (count != 2 || address != 0L) {
                            fail(lineNumber, "invalid extended linear address record")
                            return@forEachIndexed
                        }
                        baseAddress = readAddress(payload, 0, 2) shl 16
                    }
                    0x05 -> {
                        if (count != 4 || address != 0L) {
                            fail(lineNumber, "invalid start linear address record")
                            return@forEachIndexed
                        }
                        entryPoint = readAddress(payload, 0, 4)
                    }
                    else -> fail(lineNumber, "unsupported Intel HEX record type 0x%02X".format(type))
                }
            } else {
                if (line.length < 4 || line[0] != 'S' || line[1] !in '0'..'9') {
                    fail(lineNumber, "invalid Motorola S-record prefix")
                    return@forEachIndexed
                }
                val type = line[1]
                val bytes = decodeHex(line.substring(2))
                if (bytes == null || bytes.isEmpty()) {
                    fail(lineNumber, "record contains invalid hexadecimal data")
                    return@forEachIndexed
                }
                val count = bytes[0]
                if (bytes.size != count + 1) {
                    fail(lineNumber, "byte count does not match the record length")
                    return@forEachIndexed
                }
                if ((bytes.sum() and 0xFF) != 0xFF) {
                    fail(lineNumber, "checksum mismatch")
                    return@forEachIndexed
                }
                val addressBytes = when (type) {
                    '0', '1', '9' -> 2
                    '2', '8' -> 3
                    '3', '7' -> 4
                    '5' -> 2
                    '6' -> 3
                    else -> {
                        fail(lineNumber, "unsupported S-record type S$type")
                        return@forEachIndexed
                    }
                }
                if (count < addressBytes + 1) {
                    fail(lineNumber, "record is shorter than its address and checksum")
                    return@forEachIndexed
                }
                val address = readAddress(bytes, 1, addressBytes)
                val payloadLength = count - addressBytes - 1
                when (type) {
                    '1', '2', '3' -> {
                        if (payloadLength > 0) {
                            val end = address + payloadLength
                            if (end > 0x1_0000_0000L) {
                                fail(lineNumber, "data address exceeds the 32-bit address space")
                                return@forEachIndexed
                            }
                            overlapBytes += addRange(ranges, address, end)
                            dataBytes += payloadLength
                            dataRecords++
                        }
                    }
                    '5', '6' -> {
                        if (payloadLength != 0) {
                            fail(lineNumber, "record-count record must not contain data")
                            return@forEachIndexed
                        }
                        declaredDataRecords = address
                    }
                    '7', '8', '9' -> {
                        if (payloadLength != 0) {
                            fail(lineNumber, "termination record must not contain data")
                            return@forEachIndexed
                        }
                        entryPoint = address
                        terminated = true
                    }
                    else -> Unit
                }
            }

            if (dataBytes > MAX_DATA_BYTES) fail(lineNumber, "data exceeds the 128 MB safety limit")
        }

        if (error == null && !terminated) error = "Missing firmware termination record"
        if (error == null && format == "Motorola S-record" &&
            declaredDataRecords != null && declaredDataRecords != dataRecords.toLong()
        ) {
            error = "S-record count record does not match the number of data records"
        }
        if (error == null && overlapBytes > 0L) {
            error = "Firmware data records overlap by $overlapBytes byte(s)"
        }
        return Result(
            format = format,
            valid = error == null,
            recordCount = records,
            dataBytes = dataBytes,
            segmentCount = ranges.size,
            startAddress = ranges.firstKeyOrNull(),
            endAddress = ranges.lastEntryOrNull()?.value?.minus(1L),
            entryPoint = entryPoint,
            overlapBytes = overlapBytes,
            error = error,
        )
    }

    private fun decodeHex(value: String): IntArray? {
        if (value.length % 2 != 0) return null
        val result = IntArray(value.length / 2)
        for (index in result.indices) {
            val high = value[index * 2].digitToIntOrNull(16) ?: return null
            val low = value[index * 2 + 1].digitToIntOrNull(16) ?: return null
            result[index] = (high shl 4) or low
        }
        return result
    }

    private fun readAddress(bytes: IntArray, offset: Int, length: Int): Long {
        var value = 0L
        repeat(length) { index -> value = (value shl 8) or bytes[offset + index].toLong() }
        return value
    }

    /** Adds a data interval, merging adjacent segments and counting duplicate address coverage. */
    private fun addRange(ranges: TreeMap<Long, Long>, start: Long, end: Long): Long {
        var mergedStart = start
        var mergedEnd = end
        var overlap = 0L
        val floor = ranges.floorEntry(mergedStart)
        if (floor != null && floor.value >= mergedStart) {
            overlap += (minOf(end, floor.value) - start).coerceAtLeast(0L)
            mergedStart = floor.key
            mergedEnd = maxOf(mergedEnd, floor.value)
            ranges.remove(floor.key)
        }
        var next = ranges.ceilingEntry(mergedStart)
        while (next != null && next.key <= mergedEnd) {
            overlap += (minOf(end, next.value) - maxOf(start, next.key)).coerceAtLeast(0L)
            mergedEnd = maxOf(mergedEnd, next.value)
            ranges.remove(next.key)
            next = ranges.ceilingEntry(mergedStart)
        }
        ranges[mergedStart] = mergedEnd
        return overlap
    }

    private fun TreeMap<Long, Long>.firstKeyOrNull(): Long? = if (isEmpty()) null else firstKey()
    private fun TreeMap<Long, Long>.lastEntryOrNull(): Map.Entry<Long, Long>? = if (isEmpty()) null else lastEntry()
}
