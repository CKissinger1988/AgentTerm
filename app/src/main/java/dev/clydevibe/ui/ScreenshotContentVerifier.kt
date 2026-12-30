package dev.clydevibe.ui

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.util.zip.CRC32
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import kotlin.math.max
import kotlin.math.min

/**
 * Bounded verification of a saved device screenshot. It checks PNG structure, chunk CRCs,
 * zlib decoding, pixel filters, dimensions and sampled variation to separate real image
 * content from uniform/blank or corrupt captures. It does not read text or verify UI state.
 */
internal object ScreenshotContentVerifier {
    private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
    private const val MAX_DIMENSION = 8192
    private const val MAX_PIXELS = 16_000_000L
    private const val MAX_RAW_BYTES = 64L * 1024 * 1024
    private const val SAMPLE_GRID = 128

    enum class Status(val label: String) {
        CONTENT("Image content present"),
        BLANK("Uniform or blank image"),
        UNSUPPORTED("Unsupported PNG format"),
        INVALID("Invalid or unreadable PNG"),
    }

    data class Result(
        val status: Status,
        val sha256: String?,
        val width: Int?,
        val height: Int?,
        val format: String?,
        val sampledPixels: Int = 0,
        val distinctSampledColors: Int = 0,
        val minLuminance: Int? = null,
        val maxLuminance: Int? = null,
        val meanLuminance: Int? = null,
        val detail: String,
    )

    private class BadPng(message: String) : Exception(message)

