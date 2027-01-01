package dev.clydevibe.ui

import org.json.JSONObject

/** A current, owner-requested observation. It does not attest the environment of an earlier run. */
internal object RunEnvironmentObservation {
    enum class Target { UNSPECIFIED, ANDROID_DEBUG, ANDROID_RELEASE, LINUX_NATIVE, WEB }
    val tools = listOf("python", "git", "node", "go", "cargo", "rustc", "java")
    private val version = Regex("[0-9]{1,5}\\.[0-9]{1,5}(?:\\.[0-9]{1,5})?")
    data class Sample(val at: Long, val versions: Map<String, String?>, val target: Target? = null,
                      val path: Map<String, Boolean?>? = null, val buildSettings: ObservedBuildSettings.Sample? = null)
    fun missingRequired(required: Set<String>, sample: Sample?): Set<String> =
        tools.filter { it in required && sample?.path?.get(it) != true }.toSet()

    private fun valid(sample: Sample): Boolean = sample.at > 0 && sample.versions.keys == tools.toSet() &&
        sample.versions.values.all { it == null || version.matches(it) } &&
        (sample.path == null || sample.path.keys == tools.toSet())

    fun parse(output: String, at: Long): Sample? = runCatching {
        require(output.length <= 1024)
        val line = output.trim()
        require(!line.contains('\n'))
        val prefix = if (line.startsWith("CV_TOOL_VERSIONS_2 ")) "CV_TOOL_VERSIONS_2 " else "CV_TOOL_VERSIONS_1 "
        require(line.startsWith(prefix))
        val payload = JSONObject(line.removePrefix(prefix))
        val row = if (prefix.contains("_2")) payload.getJSONObject("versions") else payload
        val path = if (prefix.contains("_2")) readPath(payload.getJSONObject("path")) else null
        require(row.keys().asSequence().toSet() == tools.toSet())
        Sample(at, tools.associateWith { key ->
            if (row.isNull(key)) null else row.get(key) as? String ?: error("Invalid version")
        }, path = path).takeIf(::valid)
    }.getOrNull()

    private fun readPath(row: JSONObject): Map<String, Boolean?> {
        require(row.keys().asSequence().toSet() == tools.toSet())
        return tools.associateWith { key ->
            if (row.isNull(key)) null else row.get(key) as? Boolean ?: error("Invalid PATH result")
        }
    }

    fun encode(sample: Sample): JSONObject {
        require(valid(sample))
        return JSONObject().put("at", sample.at).apply {
            sample.target?.let { put("target", it.name) }
            sample.buildSettings?.let { put("buildSettings", ObservedBuildSettings.encode(it)) }
            sample.path?.let { paths -> put("path", JSONObject().apply {
                paths.forEach { (tool, found) -> put(tool, found ?: JSONObject.NULL) }
            }) }
        }.put("versions", JSONObject().apply {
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
        val target = if (row.has("target")) Target.valueOf(row.getString("target")) else null
        val path = if (row.has("path")) readPath(row.getJSONObject("path")) else null
        val settings = if (row.has("buildSettings")) ObservedBuildSettings.decode(row.getJSONObject("buildSettings")) ?: error("Invalid settings") else null
        parse("CV_TOOL_VERSIONS_1 $versions", at)?.copy(target = target, path = path, buildSettings = settings)?.takeIf(::valid)
    }.getOrNull()

    fun describe(sample: Sample): String = buildString {
        appendLine("Observed at ${java.util.Date(sample.at)}")
        appendLine("Owner-declared target: ${sample.target?.name?.lowercase() ?: "unspecified"}")
        tools.forEach { appendLine("$it · system version ${sample.versions[it] ?: "unavailable"} · PATH " +
            when (sample.path?.get(it)) { true -> "found"; false -> "missing"; null -> "unknown" }) }
        appendLine(ObservedBuildSettings.describe(sample.buildSettings))
        append("PATH presence does not verify executable behavior. The earlier run's environment may differ.")
    }

    fun compare(before: Sample, after: Sample): String = buildString {
        appendLine("Observations · ${java.util.Date(before.at)} → ${java.util.Date(after.at)}")
        appendLine("Declared target · ${before.target?.name ?: "unspecified"} → ${after.target?.name ?: "unspecified"}")
        tools.forEach { tool ->
            val a = before.versions[tool]
            val b = after.versions[tool]
            val result = when {
                a == null || b == null -> "Unknown on one or both observations"
                a == b -> "Same ($a)"
                else -> "$a → $b"
            }
            appendLine("$tool · $result · PATH ${before.path?.get(tool)?.toString() ?: "unknown"} → " +
                "${after.path?.get(tool)?.toString() ?: "unknown"}")
        }
        appendLine(ObservedBuildSettings.compare(before.buildSettings, after.buildSettings))
        append("Version differences provide context and do not establish the cause of a run result.")
    }
}
