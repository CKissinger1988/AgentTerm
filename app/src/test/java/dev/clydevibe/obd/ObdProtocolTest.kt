package dev.clydevibe.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ObdProtocolTest {
    @Test fun discoversSupportedPidsFromBitmap() {
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8), ObdProtocol.decodeSupportedPids("41 00 FF 00 00 00"))
        assertEquals(listOf(33, 34), ObdProtocol.decodeSupportedPids("41 20 C0 00 00 00", 0x20))
    }
    @Test fun decodesFreezeFrameSensorAfterFrameNumber() {
        assertEquals("1726 rpm", ObdProtocol.decodeFreezeFrameSensor("0C", "42 0C 00 1A F8")?.value)
    }
    @Test fun parsesEngineSpeed() {
        assertEquals("1726 rpm", ObdProtocol.decodeSensor("0C", "41 0C 1A F8")?.value)
    }
    @Test fun parsesTemperatureAndSpeed() {
        assertEquals("50 °C", ObdProtocol.decodeSensor("05", "41055A")?.value)
        assertEquals("88 km/h", ObdProtocol.decodeSensor("0D", "410D58")?.value)
    }
    @Test fun parsesThrottlePercentage() {
        assertEquals("50.2%", ObdProtocol.decodeSensor("11", "411180")?.value)
    }
    @Test fun rejectsMissingPid() {
        assertNull(ObdProtocol.decodeSensor("0C", "NO DATA"))
    }
    @Test fun decodesTroubleCodesAndSkipsPadding() {
        assertEquals(listOf("P0133", "P0301"), ObdProtocol.decodeTroubleCodes("43 01 33 03 01 00 00"))
    }
    @Test fun supportsOtherDtcFamilies() {
        assertEquals(listOf("C1234", "B0001", "U0100"), ObdProtocol.decodeTroubleCodes("43 52 34 80 01 C1 00"))
    }
    @Test fun parsesPendingAndPermanentTroubleCodes() {
        assertEquals(listOf("P0133"), ObdProtocol.decodeTroubleCodes("47 01 33 00 00", "47"))
        assertEquals(listOf("P0301"), ObdProtocol.decodeTroubleCodes("4A 03 01 00 00", "4A"))
    }
    @Test fun decodesMalfunctionIndicatorAndStoredCodeCount() {
        val status = ObdProtocol.decodeReadiness("41 01 81 E0 80 00")
        assertEquals(true, status?.malfunctionIndicatorOn)
        assertEquals(1, status?.storedTroubleCodeCount)
        assertEquals(listOf(0xE0, 0x80, 0x00), status?.monitorBytes)
        assertEquals(false, status?.compressionIgnition)
        assertEquals(listOf("Catalyst", "Heated catalyst", "Evaporative system"), status?.monitors?.map { it.name })
        assertEquals(false, status?.monitors?.firstOrNull()?.complete)
        assertEquals(true, status?.monitors?.getOrNull(1)?.complete)
    }
    @Test fun decodesCompressionIgnitionReadinessMonitors() {
        val status = ObdProtocol.decodeReadiness("41 01 08 D0 80 00")
        assertEquals(true, status?.compressionIgnition)
        assertEquals(listOf("NMHC catalyst", "NOx/SCR catalyst", "Boost pressure"), status?.monitors?.map { it.name })
        assertEquals(false, status?.monitors?.firstOrNull()?.complete)
        assertEquals(true, status?.monitors?.lastOrNull()?.complete)
    }
    @Test fun decodesVehicleIdentificationNumber() {
        assertEquals("1HGCM82633A004352", ObdProtocol.decodeVin("49 02 01 31 48 47 43 4D 38 32 36 33 33 41 30 30 34 33 35 32"))
    }
    @Test fun decodesFuelTrimAndPressureSensors() {
        assertEquals("0.0%", ObdProtocol.decodeSensor("06", "410680")?.value)
        assertEquals("384 kPa", ObdProtocol.decodeSensor("0A", "410A80")?.value)
    }
    @Test fun decodesMassAirFlowAndTimingAdvance() {
        assertEquals("8.00 g/s", ObdProtocol.decodeSensor("10", "41100320")?.value)
        assertEquals("0.0°", ObdProtocol.decodeSensor("0E", "410E80")?.value)
    }
    @Test fun decodesRuntimeFuelLevelAndVoltage() {
        assertEquals("258 s", ObdProtocol.decodeSensor("1F", "411F0102")?.value)
        assertEquals("50.2%", ObdProtocol.decodeSensor("2F", "412F80")?.value)
        assertEquals("14.000 V", ObdProtocol.decodeSensor("42", "414236B0")?.value)
    }
    @Test fun decodesTemperatureAndFuelRateSensors() {
        assertEquals("60 °C", ObdProtocol.decodeSensor("5C", "415C64")?.value)
        assertEquals("10.00 L/h", ObdProtocol.decodeSensor("5E", "415E00C8")?.value)
    }
    @Test fun liveSensorCatalogueContainsOnlyImplementedPids() {
        assertEquals(listOf("04", "05", "06", "07", "08", "09", "0A", "0B", "0C", "0D", "0E", "0F", "10", "11", "1F", "21", "2F", "33", "42", "46", "5C", "5E"),
            ObdProtocol.liveSensorDefinitions.map { it.pid })
    }


    @Test fun parsesRecordedCsvWithQuotedSensorLabelsAndValues() {
        val recording = ObdLogReplay.parse(
            """timestamp_ms,"Engine speed","Coolant, temperature"
1000,"1726 rpm","50 °C"
1500,"1800 rpm","51 °C"
""".trimIndent()
        )
        assertEquals(listOf("Engine speed", "Coolant, temperature"), recording.sensorHeaders)
        assertEquals(2, recording.samples.size)
        assertEquals(1000L, recording.samples.first().timestampMs)
        assertEquals("1726 rpm", recording.samples.first().values["Engine speed"])
    }

    @Test fun rejectsInvalidObdCsvHeadersAndRows() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            ObdLogReplay.parse("time,rpm\n1000,800\n")
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            ObdLogReplay.parse("timestamp_ms,rpm\nnot-a-time,800\n")
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            ObdLogReplay.parse("timestamp_ms,rpm\n1000\n")
        }
    }

    @Test fun parsesEscapedQuotesAndSkipsBlankCsvRows() {
        val recording = ObdLogReplay.parse(
            """timestamp_ms,note
1000,"ECU says ""ready"" now"
""".trimIndent()
        )
        assertEquals("ECU says \"ready\" now", recording.samples.single().values["note"])
    }

    @Test fun selectsEngineSpeedAsDefaultReplayChartSensor() {
        val recording = ObdLogReplay.parse(
            "timestamp_ms,Coolant temperature,Engine speed\\n1000,50 °C,1726 rpm\\n"
        )
        assertEquals("Engine speed", ObdLogReplay.defaultChartSensor(recording))
    }

    @Test fun fallsBackToFirstReplaySensorWhenEngineSpeedIsMissing() {
        val recording = ObdLogReplay.parse(
            "timestamp_ms,Coolant temperature,Throttle position\\n1000,50 °C,50.2%\\n"
        )
        assertEquals("Coolant temperature", ObdLogReplay.defaultChartSensor(recording))
    }

    @Test fun extractsSignedAndDecimalReplayChartValues() {
        val recording = ObdLogReplay.parse(
            "timestamp_ms,Fuel trim,Voltage\\n1000,-12.5%,14.000 V\\n"
        )
        assertEquals(-12.5f, ObdLogReplay.chartPoint(recording, "Fuel trim", 0)?.numericValue)
        assertEquals(14.0f, ObdLogReplay.chartPoint(recording, "Voltage", 0)?.numericValue)
    }

    @Test fun skipsMissingNonNumericAndOutOfRangeReplayChartValues() {
        val recording = ObdLogReplay.parse(
            "timestamp_ms,Engine speed\\n1000,NO DATA\\n"
        )
        assertNull(ObdLogReplay.chartPoint(recording, "Engine speed", 0))
        assertNull(ObdLogReplay.chartPoint(recording, "Engine speed", 1))
        assertNull(ObdLogReplay.chartPoint(recording, "Unknown sensor", 0))
    }

}
