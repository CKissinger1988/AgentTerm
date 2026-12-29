package dev.clydevibe.obd

/** Standard SAE J1979 response parsing; generic ELM traffic is diagnostic-only. */
object ObdProtocol {
    data class SensorValue(val label: String, val value: String)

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

    fun decodeSensor(pid: String, response: String): SensorValue? {
        val bytes = parsePid(response, pid) ?: return null
        val a = bytes.getOrNull(0)?.toInt()?.and(0xFF) ?: return null
        return when (pid.uppercase()) {
            "04" -> SensorValue("Engine load", "${"%.1f".format(java.util.Locale.US, a * 100.0 / 255.0)}%")
            "05" -> SensorValue("Coolant temperature", "${a - 40} °C")
            "0B" -> SensorValue("Intake manifold pressure", "$a kPa")
            "0C" -> {
                val b = bytes.getOrNull(1)?.toInt()?.and(0xFF) ?: return null
                SensorValue("Engine speed", "${(a * 256 + b) / 4} rpm")
            }
            "0D" -> SensorValue("Vehicle speed", "$a km/h")
            "0F" -> SensorValue("Intake air temperature", "${a - 40} °C")
            "11" -> SensorValue("Throttle position", "${"%.1f".format(java.util.Locale.US, a * 100.0 / 255.0)}%")
            else -> null
        }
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

    data class Readiness(val malfunctionIndicatorOn: Boolean, val storedTroubleCodeCount: Int, val monitorBytes: List<Int>)

    fun decodeReadiness(response: String): Readiness? {
        val bytes = parsePid(response, "01") ?: return null
        if (bytes.size < 4) return null
        val first = bytes[0].toInt() and 0xFF
        return Readiness(
            malfunctionIndicatorOn = (first and 0x80) != 0,
            storedTroubleCodeCount = first and 0x7F,
            monitorBytes = bytes.drop(1).take(3).map { it.toInt() and 0xFF },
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
