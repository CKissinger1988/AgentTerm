package dev.clydevibe.obd

import java.util.Locale

/** Standard SAE J1979 response parsing; generic ELM traffic is diagnostic-only. */
object ObdProtocol {
    data class SensorValue(val label: String, val value: String)
    data class SensorDefinition(val pid: String, val label: String)

    /** Scalar Mode 01 PIDs with implemented, standards-based decoders. */
    val liveSensorDefinitions = listOf(
        SensorDefinition("04", "Engine load"),
        SensorDefinition("05", "Coolant temperature"),
        SensorDefinition("06", "Short-term fuel trim · bank 1"),
        SensorDefinition("07", "Long-term fuel trim · bank 1"),
        SensorDefinition("08", "Short-term fuel trim · bank 2"),
        SensorDefinition("09", "Long-term fuel trim · bank 2"),
        SensorDefinition("0A", "Fuel pressure"),
        SensorDefinition("0B", "Intake manifold pressure"),
        SensorDefinition("0C", "Engine speed"),
        SensorDefinition("0D", "Vehicle speed"),
        SensorDefinition("0E", "Timing advance"),
        SensorDefinition("0F", "Intake air temperature"),
        SensorDefinition("10", "Mass air flow"),
        SensorDefinition("11", "Throttle position"),
        SensorDefinition("1F", "Engine run time"),
        SensorDefinition("21", "Distance with MIL on"),
        SensorDefinition("2F", "Fuel tank level"),
        SensorDefinition("33", "Barometric pressure"),
        SensorDefinition("42", "Control module voltage"),
        SensorDefinition("46", "Ambient air temperature"),
        SensorDefinition("5C", "Engine oil temperature"),
        SensorDefinition("5E", "Engine fuel rate"),
    )

    fun parsePid(response: String, pid: String): ByteArray? {
        val normalizedPid = pid.uppercase().filter { it in "0123456789ABCDEF" }
        if (normalizedPid.length != 2) return null
        val marker = "41$normalizedPid"
        val compact = response.uppercase().replace(Regex("[^0-9A-F]"), "")
        val start = compact.indexOf(marker)
        if (start < 0 || compact.length < start + marker.length + 2) return null
        val data = compact.substring(start + marker.length)
        if (data.length < 2 || data.length % 2 != 0) return null
        return runCatching { data.chunked(2).map { it.toInt(16).toByte() }.toByteArray() }.getOrNull()
    }

    fun decodeSensor(pid: String, response: String): SensorValue? =
        decodeSensorBytes(pid, parsePid(response, pid))

    fun decodeFreezeFrameSensor(pid: String, response: String): SensorValue? {
        val payload = parsePidResponse(response, "42", pid) ?: return null
        // Mode 02 includes the freeze-frame number before the PID data bytes.
        return decodeSensorBytes(pid, payload.drop(1).toByteArray())
    }

    private fun decodeSensorBytes(pid: String, bytes: ByteArray?): SensorValue? {
        bytes ?: return null
        val a = bytes.getOrNull(0)?.toInt()?.and(0xFF) ?: return null
        val b = bytes.getOrNull(1)?.toInt()?.and(0xFF)
        val raw16 = if (b == null) null else a * 256 + b
        val percent = { value: Int -> String.format(Locale.US, "%.1f%%", value * 100.0 / 255.0) }
        val trim = String.format(Locale.US, "%.1f%%", (a - 128) * 100.0 / 128.0)
        return when (pid.uppercase()) {
            "04" -> SensorValue("Engine load", percent(a))
            "05" -> SensorValue("Coolant temperature", "${a - 40} °C")
            "06" -> SensorValue("Short-term fuel trim · bank 1", trim)
            "07" -> SensorValue("Long-term fuel trim · bank 1", trim)
            "08" -> SensorValue("Short-term fuel trim · bank 2", trim)
            "09" -> SensorValue("Long-term fuel trim · bank 2", trim)
            "0A" -> SensorValue("Fuel pressure", "${a * 3} kPa")
            "0B" -> SensorValue("Intake manifold pressure", "$a kPa")
            "0C" -> SensorValue("Engine speed", "${(raw16 ?: return null) / 4} rpm")
            "0D" -> SensorValue("Vehicle speed", "$a km/h")
            "0E" -> SensorValue("Timing advance", String.format(Locale.US, "%.1f°", a / 2.0 - 64.0))
            "0F" -> SensorValue("Intake air temperature", "${a - 40} °C")
            "10" -> SensorValue("Mass air flow", String.format(Locale.US, "%.2f g/s", (raw16 ?: return null) / 100.0))
            "11" -> SensorValue("Throttle position", percent(a))
            "1F" -> SensorValue("Engine run time", "${raw16 ?: return null} s")
            "21" -> SensorValue("Distance with MIL on", "${raw16 ?: return null} km")
            "2F" -> SensorValue("Fuel tank level", percent(a))
            "33" -> SensorValue("Barometric pressure", "$a kPa")
            "42" -> SensorValue("Control module voltage", String.format(Locale.US, "%.3f V", (raw16 ?: return null) / 1000.0))
            "46" -> SensorValue("Ambient air temperature", "${a - 40} °C")
            "5C" -> SensorValue("Engine oil temperature", "${a - 40} °C")
            "5E" -> SensorValue("Engine fuel rate", String.format(Locale.US, "%.2f L/h", (raw16 ?: return null) * 0.05))
            else -> null
        }
    }

