package dev.clydevibe.ui

import java.io.File
import java.io.StringReader
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.Properties
import org.json.JSONObject

/** Declared root Gradle properties only. Never retain arbitrary values or file contents. */
internal object ObservedBuildSettings {
    private val booleans = setOf("android.useAndroidX", "android.nonTransitiveRClass",
        "org.gradle.parallel", "org.gradle.configuration-cache")
    val keys = (booleans + setOf("org.gradle.workers.max", "kotlin.code.style")).sorted()
    enum class State { PRESENT, ABSENT, UNAVAILABLE }
    data class Sample(val state: State, val values: Map<String, String>)

    private fun allowed(key: String, value: String): Boolean = when {
        key in booleans -> value == "true" || value == "false"
        key == "org.gradle.workers.max" -> value.toIntOrNull()?.let { it in 1..256 && it.toString() == value } == true
        key == "kotlin.code.style" -> value in setOf("official", "obsolete")
        else -> false
    }

    fun inspect(root: File): Sample = runCatching {
        require(root.canonicalFile == root.absoluteFile && root.isDirectory)
        val file = File(root, "gradle.properties")
        require(file.canonicalFile == file.absoluteFile)
        if (Files.notExists(file.toPath(), LinkOption.NOFOLLOW_LINKS)) return@runCatching Sample(State.ABSENT, emptyMap())
        val contents = BoundedCaptureEvidence.read(file, 64L * 1024)
        val properties = Properties().apply { load(StringReader(contents)) }
        Sample(State.PRESENT, keys.mapNotNull { key ->
            val value = properties.getProperty(key)?.trim() ?: return@mapNotNull null
            if (allowed(key, value)) key to value else null
        }.toMap())
    }.getOrDefault(Sample(State.UNAVAILABLE, emptyMap()))

    fun encode(sample: Sample): JSONObject {
        require(sample.values.all { (key, value) -> allowed(key, value) })
        require(sample.state == State.PRESENT || sample.values.isEmpty())
        return JSONObject().put("state", sample.state.name).put("values", JSONObject().apply {
            sample.values.forEach { (key, value) -> put(key, value) }
        })
    }

    fun decode(row: JSONObject?): Sample? = runCatching {
        requireNotNull(row)
        val state = State.valueOf(row.getString("state"))
        val values = row.getJSONObject("values")
        require(values.keys().asSequence().all { it in keys })
        val parsed = values.keys().asSequence().associateWith { key ->
            (values.get(key) as? String ?: error("Invalid setting")).also { require(allowed(key, it)) }
        }
        require(state == State.PRESENT || parsed.isEmpty())
        Sample(state, parsed)
    }.getOrNull()

    fun describe(sample: Sample?): String = if (sample == null) "No root Gradle settings observation."
        else buildString {
            appendLine("Root gradle.properties: ${sample.state.name.lowercase()}")
            keys.forEach { appendLine("$it · ${sample.values[it] ?: "not observed"}") }
            append("Only allowlisted declarations are shown. Effective Gradle settings may differ.")
        }

    fun compare(before: Sample?, after: Sample?): String = buildString {
        appendLine("Root Gradle declarations · ${before?.state?.name ?: "unknown"} → ${after?.state?.name ?: "unknown"}")
        keys.forEach { key ->
            appendLine("$key · ${before?.values?.get(key) ?: "not observed"} → ${after?.values?.get(key) ?: "not observed"}")
        }
        append("Missing values do not establish effective settings.")
    }
}
