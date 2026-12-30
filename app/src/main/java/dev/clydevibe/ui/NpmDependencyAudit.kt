package dev.clydevibe.ui

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

/** Static comparison of root declarations, not a resolver or vulnerability scanner. */
internal object NpmDependencyAudit {
    private const val MANIFEST_BYTES = 256 * 1024
    private const val LOCK_BYTES = 2 * 1024 * 1024
    private const val MAX_DECLARATIONS = 2_000
    private val sections = listOf("dependencies", "devDependencies", "optionalDependencies", "peerDependencies")
    private val packageName = Regex("(@[a-zA-Z0-9._-]+/)?[a-zA-Z0-9._-]{1,214}")

    enum class Status { MATCH, DIFFERENT, MISSING_FROM_LOCK, LOCK_ONLY }
    data class Row(val name: String, val section: String, val status: Status)
    data class Report(val lockName: String?, val explanation: String, val rows: List<Row> = emptyList())

    fun inspect(root: File): Report {
        return runCatching {
            val project = root.canonicalFile
            val manifest = File(project, "package.json")
            if (!manifest.exists()) return Report(null, "No root package.json was found.")
            val lock = File(project, "npm-shrinkwrap.json").takeIf { it.exists() || java.nio.file.Files.isSymbolicLink(it.toPath()) }
                ?: File(project, "package-lock.json")
            if (!lock.exists() && !java.nio.file.Files.isSymbolicLink(lock.toPath())) {
                return Report(null, "No npm lockfile was found. Other package managers are not evaluated.")
            }
            val packageJson = readObject(manifest, MANIFEST_BYTES)
            val lockJson = readObject(lock, LOCK_BYTES)
            require(lockJson.optInt("lockfileVersion") in 2..3) { "Only npm lockfile formats 2 and 3 have supported root declarations." }
            val locked = lockJson.optJSONObject("packages")?.optJSONObject("")
                ?: error("The lockfile has no root package declaration.")
            val declared = declarations(packageJson)
            val recorded = declarations(locked)
            val rows = (declared.keys + recorded.keys).distinct().sortedWith(compareBy<Pair<String, String>> { it.first }.thenBy { it.second }).map { key ->
                val status = when {
                    key !in recorded -> Status.MISSING_FROM_LOCK
                    key !in declared -> Status.LOCK_ONLY
                    declared[key] == recorded[key] -> Status.MATCH
                    else -> Status.DIFFERENT
                }
                Row(key.second, key.first, status)
            }
            Report(lock.name, "Root declaration comparison only. Matching declarations do not verify resolved versions, installed packages, integrity, security, or workspace dependencies. No package manager was executed.", rows)
        }.getOrElse {
            Report(null, "Comparison unavailable: " + (it.message?.takeIf { message -> message in knownErrors } ?: "invalid, unreadable, linked, or oversized manifest or lockfile."))
        }
    }

    private val knownErrors = setOf("Only npm lockfile formats 2 and 3 have supported root declarations.", "The lockfile has no root package declaration.")

    private fun readObject(file: File, limit: Int): JSONObject {
        require(file.canonicalFile == file.absoluteFile && file.isFile && file.length() <= limit)
        val bytes = ByteArrayOutputStream()
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(bytes.size() + count <= limit)
                bytes.write(buffer, 0, count)
            }
        }
        return JSONObject(bytes.toString(Charsets.UTF_8.name()))
    }

    private fun declarations(json: JSONObject): Map<Pair<String, String>, String> {
        val result = linkedMapOf<Pair<String, String>, String>()
        for (section in sections) {
            if (!json.has(section)) continue
            val values = json.getJSONObject(section)
            require(values.length() + result.size <= MAX_DECLARATIONS)
            for (name in values.keys()) {
                require(name.length <= 214 && packageName.matches(name))
                val value = values.get(name)
                require(value is String && value.length <= 4096)
                result[section to name] = value
            }
        }
        return result
    }
}
