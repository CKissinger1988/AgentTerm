package dev.clydevibe.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CalibrationFileAnalyzerTest {
    @Test fun inspectsSha256AndHeader() {
        val file = File.createTempFile("calibration", ".bin")
        try {
            file.writeBytes(byteArrayOf(0x41, 0x42, 0x00, 0x7F))
            val info = CalibrationFileAnalyzer.inspect(file)
            assertEquals(4L, info.sizeBytes)
            assertEquals("41 42 00 7F", info.headerHex)
            assertEquals("AB..", info.printableHeader)
            assertEquals("e0900bff160ce0a5bdeb7615e705fa1696b2dff89846621f1f82f1b281b3e857", info.sha256)
            assertEquals(64, info.sha256.length)
        } finally { file.delete() }
    }

    @Test fun comparesIdenticalImages() {
        val a = File.createTempFile("cal-a", ".bin")
        val b = File.createTempFile("cal-b", ".bin")
        try {
            a.writeBytes(byteArrayOf(1, 2, 3, 4))
            b.writeBytes(byteArrayOf(1, 2, 3, 4))
            val result = CalibrationFileAnalyzer.compare(a, b)
            assertTrue(result.identical)
            assertEquals(0L, result.differentByteCount)
            assertNull(result.firstDifferenceOffset)
        } finally { a.delete(); b.delete() }
    }

    @Test fun findsByteAndLengthDifferences() {
        val a = File.createTempFile("cal-a", ".bin")
        val b = File.createTempFile("cal-b", ".bin")
        try {
            a.writeBytes(byteArrayOf(1, 2, 3, 4))
            b.writeBytes(byteArrayOf(1, 9, 3))
            val result = CalibrationFileAnalyzer.compare(a, b)
            assertFalse(result.identical)
            assertEquals(2L, result.differentByteCount)
            assertEquals(1L, result.firstDifferenceOffset)
        } finally { a.delete(); b.delete() }
    }
}
