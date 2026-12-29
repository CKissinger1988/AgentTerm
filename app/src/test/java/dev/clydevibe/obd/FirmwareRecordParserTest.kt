package dev.clydevibe.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FirmwareRecordParserTest {
    @Test fun validatesIntelHexAddressRecordsAndEntryPoint() {
        val file = firmwareFile(
            intelRecord(0, 0x04, 0x00, 0x10),
            intelRecord(0x10, 0x00, 0xAA, 0xBB, 0xCC),
            intelRecord(0, 0x05, 0x00, 0x10, 0x00, 0x10),
            intelRecord(0, 0x01),
        )
        try {
            val result = FirmwareRecordParser.parse(file)
            assertNotNull(result)
            assertTrue(result!!.valid)
            assertEquals("Intel HEX", result.format)
            assertEquals(4, result.recordCount)
            assertEquals(3L, result.dataBytes)
            assertEquals(1, result.segmentCount)
            assertEquals(0x00100010L, result.startAddress)
            assertEquals(0x00100012L, result.endAddress)
            assertEquals(0x00100010L, result.entryPoint)
        } finally { file.delete() }
    }

    @Test fun rejectsIntelHexChecksumErrorsAndMissingEof() {
        val bad = intelRecord(0x100, 0x00, 0x01, 0x02).dropLast(1) + "0"
        val checksumFile = firmwareFile(bad, intelRecord(0, 0x01))
        val missingEof = firmwareFile(intelRecord(0x100, 0x00, 0x01))
        try {
            val checksum = FirmwareRecordParser.parse(checksumFile)!!
            assertFalse(checksum.valid)
            assertTrue(checksum.error.orEmpty().contains("checksum"))
            val eof = FirmwareRecordParser.parse(missingEof)!!
            assertFalse(eof.valid)
            assertTrue(eof.error.orEmpty().contains("termination"))
        } finally { checksumFile.delete(); missingEof.delete() }
    }

    @Test fun detectsOverlappingIntelHexDataRanges() {
        val file = firmwareFile(
            intelRecord(0x100, 0x00, 1, 2),
            intelRecord(0x101, 0x00, 3, 4),
            intelRecord(0, 0x01),
        )
        try {
            val result = FirmwareRecordParser.parse(file)!!
            assertFalse(result.valid)
            assertEquals(1L, result.overlapBytes)
            assertEquals(1, result.segmentCount)
        } finally { file.delete() }
    }

    @Test fun validatesMotorolaSRecordDataCountAndEntryPoint() {
        val file = firmwareFile(
            sRecord('0', 0, 2),
            sRecord('1', 0x1000, 2, 0x10, 0x20),
            sRecord('5', 1, 2),
            sRecord('9', 0x1000, 2),
        )
        try {
            val result = FirmwareRecordParser.parse(file)
            assertNotNull(result)
            assertTrue(result!!.valid)
            assertEquals("Motorola S-record", result.format)
            assertEquals(4, result.recordCount)
            assertEquals(2L, result.dataBytes)
            assertEquals(1, result.segmentCount)
            assertEquals(0x1000L, result.startAddress)
            assertEquals(0x1001L, result.endAddress)
            assertEquals(0x1000L, result.entryPoint)
        } finally { file.delete() }
    }

    @Test fun rejectsSRecordChecksumAndRecordCountMismatch() {
        val badChecksum = sRecord('1', 0x1000, 2, 0xAA).dropLast(1) + "0"
        val checksumFile = firmwareFile(badChecksum, sRecord('9', 0x1000, 2))
        val countFile = firmwareFile(
            sRecord('1', 0x1000, 2, 0xAA),
            sRecord('5', 2, 2),
            sRecord('9', 0x1000, 2),
        )
        try {
            val checksum = FirmwareRecordParser.parse(checksumFile)!!
            assertFalse(checksum.valid)
            assertTrue(checksum.error.orEmpty().contains("checksum"))
            val count = FirmwareRecordParser.parse(countFile)!!
            assertFalse(count.valid)
            assertTrue(count.error.orEmpty().contains("count record"))
        } finally { checksumFile.delete(); countFile.delete() }
    }

    @Test fun ignoresRawBinaryAndRejectsRecordsAfterTermination() {
        val raw = File.createTempFile("firmware-raw", ".bin")
        val trailing = firmwareFile(intelRecord(0, 0x01), intelRecord(0x100, 0x00, 1))
        try {
            raw.writeBytes(byteArrayOf(0x01, 0x02, 0x03))
            assertNull(FirmwareRecordParser.parse(raw))
            val result = FirmwareRecordParser.parse(trailing)!!
            assertFalse(result.valid)
            assertTrue(result.error.orEmpty().contains("after the termination"))
        } finally { raw.delete(); trailing.delete() }
    }

    private fun firmwareFile(vararg lines: String): File =
        File.createTempFile("firmware-records", ".txt").apply { writeText(lines.joinToString("\n")) }

    private fun intelRecord(address: Int, type: Int, vararg data: Int): String {
        val bytes = listOf(data.size, (address shr 8) and 0xFF, address and 0xFF, type) + data.toList()
        val checksum = (-bytes.sum()) and 0xFF
        return ":" + (bytes + checksum).joinToString("") { "%02X".format(it) }
    }

    private fun sRecord(type: Char, address: Int, addressBytes: Int, vararg data: Int): String {
        val addressPart = (addressBytes - 1 downTo 0).map { shift ->
            (address shr (shift * 8)) and 0xFF
        }
        val count = addressBytes + data.size + 1
        val bytes = listOf(count) + addressPart + data.toList()
        val checksum = (bytes.sum().inv()) and 0xFF
        return "S$type" + (bytes + checksum).joinToString("") { "%02X".format(it) }
    }
}
