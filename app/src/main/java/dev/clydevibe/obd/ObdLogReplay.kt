package dev.clydevibe.obd

/** Parsed, offline OBD CSV recording. Values remain display strings from the original log. */
object ObdLogReplay {
    data class Sample(val timestampMs: Long, val values: Map<String, String>)
    data class Recording(val headers: List<String>, val samples: List<Sample>) {
        val sensorHeaders: List<String> get() = headers.drop(1)
    }

    data class ChartPoint(val label: String, val displayValue: String, val numericValue: Float)

    /** Select a stable default sensor for charting without changing the recorded values. */
    fun defaultChartSensor(recording: Recording): String? =
        recording.sensorHeaders.firstOrNull { it.contains("engine speed", ignoreCase = true) }
            ?: recording.sensorHeaders.firstOrNull()

    /** Extract a numeric chart point from a recorded display value; non-numeric samples are skipped. */
    fun chartPoint(recording: Recording, sensor: String, sampleIndex: Int): ChartPoint? {
        if (sensor !in recording.sensorHeaders) return null
        val sample = recording.samples.getOrNull(sampleIndex) ?: return null
        val display = sample.values[sensor].orEmpty()
        val number = Regex("-?\\\\d+(?:\\\\.\\\\d+)?").find(display)?.value?.toFloatOrNull()
            ?: return null
        return ChartPoint(sensor, display, number)
    }

    fun parse(csv: String): Recording {
        require(csv.length <= 10 * 1024 * 1024) { "The CSV exceeds the 10 MB import limit." }
        val rows = parseRows(csv)
        require(rows.size <= 100_001) { "The CSV exceeds the 100,000-sample replay limit." }
        require(rows.size >= 2) { "The CSV must contain a header and at least one sample." }
        val headers = rows.first().mapIndexed { index, value ->
            value.trim().removePrefix("\uFEFF").ifBlank { if (index == 0) "timestamp_ms" else "Sensor ${index}" }
        }
        require(headers.size >= 2) { "The CSV does not contain any sensor columns." }
        require(headers.drop(1).distinct().size == headers.size - 1) { "Sensor column names must be unique." }
        require(headers.first().equals("timestamp_ms", ignoreCase = true) ||
            headers.first().equals("timestamp", ignoreCase = true)) {
            "The first CSV column must be timestamp_ms or timestamp."
        }
        val samples = rows.drop(1).mapNotNullIndexed { index, row ->
            if (row.all { it.isBlank() }) return@mapNotNullIndexed null
            require(row.size == headers.size) { "CSV row ${index + 2} has ${row.size} columns; expected ${headers.size}." }
            val timestamp = row.first().trim().toLongOrNull()
                ?: throw IllegalArgumentException("CSV row ${index + 2} has an invalid timestamp.")
            val values = headers.drop(1).mapIndexed { column, header -> header to row[column + 1].trim() }.toMap()
            Sample(timestamp, values)
        }
        require(samples.isNotEmpty()) { "The CSV contains no vehicle samples." }
        return Recording(headers, samples)
    }

    /** RFC-4180-style quoted fields, including escaped double quotes and embedded newlines. */
    private fun parseRows(input: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var index = 0
        while (index < input.length) {
            val char = input[index]
            when {
                quoted && char == '"' && input.getOrNull(index + 1) == '"' -> {
                    field.append('"')
                    index++
                }
                char == '"' -> quoted = !quoted
                !quoted && char == ',' -> {
                    row.add(field.toString()); field.setLength(0)
                }
                !quoted && (char == '\n' || char == '\r') -> {
                    row.add(field.toString()); field.setLength(0)
                    if (row.any { it.isNotBlank() }) rows.add(row)
                    row = mutableListOf()
                    if (char == '\r' && input.getOrNull(index + 1) == '\n') index++
                }
                else -> field.append(char)
            }
            index++
        }
        require(!quoted) { "The CSV contains an unterminated quoted field." }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            row.add(field.toString())
            if (row.any { it.isNotBlank() }) rows.add(row)
        }
        return rows
    }

    private inline fun <T, R : Any> Iterable<T>.mapNotNullIndexed(transform: (Int, T) -> R?): List<R> {
        val result = mutableListOf<R>()
        forEachIndexed { index, item -> transform(index, item)?.let(result::add) }
        return result
    }
}
