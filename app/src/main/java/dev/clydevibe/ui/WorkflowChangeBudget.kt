package dev.clydevibe.ui

import org.json.JSONArray
import org.json.JSONObject

/** A limit on observed Git changes, not a sandbox or guarantee about writes inside a command. */
internal object WorkflowChangeBudget {
    data class Config(val files: Int?, val lines: Long?, val protectedAreas: List<String>) {
        val enabled get() = files != null || lines != null || protectedAreas.isNotEmpty()
    }
    data class Measurement(val head: String, val files: Int, val lines: Long, val unknown: Int,
                           val protectedHits: Int, val fingerprint: String)
    val disabled = Config(null, null, emptyList())
    private val area = Regex("[A-Za-z0-9._/-]{1,160}")

    fun valid(config: Config): Boolean =
        (config.files == null || config.files in 1..100_000) &&
        (config.lines == null || config.lines in 1L..1_000_000_000L) &&
        config.protectedAreas.size <= 5 && config.protectedAreas.distinct().size == config.protectedAreas.size &&
        config.protectedAreas.all { area.matches(it) && it.split('/').none { part -> part in setOf("", ".", "..") } }

    fun encode(config: Config): String {
        require(valid(config))
        return JSONObject().apply {
            config.files?.let { put("files", it) }
            config.lines?.let { put("lines", it) }
            put("protected", JSONArray(config.protectedAreas))
        }.toString()
    }

    fun decode(raw: String?): Config? {
        if (raw == null) return disabled
        if (raw.length > 2048) return null
        return runCatching {
            val row = JSONObject(raw)
            fun number(key: String): Long? = when (val value = row.opt(key)) {
                null -> null
                is Int -> value.toLong()
                is Long -> value
                else -> error("Invalid budget")
            }
            val areas = row.getJSONArray("protected")
            require(areas.length() <= 5)
            Config(number("files")?.also { require(it in 1L..100_000L) }?.toInt(), number("lines"),
                (0 until areas.length()).map { areas.get(it) as? String ?: error("Invalid area") }).takeIf(::valid)
        }.getOrNull()
    }

    fun parse(output: String): Measurement? {
        if (output.length > 256) return null
        val f = output.trim().split(' ')
        if (f.size != 7 || f[0] != "CV_CHANGE_BUDGET_1" ||
            !f[1].matches(Regex("(?:[a-f0-9]{40}|[a-f0-9]{64})")) ||
            !f[6].matches(Regex("[a-f0-9]{64}")) || f.subList(2, 6).any { !it.matches(Regex("[0-9]{1,16}")) }) return null
        val files = f[2].toIntOrNull() ?: return null
        val lines = f[3].toLongOrNull() ?: return null
        val unknown = f[4].toIntOrNull() ?: return null
        val hits = f[5].toIntOrNull() ?: return null
        return Measurement(f[1], files, lines, unknown, hits, f[6]).takeIf { unknown <= files && hits <= files }
    }

    fun reasons(config: Config, measurement: Measurement?): List<String> {
        if (!valid(config)) return listOf("Invalid configuration")
        if (!config.enabled) return emptyList()
        if (measurement == null) return listOf("Git change measurement unavailable")
        return buildList {
            config.files?.let { if (measurement.files >= it) add("Changed-file limit reached: ${measurement.files}/$it") }
            config.lines?.let {
                if (measurement.lines >= it) add("Changed-line limit reached: ${measurement.lines}/$it")
                if (measurement.unknown > 0) add("Line changes are not measurable for ${measurement.unknown} path(s)")
            }
            if (config.protectedAreas.isNotEmpty() && measurement.protectedHits > 0)
                add("${measurement.protectedHits} changed path(s) in protected areas")
        }
    }

    fun describe(config: Config, value: Measurement?): String = buildString {
        appendLine("Changed paths limit: ${config.files ?: "None"}")
        appendLine("Added + removed line limit: ${config.lines ?: "None"}")
        appendLine("Protected areas: " + config.protectedAreas.joinToString().ifBlank { "None" })
        if (value == null) appendLine("Current Git measurement unavailable.") else {
            appendLine("HEAD: ${value.head}")
            appendLine("Changed paths: ${value.files} · Git-reported added + removed lines: ${value.lines}")
            appendLine("Paths with unmeasured lines: ${value.unknown} · protected paths: ${value.protectedHits}")
        }
        reasons(config, value).forEach { appendLine(it) }
        append("Git index and worktree diff stats are combined as activity counts, not unique lines. Tracked patch fingerprints are bounded and rechecked; untracked contents and submodule internals are not measured. Binary line counts remain unknown. Checks occur before recipe steps, not during running commands.")
    }
}
