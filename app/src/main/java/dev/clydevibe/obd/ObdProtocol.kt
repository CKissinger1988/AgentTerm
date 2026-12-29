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

    fun decodeTroubleCodes(response: String): List<String> {
        val compact = response.uppercase().replace(Regex("[^0-9A-F]"), "")
        val start = compact.indexOf("43")
        if (start < 0) return emptyList()
        val payload = compact.substring(start + 2)
        if (payload.length < 4 || payload.length % 4 != 0) return emptyList()
        return payload.chunked(4).mapNotNull { word ->
            val first = word.substring(0, 2).toIntOrNull(16) ?: return@mapNotNull null
            val second = word.substring(2, 4).toIntOrNull(16) ?: return@mapNotNull null
            if (first == 0 && second == 0) return@mapNotNull null
            val family = charArrayOf('P', 'C', 'B', 'U')[(first shr 6) and 0x03]
            "$family${(first shr 4) and 0x03}${first and 0x0F}${(second shr 4) and 0x0F}${second and 0x0F}"
        }.distinct()
    }

    fun cleanResponse(response: String): String = response
        .replace("SEARCHING...", "", ignoreCase = true)
        .replace("BUS INIT...", "", ignoreCase = true)
        .replace(">", "")
        .trim()
}
