package dev.clydevibe.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomPidSupportTest {
    @Test fun decodesUnsignedBigEndianMode22ValuesWithScaleAndOffset() {
        val definition = CustomPidSupport.Definition(
            name = "Transmission temperature", pid = "F190", byteCount = 2,
            scale = 0.1, offset = -40.0, units = "°C",
        )
        val result = CustomPidSupport.decode(definition, "7E8 04 62 F190 01 F4")
        assertEquals("Transmission temperature", result?.label)
        assertEquals("10.000 °C", result?.value)
    }

    @Test fun decodesSignedTwoComplementValues() {
        val definition = CustomPidSupport.Definition(
            name = "Line pressure", pid = "1234", byteCount = 1,
            signed = true, scale = 0.5, units = "bar",
        )
        assertEquals("-1.000 bar", CustomPidSupport.decode(definition, "62 12 34 FE")?.value)
    }

    @Test fun enforcesOptionalEngineeringBounds() {
        val definition = CustomPidSupport.Definition(
            name = "Coolant", pid = "F190", byteCount = 1, units = "°C",
            offset = -40.0, minValue = -40.0, maxValue = 214.0,
        )
        assertNull(CustomPidSupport.decode(definition, "62F190FF"))
        assertEquals("0.000 °C", CustomPidSupport.decode(definition, "62F19028")?.value)
    }

    @Test fun rejectsAmbiguousRepliesFromMultipleEcus() {
        val definition = CustomPidSupport.Definition("Transmission temperature", "F190", 2)
        assertNull(CustomPidSupport.decode(definition, "7E8 04 62 F190 01 F4 7E9 04 62 F190 01 F5"))
    }

    @Test fun ignoresWrongPidAndTruncatedResponses() {
        val definition = CustomPidSupport.Definition("Test", "F190", 2)
        assertNull(CustomPidSupport.decode(definition, "62F1910102"))
        assertNull(CustomPidSupport.decode(definition, "62F19001"))
    }

    @Test fun rejectsInvalidPidsLengthsAndNonFiniteScales() {
        assertThrows(IllegalArgumentException::class.java) {
            CustomPidSupport.validate(CustomPidSupport.Definition("Bad", "F19", 2))
        }
        assertThrows(IllegalArgumentException::class.java) {
            CustomPidSupport.validate(CustomPidSupport.Definition("Bad", "F190", 5))
        }
        assertThrows(IllegalArgumentException::class.java) {
            CustomPidSupport.validate(CustomPidSupport.Definition("Bad", "F190", 2, scale = Double.NaN))
        }
        assertThrows(IllegalArgumentException::class.java) {
            CustomPidSupport.validate(CustomPidSupport.Definition("Bad\u0000Name", "F190", 2))
        }
    }
}
