package dev.clydevibe.ui

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.Deflater
import org.junit.Assert.*
import org.junit.Test

class ScreenshotContentVerifierTest {
    private fun chunk(type: String, data: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        output.write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(data.size).array())
        output.write(type.toByteArray(Charsets.US_ASCII))
        output.write(data)
        val crc = CRC32()
        crc.update(type.toByteArray(Charsets.US_ASCII))
        crc.update(data)
        output.write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(crc.value.toInt()).array())
        return output.toByteArray()
    }

    private fun png(
        width: Int,
        height: Int,
        colorType: Int,
        rows: List<ByteArray>,
        filter: Int = 0,
        interlace: Int = 0,
    ): ByteArray {
        val ihdr = ByteBuffer.allocate(13).order(ByteOrder.BIG_ENDIAN)
            .putInt(width).putInt(height).put(8).put(colorType.toByte()).put(0).put(0).put(interlace.toByte())
            .array()
        val raw = ByteArrayOutputStream()
        rows.forEach { row ->
            raw.write(filter)
            raw.write(row)
        }
        val deflater = Deflater()
        deflater.setInput(raw.toByteArray())
        deflater.finish()
        val compressed = ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        while (!deflater.finished()) {
            val count = deflater.deflate(buffer)
            compressed.write(buffer, 0, count)
        }
        deflater.end()
        val output = ByteArrayOutputStream()
        output.write(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a))
        output.write(chunk("IHDR", ihdr))
        output.write(chunk("IDAT", compressed.toByteArray()))
        output.write(chunk("IEND", ByteArray(0)))
        return output.toByteArray()
    }

    @Test fun verifiesVariedRgbaScreenshotContentAndDigest() {
        val bytes = png(2, 2, 6, listOf(
            byteArrayOf(255.toByte(), 0, 0, 255.toByte(), 0, 255.toByte(), 0, 255.toByte()),
            byteArrayOf(0, 0, 255.toByte(), 255.toByte(), 255.toByte(), 255.toByte(), 255.toByte(), 255.toByte()),
        ))
        val result = ScreenshotContentVerifier.verifyBytes(bytes)
        assertEquals(ScreenshotContentVerifier.Status.CONTENT, result.status)
        assertEquals(2, result.width)
        assertEquals(2, result.height)
        assertEquals("RGBA · 8-bit", result.format)
        assertEquals(4, result.sampledPixels)
        assertEquals(4, result.distinctSampledColors)
        assertEquals(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }, result.sha256)
        assertTrue(result.detail.contains("Non-uniform image content"))
        val report = ScreenshotContentVerifier.format(result)
        assertTrue(report.contains("Screenshot content verification: Image content present"))
        assertTrue(report.contains("Dimensions: 2 × 2"))
        assertTrue(report.contains("does not perform OCR"))
        assertTrue(report.contains("establish UI, smoke-test or hardware acceptance"))
    }

    @Test fun reportsUniformImageAsBlankWithoutClaimingFailure() {
        val bytes = png(3, 2, 2, listOf(
            ByteArray(9) { 0x10 },
            ByteArray(9) { 0x10 },
        ))
        val result = ScreenshotContentVerifier.verifyBytes(bytes)
        assertEquals(ScreenshotContentVerifier.Status.BLANK, result.status)
        assertEquals(1, result.distinctSampledColors)
        assertEquals(16, result.minLuminance)
        assertEquals(16, result.maxLuminance)
        assertTrue(result.detail.contains("blank screen, screen-off capture or flat-color screen"))
        assertTrue(ScreenshotContentVerifier.format(result).contains("Uniform or blank image"))
    }

    @Test fun supportsGrayscaleAndRowFilters() {
        val gray = ScreenshotContentVerifier.verifyBytes(png(2, 1, 0, listOf(byteArrayOf(0, 255.toByte()))))
        assertEquals(ScreenshotContentVerifier.Status.CONTENT, gray.status)
        assertEquals("Grayscale · 8-bit", gray.format)
        assertEquals(2, gray.distinctSampledColors)

        // RGBA row after Sub filter: desired [10,20,30,40,50,60,70,80] encoded as left differences.
        val subEncoded = byteArrayOf(10, 20, 30, 40, 10, 10, 10, 10)
        val sub = ScreenshotContentVerifier.verifyBytes(png(2, 1, 6, listOf(subEncoded), filter = 1))
        assertEquals(ScreenshotContentVerifier.Status.CONTENT, sub.status)
        assertEquals(2, sub.distinctSampledColors)
    }

    @Test fun rejectsCorruptTruncatedAndOversizedFiles() {
        val valid = png(2, 2, 6, listOf(
            byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8),
            byteArrayOf(9, 10, 11, 12, 13, 14, 15, 16),
        ))
        val badCrc = valid.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0x01).toByte() }
        assertEquals(ScreenshotContentVerifier.Status.INVALID,
            ScreenshotContentVerifier.verifyBytes(badCrc).status)
        val truncated = valid.copyOf(valid.size - 7)
        assertEquals(ScreenshotContentVerifier.Status.INVALID,
            ScreenshotContentVerifier.verifyBytes(truncated).status)
        assertEquals(ScreenshotContentVerifier.Status.INVALID,
            ScreenshotContentVerifier.verifyBytes("not a png".toByteArray()).status)
        assertEquals(ScreenshotContentVerifier.Status.INVALID,
            ScreenshotContentVerifier.verifyBytes(valid, maxBytes = 10).status)
    }

    @Test fun rejectsUnsupportedInterlacedAndOversizedDimensions() {
        val interlaced = png(1, 1, 2, listOf(byteArrayOf(1, 2, 3)), interlace = 1)
        val unsupported = ScreenshotContentVerifier.verifyBytes(interlaced)
        assertEquals(ScreenshotContentVerifier.Status.UNSUPPORTED, unsupported.status)
        assertTrue(unsupported.detail.contains("non-interlaced 8-bit"))

        val huge = png(9000, 1, 2, emptyList())
        val invalid = ScreenshotContentVerifier.verifyBytes(huge)
        assertEquals(ScreenshotContentVerifier.Status.INVALID, invalid.status)
        assertTrue(invalid.detail.contains("dimensions are outside the inspection limit"))
    }

    @Test fun readsRealFileAndComputesStableDigest() {
        val temp = java.nio.file.Files.createTempFile("screenshot-test", ".png").toFile()
        try {
            val bytes = png(2, 1, 2, listOf(byteArrayOf(10, 20, 30, 40, 50, 60)))
            temp.writeBytes(bytes)
            val first = ScreenshotContentVerifier.verify(temp)
            val second = ScreenshotContentVerifier.verify(temp)
            assertEquals(ScreenshotContentVerifier.Status.CONTENT, first.status)
            assertEquals(first.sha256, second.sha256)
            assertEquals(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }, first.sha256)
        } finally {
            temp.delete()
        }
    }
    @Test fun rejectsLinkedAndOversizedCaptureFilesBeforeReading() {
        val root = java.nio.file.Files.createTempDirectory("screenshot-bounds")
        try {
            val actual = root.resolve("capture.png")
            java.nio.file.Files.write(actual, ByteArray(16))
            val linked = root.resolve("linked.png")
            java.nio.file.Files.createSymbolicLink(linked, actual)
            assertEquals(ScreenshotContentVerifier.Status.INVALID, ScreenshotContentVerifier.verify(linked.toFile()).status)
            assertNull(ScreenshotContentVerifier.verify(linked.toFile()).sha256)
            assertNull(ScreenshotContentVerifier.verify(actual.toFile(), maxBytes = 8).sha256)
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
