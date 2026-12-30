package dev.clydevibe.obd

import java.util.Locale

/** User-defined, read-only SAE J1979 Mode 22 PID decoding. No write services are exposed. */
internal object CustomPidSupport {
    data class Definition(
        val name: String,
        val pid: String,
        val byteCount: Int,
        val signed: Boolean = false,
        val scale: Double = 1.0,
        val offset: Double = 0.0,
        val units: String = "",
        val minValue: Double? = null,
        val maxValue: Double? = null,
    )

    fun validate(definition: Definition) {
        require(definition.name == definition.name.trim() && definition.name.length in 1..40 &&
            definition.name.none { it.isISOControl() }) { "PID name must be 1–40 printable characters." }
        require(definition.pid.matches(Regex("[0-9A-Fa-f]{4}"))) { "Mode 22 PID must be exactly four hexadecimal digits." }
        require(definition.byteCount in 1..4) { "Response data length must be 1–4 bytes." }
        require(definition.scale.isFinite() && definition.scale != 0.0) { "Scale must be a finite, non-zero number." }
        require(definition.offset.isFinite()) { "Offset must be finite." }
        require(definition.units.length <= 12 && definition.units.none { it.isISOControl() }) {
            "Units must be 0–12 printable characters."
        }
        require(definition.minValue == null || definition.minValue.isFinite()) { "Minimum value must be finite." }
        require(definition.maxValue == null || definition.maxValue.isFinite()) { "Maximum value must be finite." }
        require(definition.minValue == null || definition.maxValue == null || definition.minValue <= definition.maxValue) {
            "Minimum value cannot exceed maximum value."
        }
    }

    fun decode(definition: Definition, response: String): ObdProtocol.SensorValue? {
        validate(definition)
        val pid = definition.pid.uppercase(Locale.US)
        val compact = response.uppercase(Locale.US).replace(Regex("[^0-9A-F]"), "")
        val marker = "62$pid"
        val matches = Regex(Regex.escape(marker)).findAll(compact).toList()
        // Multiple ECUs may report the same manufacturer PID with different scaling.
        // Refuse an ambiguous value rather than silently selecting the first ECU.
        if (matches.size != 1) return null
        val start = matches.single().range.first
        val dataStart = start + marker.length
        val byteLength = definition.byteCount * 2
        if (compact.length < dataStart + byteLength) return null
        val data = compact.substring(dataStart, dataStart + byteLength)
        val unsigned = runCatching {
            data.chunked(2).fold(0L) { value, hex -> (value shl 8) or hex.toLong(16) }
        }.getOrNull() ?: return null
        val bits = definition.byteCount * 8
        val raw = if (definition.signed && (unsigned and (1L shl (bits - 1))) != 0L) {
            unsigned - (1L shl bits)
        } else unsigned
        val value = raw.toDouble() * definition.scale + definition.offset
        if (!value.isFinite()) return null
        if (definition.minValue != null && value < definition.minValue) return null
        if (definition.maxValue != null && value > definition.maxValue) return null
        val formatted = String.format(
            Locale.US,
            "%.3f%s",
            value,
            if (definition.units.isBlank()) "" else " " + definition.units,
        )
        return ObdProtocol.SensorValue(definition.name, formatted)
    }
}
