package dev.clydevibe.obd

import org.junit.Assert.*
import org.junit.Test

class CalibrationTableSummaryTest {
    @Test fun fullUnsigned32BitDeltaDoesNotOverflow() {
        val spec = CalibrationRawTable.Spec(0, 1, 3, CalibrationRawTable.Encoding.U32_LE)
        val a = CalibrationRawTable.Table(spec, "a".repeat(64), listOf(listOf(0L, 4294967295L, 5L)))
        val b = CalibrationRawTable.Table(spec, "b".repeat(64), listOf(listOf(4294967295L, 0L, 5L)))
        val comparison = CalibrationTableSummary.compare(a, b)
        assertEquals(listOf(listOf(4294967295L, -4294967295L, 0L)), comparison.deltas)
        assertEquals(2, comparison.changed)
        assertEquals(3, comparison.total)
        assertEquals(0.0, comparison.range.fraction(-4294967295L), 0.0)
        assertEquals(1.0, comparison.range.fraction(4294967295L), 0.0)
    }

    @Test fun constantRangeHasNeutralIntensityAndLayoutMismatchFails() {
        val values = listOf(listOf(-1L, -1L))
        assertEquals(0.5, CalibrationTableSummary.range(values).fraction(-1L), 0.0)
        val spec = CalibrationRawTable.Spec(0, 1, 2, CalibrationRawTable.Encoding.I16_BE)
        val a = CalibrationRawTable.Table(spec, "a".repeat(64), values)
        assertTrue(runCatching {
            CalibrationTableSummary.compare(a, a.copy(spec = spec.copy(offset = 2)))
        }.isFailure)
    }
}
