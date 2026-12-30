package dev.clydevibe.obd

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CalibrationRawTableTest {
    @get:Rule val temp = TemporaryFolder()
    private fun image(bytes: ByteArray) = File(temp.root, "image.bin").apply { writeBytes(bytes) }

    @Test fun signedUnsignedAndEndianAreExplicit() {
        val file = image(byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0x12, 0x34))
        val hash = CalibrationFileAnalyzer.inspect(file).sha256
        fun values(encoding: CalibrationRawTable.Encoding, columns: Int) =
            CalibrationRawTable.inspect(file, hash, CalibrationRawTable.Spec(0, 1, columns, encoding)).values.single()
        assertEquals(listOf(255L, 254L, 18L, 52L), values(CalibrationRawTable.Encoding.U8, 4))
        assertEquals(listOf(-1L, -2L, 18L, 52L), values(CalibrationRawTable.Encoding.I8, 4))
        assertEquals(listOf(65534L, 4660L), values(CalibrationRawTable.Encoding.U16_BE, 2))
        assertEquals(listOf(65279L, 13330L), values(CalibrationRawTable.Encoding.U16_LE, 2))
        assertEquals(listOf(-2L, 4660L), values(CalibrationRawTable.Encoding.I16_BE, 2))
        assertEquals(listOf(4294840884L), values(CalibrationRawTable.Encoding.U32_BE, 1))
        assertEquals(listOf(-126412L), values(CalibrationRawTable.Encoding.I32_BE, 1))
    }

    @Test fun digestAndBoundsAndChunkBoundaryAreChecked() {
        val bytes = ByteArray(65540)
        bytes[65535] = 0x12
        bytes[65536] = 0x34
        val file = image(bytes)
        val hash = CalibrationFileAnalyzer.inspect(file).sha256
        val spec = CalibrationRawTable.spec("0xFFFF", "1", "1", CalibrationRawTable.Encoding.U16_BE)!!
        assertEquals(listOf(listOf(4660L)), CalibrationRawTable.inspect(file, hash, spec).values)
        assertNull(CalibrationRawTable.spec("-1", "1", "1", CalibrationRawTable.Encoding.U8))
        assertNull(CalibrationRawTable.spec("0", "33", "1", CalibrationRawTable.Encoding.U8))
        assertNull(CalibrationRawTable.spec("0", "1", "17", CalibrationRawTable.Encoding.U8))
        assertNull(CalibrationRawTable.spec("0xFFFFFFFFFFFFFFFF", "1", "1", CalibrationRawTable.Encoding.U8))
        assertThrows(IllegalArgumentException::class.java) {
            CalibrationRawTable.inspect(file, hash, spec.copy(offset = 65539))
        }
        bytes[0] = 1
        file.writeBytes(bytes)
        assertThrows(IllegalArgumentException::class.java) {
            CalibrationRawTable.inspect(file, hash, spec)
        }
    }
}
