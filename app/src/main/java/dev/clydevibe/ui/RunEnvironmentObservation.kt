package dev.clydevibe.ui

import org.json.JSONObject

/** A current, owner-requested observation. It does not attest the environment of an earlier run. */
internal object RunEnvironmentObservation {
    val tools = listOf("python", "git", "node", "go", "cargo", "rustc", "java")
    private val version = Regex("[0-9]{1,5}\\.[0-9]{1,5}(?:\\.[0-9]{1,5})?")
    data class Sample(val at: Long, val versions: Map<String, String?>)

    private fun valid(sample: Sample): Boolean = sample.at > 0 && sample.versions.keys == tools.toSet() &&
        sample.versions.values.all { it == null || version.matches(it) }

    fun parse(output: String, at: Long): Sample? = runCatching {
        require(output.length <= 1024)
        val prefix = "CV_TOOL_VERSIONS_1 "
        val line = output.trim()
        require(line.startsWith(prefix) && !line.contains('\n'))
        val row = JSONObject(line.removePrefix(prefix))
        require(row.keys().asSequence().toSet() == tools.toSet())
        Sample(at, tools.associateWith { key ->
            if (row.isNull(key)) null else row.get(key) as? String ?: error("Invalid version")
        }).takeIf(::valid)
    }.getOrNull()

    fun encode(sample: Sample): JSONObject {
        require(valid(sample))
        return JSONObject().put("at", sample.at).put("versions", JSONObject().apply {
            sample.versions.forEach { (tool, value) -> put(tool, value ?: JSONObject.NULL) }
        })
    }

    fun decode(row: JSONObject?): Sample? = runCatching {
        requireNotNull(row)
        val at = when (val value = row.get("at")) {
            is Int -> value.toLong()
            is Long -> value
            else -> error("Invalid timestamp")
        }
        val versions = row.getJSONObject("versions")
        parse("CV_TOOL_VERSIONS_1 $versions", at)
    }.getOrNull()

    fun describe(sample: Sample): String = buildString {
        appendLine("Observed at ${java.util.Date(sample.at)}")
        tools.forEach { appendLine("$it · ${sample.versions[it] ?: "Unavailable"}") }
        append("System locations only. Project PATH and the earlier run's environment may differ.")
    }

    fun compare(before: Sample, after: Sample): String = buildString {
        appendLine("Observations · ${java.util.Date(before.at)} → ${java.util.Date(after.at)}")
        tools.forEach { tool ->
            val a = before.versions[tool]
            val b = after.versions[tool]
            val result = when {
                a == null || b == null -> "Unknown on one or both observations"
                a == b -> "Same ($a)"
                else -> "$a → $b"
            }
            appendLine("$tool · $result")
        }
        append("Version differences provide context and do not establish the cause of a run result.")
    }
}
