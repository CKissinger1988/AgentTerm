package dev.clydevibe.obd

import org.junit.Assert.*
import org.junit.Test

class CalibrationLayoutStoreTest {
    private val a = CalibrationLayoutStore.Image("a".repeat(64), 1024)
    private val b = CalibrationLayoutStore.Image("b".repeat(64), 1024)
    private val spec = CalibrationRawTable.Spec(16, 4, 4, CalibrationRawTable.Encoding.U16_LE)
    private val row = CalibrationLayoutStore.Definition("Owner layout", a, null, spec)

    @Test fun exactBindingAndRoundTrip() {
        val pair = row.copy(comparison = b)
        val rows = listOf(row, pair)
        assertEquals(rows, CalibrationLayoutStore.decode(CalibrationLayoutStore.encode(rows)))
        assertEquals(listOf(row), CalibrationLayoutStore.matching(rows, a, null))
        assertEquals(listOf(pair), CalibrationLayoutStore.matching(rows, a, b))
        assertTrue(CalibrationLayoutStore.matching(rows, b, a).isEmpty())
        assertTrue(CalibrationLayoutStore.matching(rows, a.copy(size = 2048), null).isEmpty())
    }

    @Test fun rejectsOutOfBoundsDuplicateAndMalformedRecords() {
        assertFalse(CalibrationLayoutStore.valid(row.copy(image = a.copy(size = 40))))
        assertFalse(CalibrationLayoutStore.valid(row.copy(comparison = b.copy(size = 40))))
        assertNull(CalibrationLayoutStore.add(listOf(row), row))
        assertNull(CalibrationLayoutStore.decode("not json"))
        assertNull(CalibrationLayoutStore.decode(CalibrationLayoutStore.encode(listOf(row)).replace("\"rows\":4", "\"rows\":99")))
    }
}
