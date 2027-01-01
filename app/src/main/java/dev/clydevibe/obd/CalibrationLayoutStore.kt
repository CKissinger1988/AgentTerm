package dev.clydevibe.obd

import org.json.JSONArray
import org.json.JSONObject

/** Owner-defined raw layouts, scoped to exact imported file identities; no ECU addresses or inferred maps. */
internal object CalibrationLayoutStore {
    const val LIMIT = 32
    data class Image(val sha256: String, val size: Long)
    data class Definition(val name: String, val image: Image, val comparison: Image?, val spec: CalibrationRawTable.Spec)

    private fun validImage(image: Image, spec: CalibrationRawTable.Spec): Boolean =
        image.sha256.matches(Regex("[a-f0-9]{64}")) && image.size in 1..(128L * 1024 * 1024) &&
            spec.offset <= image.size - spec.rows * spec.columns * spec.encoding.bytes

    fun valid(row: Definition): Boolean =
        row.name.length in 1..80 && row.name == row.name.trim() && row.name.none { it.isISOControl() } &&
            CalibrationRawTable.spec(row.spec.offset.toString(), row.spec.rows.toString(), row.spec.columns.toString(), row.spec.encoding) == row.spec &&
            validImage(row.image, row.spec) && (row.comparison == null || validImage(row.comparison, row.spec))

    fun matching(rows: List<Definition>, image: Image, comparison: Image?): List<Definition> =
        rows.filter { it.image == image && it.comparison == comparison && valid(it) }

    fun add(rows: List<Definition>, row: Definition): List<Definition>? =
        if (rows.size >= LIMIT || !valid(row) || rows.any { it.name == row.name && it.image == row.image && it.comparison == row.comparison }) null
        else rows + row

    private fun encodeImage(image: Image) = JSONObject().put("sha", image.sha256).put("size", image.size)
    private fun long(row: JSONObject, key: String): Long = when (val value = row.get(key)) {
        is Int -> value.toLong()
        is Long -> value
        else -> error("Invalid number")
    }
    private fun decodeImage(row: JSONObject) = Image(row.getString("sha"), long(row, "size"))

    fun encode(rows: List<Definition>): String {
        require(rows.size <= LIMIT && rows.all(::valid) &&
            rows.distinctBy { Triple(it.name, it.image, it.comparison) }.size == rows.size)
        return JSONArray(rows.map { row ->
            JSONObject().put("name", row.name).put("image", encodeImage(row.image))
                .put("offset", row.spec.offset).put("rows", row.spec.rows).put("columns", row.spec.columns)
                .put("encoding", row.spec.encoding.name)
                .apply { row.comparison?.let { put("comparison", encodeImage(it)) } }
        }).toString()
    }

    fun decode(raw: String?): List<Definition>? {
        if (raw == null) return emptyList()
        if (raw.length > 32768) return null
        return runCatching {
            val array = JSONArray(raw)
            require(array.length() <= LIMIT)
            val rows = (0 until array.length()).map { i ->
                val row = array.getJSONObject(i)
                val spec = CalibrationRawTable.spec(long(row, "offset").toString(), long(row, "rows").toString(),
                    long(row, "columns").toString(), CalibrationRawTable.Encoding.valueOf(row.getString("encoding")))
                    ?: error("Invalid raw layout")
                Definition(row.getString("name"), decodeImage(row.getJSONObject("image")),
                    if (row.has("comparison")) decodeImage(row.getJSONObject("comparison")) else null, spec)
            }
            encode(rows)
            rows
        }.getOrNull()
    }
}
