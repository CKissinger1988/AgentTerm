package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/** A command/package inventory, not proof of authentication, online availability or native execution. */
internal object ProviderLocalStatus {
    enum class Architecture(val label: String) {
        MATCHING_ELF("ELF header matches environment"),
        MISMATCH("ELF architecture mismatch"),
        LAUNCHER("Script launcher; native payload unverified"),
        UNKNOWN("Architecture unverified"),
    }
    data class Entry(val kind: SessionKind, val found: Boolean, val packageVersion: String?, val architecture: Architecture)
    data class Inventory(val machine: String, val entries: List<Entry>)
    private val version = Regex("[0-9]+\\.[0-9]+\\.[0-9]+(?:[-+][0-9A-Za-z.-]+)*")

    fun parse(output: String): Inventory? {
        if (output.length > 2048) return null
        val lines = output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val header = lines.firstOrNull()?.split(' ') ?: return null
        if (header.size != 2 || header[0] != "CV_PROVIDER_STATUS_1" || header[1] !in setOf("aarch64", "x86_64", "unknown")) return null
        val entries = lines.drop(1).map { line ->
            val fields = line.split(' ')
            if (fields.size != 4) return null
            val kind = ProviderOrder.defaults.singleOrNull { it.label == fields[0] } ?: return null
            val found = when (fields[1]) { "found" -> true; "missing" -> false; else -> return null }
            val packageVersion = fields[2].takeUnless { it == "-" }
            if (packageVersion != null && (packageVersion.length > 80 || !version.matches(packageVersion))) return null
            val architecture = when (fields[3]) {
                "matching-elf" -> Architecture.MATCHING_ELF
                "mismatch" -> Architecture.MISMATCH
                "launcher" -> Architecture.LAUNCHER
                "unknown" -> Architecture.UNKNOWN
                else -> return null
            }
            if (!found && (packageVersion != null || architecture != Architecture.UNKNOWN)) return null
            Entry(kind, found, packageVersion, architecture)
        }
        if (entries.size != ProviderOrder.defaults.size || entries.map { it.kind }.toSet() != ProviderOrder.defaults.toSet()) return null
        return Inventory(header[1], entries)
    }
}
