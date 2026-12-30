package dev.clydevibe.ui

/** Bounded read-only SSH directory listing and safe project-local download commands. */
internal object RemoteFileBrowserSupport {
    const val MAX_ENTRIES = 200
    const val MAX_OUTPUT_CHARS = 64 * 1024
    const val MAX_DOWNLOAD_BYTES = 64L * 1024L * 1024L

    data class Entry(val name: String, val isDirectory: Boolean, val sizeBytes: Long)
    data class Listing(val entries: List<Entry>, val truncated: Boolean, val skippedEntries: Int)

    fun directoryCommand(profile: RemoteSshProfile, relativePath: String): String {
        require(profile.validationError() == null) { profile.validationError() ?: "Invalid SSH profile." }
        validateRelativePath(relativePath, allowEmpty = true)
        val base = profile.remotePath.trimEnd('/').ifBlank { "/" }
        val target = if (relativePath.isBlank()) base else if (base == "/") "/$relativePath" else "$base/$relativePath"
        val remoteCommand =
            "cd -- ${RemoteSshProfile.shellQuote(target)} && " +
                "find -P . -mindepth 1 -maxdepth 1 \\( -type f -o -type d \\) " +
                "-printf '%y\\t%s\\t%f\\n' | LC_ALL=C sort | head -n ${MAX_ENTRIES + 1}"
        return "exec ssh -T -p ${profile.port} -o BatchMode=yes -o StrictHostKeyChecking=yes " +
            "-o ConnectTimeout=10 -o ServerAliveInterval=30 -o ServerAliveCountMax=3 " +
            "${RemoteSshProfile.shellQuote(profile.destination)} ${RemoteSshProfile.shellQuote(remoteCommand)}"
    }

    fun parseListing(output: String): Listing {
        val bounded = output.take(MAX_OUTPUT_CHARS)
        var skipped = 0
        val lines = bounded.lineSequence().map { it.trimEnd('\r') }
            .filter { it.isNotBlank() }
            .take(MAX_ENTRIES + 1)
            .toList()
        val parsed = lines.mapNotNull { line ->
                val fields = line.split('\t', limit = 3)
                if (fields.size != 3 || fields[0] !in setOf("f", "d")) {
                    skipped++
                    return@mapNotNull null
                }
                val size = fields[1].toLongOrNull()
                val name = fields[2]
                if (size == null || size < 0L || name.isBlank() || name.length > 255 ||
                    name == "." || name == ".." || name.contains('/') || name.any { it.isISOControl() }
                ) {
                    skipped++
                    return@mapNotNull null
                }
                Entry(name, fields[0] == "d", size)
            }.toList()
        val truncated = output.length > MAX_OUTPUT_CHARS || lines.size > MAX_ENTRIES
        val entries = parsed.take(MAX_ENTRIES).sortedWith(
            compareBy<Entry> { !it.isDirectory }.thenBy { it.name.lowercase() }
        )
        return Listing(entries, truncated, skipped)
    }

    fun childPath(parent: String, name: String): String {
        validateRelativePath(name, allowEmpty = false)
        require(!name.contains('/')) { "Remote entry must be a single path segment." }
        val result = if (parent.isBlank()) name else "$parent/$name"
        validateRelativePath(result, allowEmpty = false)
        return result
    }

    fun parentPath(path: String): String {
        validateRelativePath(path, allowEmpty = false)
        return path.substringBeforeLast('/', missingDelimiterValue = "")
    }

    fun safeDownloadName(name: String): String {
        require(name.isNotBlank() && name.none { it.isISOControl() } && !name.contains('/') && name != "." && name != "..")
        return name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120).ifBlank { "remote-file" }
    }

    fun downloadCommand(profile: RemoteSshProfile, relativePath: String, localLinuxPath: String): String {
        require(profile.validationError() == null) { profile.validationError() ?: "Invalid SSH profile." }
        validateRelativePath(relativePath, allowEmpty = false)
        require(localLinuxPath.startsWith("/") && localLinuxPath.length > 1 &&
            localLinuxPath.split('/').none { it == ".." } &&
            localLinuxPath.none { it.isISOControl() }
        ) { "Local download path must be absolute and traversal-free." }
        val base = profile.remotePath.trimEnd('/').ifBlank { "/" }
        val remotePath = if (base == "/") "/$relativePath" else "$base/$relativePath"
        val remoteSpec = RemoteSshProfile.shellQuote(
            profile.destination + ":" + RemoteSshProfile.shellQuote(remotePath)
        )
        return "exec scp -p -P ${profile.port} -o BatchMode=yes -o StrictHostKeyChecking=yes " +
            "-o ConnectTimeout=10 -o ServerAliveInterval=30 -o ServerAliveCountMax=3 " +
            "$remoteSpec ${RemoteSshProfile.shellQuote(localLinuxPath)}"
    }

    private fun validateRelativePath(value: String, allowEmpty: Boolean) {
        if (value.isEmpty()) {
            require(allowEmpty) { "Remote path cannot be empty." }
            return
        }
        require(value.length <= 1024 && !value.startsWith('/') &&
            value.none { it.isISOControl() } &&
            value.split('/').all { it.isNotEmpty() && it != "." && it != ".." && it.length <= 255 }
        ) { "Remote path must be relative, traversal-free, and contain no control characters." }
    }
}
