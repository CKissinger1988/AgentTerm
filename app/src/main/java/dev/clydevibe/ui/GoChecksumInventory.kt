package dev.clydevibe.ui

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption

/** Local declaration/checksum record inventory. Never invokes Go or validates a downloaded module. */
internal object GoChecksumInventory {
    private const val MOD_LIMIT = 256 * 1024
    private const val SUM_LIMIT = 2 * 1024 * 1024
    private const val MAX_REQUIREMENTS = 2_000
    private const val MAX_SUMS = 20_000
    private val module = Regex("[A-Za-z0-9._~/-]{1,512}")
    private val version = Regex("v[0-9]+\\.[0-9]+\\.[0-9]+(?:[-+][A-Za-z0-9.+-]+)?")
    private val checksum = Regex("h1:[A-Za-z0-9+/]{43}=")
    private val whitespace = Regex("[ \\t]+")
    private data class Key(val module: String, val version: String)
    private data class Requirement(val key: Key, val indirect: Boolean)
    data class Row(val module: String, val version: String, val indirect: Boolean,
                   val moduleRecord: Boolean, val manifestRecord: Boolean)
    data class Report(val available: Boolean, val explanation: String, val rows: List<Row> = emptyList())

    fun inspect(root: File): Report = runCatching {
        val project = root.canonicalFile
        val modFile = File(project, "go.mod")
        val sumFile = File(project, "go.sum")
        if (!present(modFile)) return Report(false, "No root go.mod found.")
        val requirements = parseMod(read(modFile, MOD_LIMIT))
            ?: return Report(false, "Unsupported or malformed go.mod. Replacement, exclusion, quoted or noncanonical declarations are not evaluated.")
        val hasSum = present(sumFile)
        val sums = if (hasSum) parseSums(read(sumFile, SUM_LIMIT))
            ?: return Report(false, "Malformed or oversized checksum inventory.") else emptyMap()
        val rows = requirements.map { req ->
            Row(req.key.module, req.key.version, req.indirect,
                sums.containsKey(req.key), sums.containsKey(req.key.copy(version = req.key.version + "/go.mod")))
        }.sortedWith(compareBy<Row> { it.module }.thenBy { it.version })
        Report(true, (if (!hasSum) "No go.sum is present. " else "") +
            "Exact root require entries and corresponding h1 records only. Missing records can be normal; recorded hashes are not verified. " +
            "No resolution of transitive dependencies, vendoring, workspace overrides, installed state or security status. No Go command was executed.", rows)
    }.getOrElse { Report(false, "Inventory unavailable: invalid, linked, unreadable or oversized file.") }

    private fun present(file: File) = Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)

    private fun read(file: File, limit: Int): String {
        require(Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS) && file.length() <= limit)
        val bytes = ByteArrayOutputStream()
        Files.newInputStream(file.toPath(), LinkOption.NOFOLLOW_LINKS).use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(count > 0 && bytes.size() + count <= limit)
                bytes.write(buffer, 0, count)
            }
        }
        return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
    }

    private fun validKey(path: String, ver: String): Boolean =
        module.matches(path) && path.split('/').none { it.isBlank() || it == "." || it == ".." } &&
            ver.length <= 160 && version.matches(ver)

    private fun parseMod(text: String): List<Requirement>? {
        val requirements = linkedMapOf<String, Requirement>()
        var inRequire = false
        var seenModule = false
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore("//").trim()
            if (line.isBlank()) continue
            val parts = line.split(whitespace)
            if (inRequire && line == ")") { inRequire = false; continue }
            if (!inRequire) {
                when (parts.first()) {
                    "module" -> {
                        if (seenModule || parts.size != 2 || !module.matches(parts[1])) return null
                        seenModule = true; continue
                    }
                    "go", "toolchain" -> { if (parts.size != 2) return null; continue }
                    "require" -> if (parts.size == 2 && parts[1] == "(") { inRequire = true; continue }
                    else -> return null
                }
            }
            val values = if (inRequire) parts else parts.drop(1)
            if (values.size != 2 || !validKey(values[0], values[1])) return null
            val key = Key(values[0], values[1])
            if (key.module in requirements || requirements.size >= MAX_REQUIREMENTS) return null
            val indirect = raw.substringAfter("//", "").trim() == "indirect"
            requirements[key.module] = Requirement(key, indirect)
        }
        return if (inRequire || !seenModule) null else requirements.values.toList()
    }

    private fun parseSums(text: String): Map<Key, String>? {
        val result = linkedMapOf<Key, String>()
        var count = 0
        for (raw in text.lineSequence()) {
            if (raw.isBlank()) continue
            if (++count > MAX_SUMS) return null
            val parts = raw.trim().split(whitespace)
            if (parts.size != 3 || !validKey(parts[0], parts[1].removeSuffix("/go.mod")) || !checksum.matches(parts[2])) return null
            val key = Key(parts[0], parts[1])
            val old = result.put(key, parts[2])
            if (old != null && old != parts[2]) return null
        }
        return result
    }
}