    fun verify(file: File, maxBytes: Long = DeviceTestHistory.MAX_CAPTURE_SCREENSHOT_BYTES): Result {
        return try {
            if (!Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS) || !file.canRead()) {
                return Result(Status.INVALID, null, null, null, null, detail = "Screenshot is missing, linked or not readable.")
            }
            val length = file.length()
            val limit = minOf(maxBytes, DeviceTestHistory.MAX_CAPTURE_SCREENSHOT_BYTES)
            if (length !in 1L..limit) {
                return Result(Status.INVALID, null, null, null, null, detail = "Screenshot size is outside the inspection limit.")
            }
            val data = ByteArray(length.toInt())
            Files.newInputStream(file.toPath(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { input ->
                var offset = 0
                while (offset < data.size) {
                    val count = input.read(data, offset, data.size - offset)
                    if (count <= 0) throw IOException("Screenshot shortened during inspection.")
                    offset += count
                }
                if (input.read() != -1) throw IOException("Screenshot grew during inspection.")
            }
            verifyBytes(data, limit)
        } catch (error: IOException) {
            Result(Status.INVALID, null, null, null, null,
                detail = "Could not read the screenshot: ${error.message ?: "I/O error"}")
        } catch (error: SecurityException) {
            Result(Status.INVALID, null, null, null, null, detail = "Screenshot access was denied.")
        } catch (error: OutOfMemoryError) {
            Result(Status.INVALID, null, null, null, null, detail = "Screenshot is too large to inspect safely.")
        }
    }

    fun verifyBytes(bytes: ByteArray, maxBytes: Long = DeviceTestHistory.MAX_CAPTURE_SCREENSHOT_BYTES): Result {
        if (bytes.isEmpty() || bytes.size > maxBytes) {
            return Result(Status.INVALID, null, null, null, null,
                detail = "Screenshot size is outside the inspection limit.")
        }
        val sha = sha256(bytes)
        return try {
            parse(bytes, sha)
        } catch (error: BadPng) {
            Result(Status.INVALID, sha, null, null, null, detail = error.message ?: "Invalid PNG.")
        } catch (error: IOException) {
            Result(Status.INVALID, sha, null, null, null,
                detail = "PNG pixel data could not be decoded: ${error.message ?: "I/O error"}")
        } catch (error: Exception) {
            Result(Status.INVALID, sha, null, null, null,
                detail = "PNG could not be verified: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    fun format(result: Result): String = buildString {
        appendLine("Screenshot content verification: ${result.status.label}")
        result.sha256?.let { appendLine("Screenshot SHA-256: $it") }
        if (result.width != null && result.height != null) appendLine("Dimensions: ${result.width} × ${result.height}")
        result.format?.let { appendLine("PNG format: $it") }
        if (result.sampledPixels > 0) {
            appendLine("Sampled pixels: ${result.sampledPixels} across a grid of at most ${SAMPLE_GRID}×${SAMPLE_GRID} points")
            appendLine("Distinct sampled colors: ${result.distinctSampledColors}")
        }
        if (result.minLuminance != null && result.maxLuminance != null && result.meanLuminance != null) {
            appendLine("Sampled luminance: ${result.minLuminance}–${result.maxLuminance} (mean ${result.meanLuminance})")
        }
        appendLine(result.detail)
        appendLine("Scope: checks PNG signature, chunk CRCs, bounded zlib decoding, pixel filters, dimensions and sampled pixel variation. It does not perform OCR, recognize app text or controls, verify the expected screen, or establish UI, smoke-test or hardware acceptance.")
    }

    private fun parse(bytes: ByteArray, sha: String): Result {
        if (bytes.size < SIGNATURE.size || SIGNATURE.indices.any { bytes[it] != SIGNATURE[it] }) {
            throw BadPng("File does not start with a PNG signature.")
        }
        var position = SIGNATURE.size
        var width = 0
        var height = 0
        var colorType = -1
        var format: String? = null
        var seenHeader = false
        var seenEnd = false
        val idat = ByteArrayOutputStream()
        while (position < bytes.size) {
            if (bytes.size - position < 12) throw BadPng("PNG chunk header or CRC is truncated.")
            val length = readUInt32(bytes, position)
            if (length > Int.MAX_VALUE || length > (bytes.size - position - 12).toLong()) {
                throw BadPng("PNG chunk length exceeds the file.")
            }
            val type = String(bytes, position + 4, 4, Charsets.US_ASCII)
            val dataStart = position + 8
            val dataEnd = dataStart + length.toInt()
            val crc = readUInt32(bytes, dataEnd)
            val crcEngine = CRC32()
            crcEngine.update(bytes, position + 4, 4 + length.toInt())
            if (crcEngine.value != crc) throw BadPng("PNG $type chunk CRC failed.")
            position = dataEnd + 4
            when (type) {
                "IHDR" -> {
                    if (seenHeader || length != 13L) throw BadPng("PNG IHDR chunk is missing, repeated or malformed.")
                    seenHeader = true
                    val declaredWidth = readUInt32(bytes, dataStart)
                    val declaredHeight = readUInt32(bytes, dataStart + 4)
                    if (declaredWidth !in 1..MAX_DIMENSION.toLong() || declaredHeight !in 1..MAX_DIMENSION.toLong()) {
                        throw BadPng("PNG dimensions are outside the inspection limit.")
                    }
                    if (declaredWidth * declaredHeight > MAX_PIXELS) {
                        throw BadPng("PNG pixel count exceeds the inspection limit.")
                    }
                    val bitDepth = bytes[dataStart + 8].toInt() and 0xff
                    val declaredColorType = bytes[dataStart + 9].toInt() and 0xff
                    val compression = bytes[dataStart + 10].toInt() and 0xff
                    val filter = bytes[dataStart + 11].toInt() and 0xff
                    val interlace = bytes[dataStart + 12].toInt() and 0xff
                    width = declaredWidth.toInt()
                    height = declaredHeight.toInt()
                    colorType = declaredColorType
                    val formatName = colorTypeName(declaredColorType)
                    format = if (formatName != null) "$formatName · $bitDepth-bit" else "color type $declaredColorType · $bitDepth-bit"
                    if (compression != 0 || filter != 0) throw BadPng("PNG uses an unsupported compression or filter method.")
                    if (bitDepth != 8 || formatName == null || interlace != 0) {
                        return Result(Status.UNSUPPORTED, sha, width, height, format,
                            detail = "PNG uses an unsupported format. Supported: non-interlaced 8-bit grayscale, grayscale-alpha, RGB or RGBA.")
                    }
                }
                "IDAT" -> {
                    if (!seenHeader) throw BadPng("PNG IDAT appears before IHDR.")
                    if (idat.size().toLong() + length > DeviceTestHistory.MAX_CAPTURE_SCREENSHOT_BYTES) {
                        throw BadPng("PNG compressed pixel data exceeds the inspection limit.")
                    }
                    idat.write(bytes, dataStart, length.toInt())
                }
                "IEND" -> {
                    if (length != 0L) throw BadPng("PNG IEND chunk is malformed.")
                    seenEnd = true
                    if (position != bytes.size) throw BadPng("PNG has trailing bytes after IEND.")
                }
            }
            if (seenEnd) break
        }
        if (!seenHeader) throw BadPng("PNG has no IHDR chunk.")
        if (!seenEnd) throw BadPng("PNG has no IEND chunk.")
        if (idat.size() == 0) throw BadPng("PNG has no IDAT pixel data.")
        val bytesPerPixel = when (colorType) {
            0 -> 1
            2 -> 3
            4 -> 2
            6 -> 4
            else -> throw BadPng("PNG color type is unsupported.")
        }
        val rowBytes = width.toLong() * bytesPerPixel
        val expectedRaw = height.toLong() * (1 + rowBytes)
        if (expectedRaw > MAX_RAW_BYTES) throw BadPng("PNG expanded pixel data exceeds the inspection limit.")
        val stepX = max(1, width / SAMPLE_GRID)
        val stepY = max(1, height / SAMPLE_GRID)
        val previous = ByteArray(rowBytes.toInt())
        val current = ByteArray(rowBytes.toInt())
        val colors = HashSet<Int>()
        var sampled = 0
        var minLum = 255
        var maxLum = 0
        var sumLum = 0L
        try {
            InflaterInputStream(ByteArrayInputStream(idat.toByteArray()), Inflater(), 8192).use { stream ->
                for (y in 0 until height) {
                    val filter = stream.read()
                    if (filter < 0) throw BadPng("PNG pixel data is truncated.")
                    readFully(stream, current)
                    unfilter(filter, current, previous, bytesPerPixel)
                    if (y % stepY == 0) {
                        var x = 0
                        while (x < width) {
                            val offset = x * bytesPerPixel
                            val red: Int
                            val green: Int
                            val blue: Int
                            when (colorType) {
                                0 -> {
                                    val gray = current[offset].toInt() and 0xff
                                    red = gray; green = gray; blue = gray
                                }
                                2 -> {
                                    red = current[offset].toInt() and 0xff
                                    green = current[offset + 1].toInt() and 0xff
                                    blue = current[offset + 2].toInt() and 0xff
                                }
                                4 -> {
                                    val gray = current[offset].toInt() and 0xff
                                    red = gray; green = gray; blue = gray
                                }
                                else -> {
                                    red = current[offset].toInt() and 0xff
                                    green = current[offset + 1].toInt() and 0xff
                                    blue = current[offset + 2].toInt() and 0xff
                                }
                            }
                            val packed = (red shl 16) or (green shl 8) or blue
                            colors.add(packed)
                            val luminance = (red * 299 + green * 587 + blue * 114) / 1000
                            minLum = min(minLum, luminance)
                            maxLum = max(maxLum, luminance)
                            sumLum += luminance
                            sampled++
                            x += stepX
                        }
                    }
                    System.arraycopy(current, 0, previous, 0, current.size)
                }
                if (stream.read() != -1) throw BadPng("PNG pixel data contains extra bytes beyond the declared image size.")
            }
        } catch (error: BadPng) {
            throw error
        } catch (error: IOException) {
            throw BadPng("PNG pixel data is truncated or corrupt: ${error.message ?: "zlib error"}")
        }
        val blank = colors.size <= 1
        val mean = if (sampled == 0) 0 else (sumLum / sampled).toInt()
        val detail = if (blank) {
            "All sampled pixels have the same color (luminance $minLum). This may be a blank screen, screen-off capture or flat-color screen; review the image."
        } else {
            "Sampled pixels contain ${colors.size} distinct colors. Non-uniform image content is present; this does not prove the expected app screen or UI state."
        }
        return Result(
            if (blank) Status.BLANK else Status.CONTENT,
            sha, width, height, format,
            sampled, colors.size, minLum, maxLum, mean, detail,
        )
    }

    private fun unfilter(filter: Int, row: ByteArray, previous: ByteArray, bpp: Int) {
        when (filter) {
            0 -> Unit
            1 -> for (i in bpp until row.size) {
                row[i] = (row[i].toInt() + (row[i - bpp].toInt() and 0xff)).toByte()
            }
            2 -> for (i in row.indices) {
                row[i] = (row[i].toInt() + (previous[i].toInt() and 0xff)).toByte()
            }
            3 -> for (i in row.indices) {
                val left = if (i >= bpp) row[i - bpp].toInt() and 0xff else 0
                val up = previous[i].toInt() and 0xff
                row[i] = (row[i].toInt() + ((left + up) / 2)).toByte()
            }
            4 -> for (i in row.indices) {
                val left = if (i >= bpp) row[i - bpp].toInt() and 0xff else 0
                val up = previous[i].toInt() and 0xff
                val upLeft = if (i >= bpp) previous[i - bpp].toInt() and 0xff else 0
                row[i] = (row[i].toInt() + paeth(left, up, upLeft)).toByte()
            }
            else -> throw BadPng("PNG uses unknown row filter $filter.")
        }
    }

    private fun paeth(left: Int, up: Int, upLeft: Int): Int {
        val estimate = left + up - upLeft
        val leftDistance = kotlin.math.abs(estimate - left)
        val upDistance = kotlin.math.abs(estimate - up)
        val upLeftDistance = kotlin.math.abs(estimate - upLeft)
        return when {
            leftDistance <= upDistance && leftDistance <= upLeftDistance -> left
            upDistance <= upLeftDistance -> up
            else -> upLeft
        }
    }

    private fun readFully(stream: java.io.InputStream, buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val count = stream.read(buffer, offset, buffer.size - offset)
            if (count < 0) throw BadPng("PNG row is truncated.")
            offset += count
        }
    }

    private fun colorTypeName(colorType: Int): String? = when (colorType) {
        0 -> "Grayscale"
        2 -> "RGB"
        4 -> "Grayscale + alpha"
        6 -> "RGBA"
        else -> null
    }

    private fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hex = "0123456789abcdef"
        return buildString(digest.size * 2) {
            digest.forEach {
                append(hex[(it.toInt() ushr 4) and 0xf])
                append(hex[it.toInt() and 0xf])
            }
        }
    }

    private fun readUInt32(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xff) shl 24) or
            ((bytes[offset + 1].toLong() and 0xff) shl 16) or
            ((bytes[offset + 2].toLong() and 0xff) shl 8) or
            (bytes[offset + 3].toLong() and 0xff)
}
