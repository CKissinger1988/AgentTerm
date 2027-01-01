package dev.clydevibe.ui

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import org.json.JSONObject
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Actual Android host measurements, never the synthetic /proc files mounted inside PRoot. */
internal object WorkspaceResourceContext {
    data class Sample(
        val at: Long, val availableStorage: Long?, val totalStorage: Long?,
        val availableMemory: Long?, val totalMemory: Long?, val lowMemory: Boolean?,
        val cpuPressure10: Double?,
    )

    fun parseCpuPressure(text: String): Double? {
        if (text.length > 512) return null
        val some = text.lineSequence().filter { it.startsWith("some ") }.toList().singleOrNull() ?: return null
        return Regex("(?:^| )avg10=([0-9]{1,3}(?:\\.[0-9]{1,6})?)(?= |$)")
            .findAll(some).toList().singleOrNull()?.groupValues?.get(1)?.toDoubleOrNull()
            ?.takeIf { it.isFinite() && it in 0.0..100.0 }
    }

    private fun valid(sample: Sample): Boolean {
        fun pair(available: Long?, total: Long?): Boolean =
            (available == null && total == null) || (available != null && total != null && total > 0 && available in 0..total)
        return sample.at > 0 && pair(sample.availableStorage, sample.totalStorage) &&
            pair(sample.availableMemory, sample.totalMemory) &&
            (sample.lowMemory == null || sample.totalMemory != null) &&
            (sample.cpuPressure10 == null || sample.cpuPressure10.isFinite() && sample.cpuPressure10 in 0.0..100.0)
    }

    fun collect(context: Context, storagePath: File): Sample? {
        val storage = runCatching {
            StatFs(storagePath.absolutePath).let { it.availableBytes to it.totalBytes }
                .takeIf { (available, total) -> total > 0 && available in 0..total }
        }.getOrNull()
        val memory = runCatching {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            ActivityManager.MemoryInfo().apply { manager.getMemoryInfo(this) }
                .takeIf { it.totalMem > 0 && it.availMem in 0..it.totalMem }
        }.getOrNull()
        val cpu = runCatching {
            File("/proc/pressure/cpu").inputStream().use { stream ->
                val bytes = ByteArray(513)
                var size = 0
                while (size < bytes.size) {
                    val count = stream.read(bytes, size, bytes.size - size)
                    if (count <= 0) break
                    size += count
                }
                parseCpuPressure(String(bytes, 0, size, Charsets.US_ASCII))
            }
        }.getOrNull()
        return Sample(System.currentTimeMillis(), storage?.first, storage?.second,
            memory?.availMem, memory?.totalMem, memory?.lowMemory, cpu).takeIf(::valid)
    }

    fun encode(sample: Sample): JSONObject {
        require(valid(sample))
        return JSONObject().put("at", sample.at).apply {
            sample.availableStorage?.let { put("storageAvailable", it) }
            sample.totalStorage?.let { put("storageTotal", it) }
            sample.availableMemory?.let { put("memoryAvailable", it) }
            sample.totalMemory?.let { put("memoryTotal", it) }
            sample.lowMemory?.let { put("lowMemory", it) }
            sample.cpuPressure10?.let { put("cpuPressure10", it) }
        }
    }

    fun decode(row: JSONObject?): Sample? = row?.let {
        runCatching {
            fun long(key: String): Long? = when (val value = row.opt(key)) {
                null -> null
                is Int -> value.toLong()
                is Long -> value
                else -> error("Invalid resource value")
            }
            val low = row.opt("lowMemory")?.let { it as? Boolean ?: error("Invalid memory state") }
            val pressure = (row.opt("cpuPressure10")?.let { it as? Number ?: error("Invalid pressure") })?.toDouble()
            Sample(long("at") ?: error("Missing time"), long("storageAvailable"), long("storageTotal"),
                long("memoryAvailable"), long("memoryTotal"), low, pressure).takeIf(::valid)
        }.getOrNull()
    }

    private fun capacity(available: Long?, total: Long?): String = if (available == null || total == null) "Unavailable"
        else String.format(Locale.US, "%.2f / %.2f GiB available", available / 1073741824.0, total / 1073741824.0)

    fun describe(sample: Sample?): String = if (sample == null || !valid(sample)) "No retained resource measurement."
        else buildString {
            appendLine("Measured: " + DateFormat.getDateTimeInstance().format(Date(sample.at)))
            appendLine("Workspace filesystem: " + capacity(sample.availableStorage, sample.totalStorage))
            appendLine("Android system RAM: " + capacity(sample.availableMemory, sample.totalMemory))
            appendLine("Android low-memory flag: " + when (sample.lowMemory) { true -> "Yes"; false -> "No"; null -> "Unavailable" })
            append("Android CPU pressure (10s some stall): " + (sample.cpuPressure10?.let {
                String.format(Locale.US, "%.2f%%", it)
            } ?: "Unavailable (kernel access may be restricted)"))
        }

    fun report(start: Sample?, end: Sample?): String =
        "Resource context (host-wide, not per-agent usage)\nBefore run:\n" + describe(start) +
            "\n\nAt completion:\n" + describe(end) +
            "\n\nTwo point-in-time readings do not measure peak usage or establish why a task succeeded or failed."
}