    private fun parsePidResponse(response: String, modePrefix: String, pid: String): ByteArray? {
        val normalizedPid = pid.uppercase().filter { it in "0123456789ABCDEF" }
        if (normalizedPid.length != 2 || modePrefix.length != 2) return null
        val marker = modePrefix.uppercase() + normalizedPid
        val compact = response.uppercase().replace(Regex("[^0-9A-F]"), "")
        val start = compact.indexOf(marker)
        if (start < 0 || compact.length < start + marker.length + 2) return null
        val data = compact.substring(start + marker.length)
        if (data.length < 2 || data.length % 2 != 0) return null
        return runCatching { data.chunked(2).map { it.toInt(16).toByte() }.toByteArray() }.getOrNull()
    }

    /** Mode 01 PID 00/20/40 bitmap; returns supported PID numbers in ascending order. */
    fun decodeSupportedPids(response: String, basePid: Int = 0): List<Int> {
        require(basePid in setOf(0, 0x20, 0x40, 0x60, 0x80, 0xA0, 0xC0))
        val bytes = parsePidResponse(response, "41", "%02X".format(basePid)) ?: return emptyList()
        if (bytes.size < 4) return emptyList()
        val supported = mutableListOf<Int>()
        for (byteIndex in 0..3) {
            val value = bytes[byteIndex].toInt() and 0xFF
            for (bit in 0..7) {
                if ((value and (1 shl (7 - bit))) != 0) supported += basePid + byteIndex * 8 + bit + 1
            }
        }
        return supported
    }

    fun decodeTroubleCodes(response: String, responsePrefix: String = "43"): List<String> {
        val prefix = responsePrefix.uppercase().filter { it in "0123456789ABCDEF" }
        if (prefix.length != 2) return emptyList()
        val compact = response.uppercase().replace(Regex("[^0-9A-F]"), "")
        val start = compact.indexOf(prefix)
        if (start < 0) return emptyList()
        val payload = compact.substring(start + prefix.length)
        if (payload.length < 4 || payload.length % 4 != 0) return emptyList()
        return payload.chunked(4).mapNotNull { word ->
            val first = word.substring(0, 2).toIntOrNull(16) ?: return@mapNotNull null
            val second = word.substring(2, 4).toIntOrNull(16) ?: return@mapNotNull null
            if (first == 0 && second == 0) return@mapNotNull null
            val family = charArrayOf('P', 'C', 'B', 'U')[(first shr 6) and 0x03]
            "$family${(first shr 4) and 0x03}${first and 0x0F}${(second shr 4) and 0x0F}${second and 0x0F}"
        }.distinct()
    }

    data class ReadinessMonitor(val name: String, val supported: Boolean, val complete: Boolean)
    data class Readiness(
        val malfunctionIndicatorOn: Boolean,
        val storedTroubleCodeCount: Int,
        val monitorBytes: List<Int>,
        val compressionIgnition: Boolean,
        val monitors: List<ReadinessMonitor>,
    )

    fun decodeReadiness(response: String): Readiness? {
        val bytes = parsePid(response, "01") ?: return null
        if (bytes.size < 4) return null
        val first = bytes[0].toInt() and 0xFF
        val supported = bytes[1].toInt() and 0xFF
        val incomplete = bytes[2].toInt() and 0xFF
        val compression = (first and 0x08) != 0
        val names = if (compression) listOf(
            "NMHC catalyst", "NOx/SCR catalyst", null, "Boost pressure",
            "Exhaust gas sensor", "Particulate filter", "EGR / VVT system", null,
        ) else listOf(
            "Catalyst", "Heated catalyst", "Evaporative system", "Secondary air",
            "A/C refrigerant", "Oxygen sensor", "Oxygen sensor heater", "EGR system",
        )
        val monitors = names.mapIndexedNotNull { index, name ->
            if (name == null) null else {
                val mask = 1 shl (7 - index)
                val isSupported = (supported and mask) != 0
                if (!isSupported) null else ReadinessMonitor(name, true, (incomplete and mask) == 0)
            }
        }
        return Readiness(
            malfunctionIndicatorOn = (first and 0x80) != 0,
            storedTroubleCodeCount = first and 0x7F,
            monitorBytes = bytes.drop(1).take(3).map { it.toInt() and 0xFF },
            compressionIgnition = compression,
            monitors = monitors,
        )
    }

    /** Decode the multi-frame Mode 09 PID 02 VIN payload returned by ELM adapters. */
    fun decodeVin(response: String): String? {
        val compact = response.uppercase().replace(Regex("[^0-9A-F]"), "")
        val frames = Regex("4902([0-9A-F]{2})").findAll(compact).toList()
        if (frames.isEmpty()) return null
        val chars = StringBuilder()
        frames.forEachIndexed { index, frame ->
            val end = frames.getOrNull(index + 1)?.range?.first ?: compact.length
            val payload = compact.substring(frame.range.last + 1, end)
            payload.chunked(2).forEach { byte ->
                if (byte.length == 2) {
                    val value = byte.toIntOrNull(16) ?: return@forEach
                    if (value in 0x20..0x7E) chars.append(value.toChar())
                }
            }
        }
        return chars.toString().filter { it.isLetterOrDigit() }.take(17).takeIf { it.length == 17 }
    }

    fun cleanResponse(response: String): String = response
        .replace("SEARCHING...", "", ignoreCase = true)
        .replace("BUS INIT...", "", ignoreCase = true)
        .replace(">", "")
        .trim()
}
