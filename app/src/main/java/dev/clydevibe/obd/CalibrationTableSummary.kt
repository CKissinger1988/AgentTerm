package dev.clydevibe.obd

/** Display summary for exact decoded raw values. No inferred units, limits or map semantics. */
internal object CalibrationTableSummary {
    data class Range(val low: Long, val high: Long) {
        fun fraction(value: Long): Double =
            if (high == low) 0.5 else ((value.toDouble() - low) / (high.toDouble() - low)).coerceIn(0.0, 1.0)
    }

    data class Comparison(val deltas: List<List<Long>>, val changed: Int, val total: Int, val range: Range)

    fun range(values: List<List<Long>>): Range {
        require(values.size in 1..32 && values.first().size in 1..16 && values.all { it.size == values.first().size })
        return Range(values.minOf { it.minOrNull()!! }, values.maxOf { it.maxOrNull()!! })
    }

    fun compare(original: CalibrationRawTable.Table, modified: CalibrationRawTable.Table): Comparison {
        require(original.spec == modified.spec)
        require(original.values.size == original.spec.rows && modified.values.size == original.spec.rows)
        require(original.values.all { it.size == original.spec.columns } && modified.values.all { it.size == original.spec.columns })
        val deltas = original.values.zip(modified.values).map { (a, b) ->
            a.zip(b).map { (old, new) -> Math.subtractExact(new, old) }
        }
        return Comparison(deltas, deltas.sumOf { row -> row.count { it != 0L } },
            original.spec.rows * original.spec.columns, range(deltas))
    }
}
