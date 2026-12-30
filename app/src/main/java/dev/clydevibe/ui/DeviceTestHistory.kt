package dev.clydevibe.ui

import java.io.File

/** Bounded, project-confined reader for ADB device capture history. */
internal object DeviceTestHistory {
    const val MAX_HISTORY_BYTES = 2L * 1024L * 1024L
    const val MAX_CAPTURE_LOG_BYTES = 2L * 1024L * 1024L
    const val MAX_CAPTURE_SCREENSHOT_BYTES = 32L * 1024L * 1024L
    const val MAX_RECORDS = 100

    data class Capture(
        val timestamp: String,
        val serial: String,
        val logFile: File,
        val screenshotFile: File,
    )

    data class LoadResult(val captures: List<Capture>, val warning: String? = null)

    /** Match timestamp and device serial only; never inspect capture contents during search. */
    fun search(captures: List<Capture>, query: String): List<Capture> {
        val terms = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return captures.filter { capture ->
            terms.all { term ->
                capture.timestamp.contains(term, ignoreCase = true) ||
                    capture.serial.contains(term, ignoreCase = true)
            }
        }
    }

    fun load(rootfs: File, projectRoot: File): LoadResult {
        val root = runCatching { rootfs.canonicalFile }.getOrNull()
            ?: return LoadResult(emptyList(), "Linux root filesystem is unavailable.")
        val project = runCatching { projectRoot.canonicalFile }.getOrNull()
            ?: return LoadResult(emptyList(), "Project directory is unavailable.")
        if (!isWithin(root, project) || project == root) {
            return LoadResult(emptyList(), "Project directory is outside the Linux root filesystem.")
        }
        val historyDirectory = runCatching {
            File(project, ".clydevibe/device-tests").canonicalFile
        }.getOrNull() ?: return LoadResult(emptyList(), "Device history directory is invalid.")
        if (historyDirectory != File(project, ".clydevibe/device-tests").absoluteFile) {
            return LoadResult(emptyList(), "Device history directory escapes the project.")
        }
        val history = runCatching { File(historyDirectory, "history.tsv").canonicalFile }.getOrNull()
            ?: return LoadResult(emptyList(), "Device history file path is invalid.")
        if (!isWithin(historyDirectory, history)) {
            return LoadResult(emptyList(), "Device history file escapes its directory.")
        }
        if (!history.exists()) return LoadResult(emptyList())
        if (!history.isFile || !history.canRead()) {
            return LoadResult(emptyList(), "Device history file is not readable.")
        }
        if (history.length() > MAX_HISTORY_BYTES) {
            return LoadResult(emptyList(), "Device history exceeds the 2 MB safety limit.")
        }

        val captures = mutableListOf<Capture>()
        var skipped = 0
        val lines = runCatching { history.readLines(Charsets.UTF_8) }.getOrElse {
            return LoadResult(emptyList(), "Could not read device history.")
        }
        lines.takeLast(MAX_RECORDS).forEach { line ->
            val fields = line.split('\t')
            if (fields.size != 4 || !fields[0].matches(Regex("[A-Za-z0-9._-]{1,80}")) ||
                !fields[1].matches(Regex("[A-Za-z0-9._:-]{1,128}"))
            ) {
                skipped++
                return@forEach
            }
            val log = resolveCapture(root, historyDirectory, fields[2], MAX_CAPTURE_LOG_BYTES)
            val screenshot = resolveCapture(root, historyDirectory, fields[3], MAX_CAPTURE_SCREENSHOT_BYTES)
            if (log == null || screenshot == null) {
                skipped++
                return@forEach
            }
            captures += Capture(fields[0], fields[1], log, screenshot)
        }
        return LoadResult(
            captures,
            if (skipped > 0) "Skipped $skipped invalid or missing capture record(s)." else null
        )
    }

    fun isSafeCaptureFile(rootfs: File, projectRoot: File, file: File, maxBytes: Long): Boolean {
        val root = runCatching { rootfs.canonicalFile }.getOrNull() ?: return false
        val project = runCatching { projectRoot.canonicalFile }.getOrNull() ?: return false
        val directory = runCatching { File(project, ".clydevibe/device-tests").canonicalFile }.getOrNull()
            ?: return false
        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return false
        return project != root && isWithin(root, project) &&
            directory == File(project, ".clydevibe/device-tests").absoluteFile &&
            isWithin(directory, canonical) && canonical.isFile && canonical.canRead() &&
            canonical.length() in 1..maxBytes
    }

    private fun resolveCapture(root: File, directory: File, linuxPath: String, maxBytes: Long): File? {
        if (!linuxPath.startsWith("/") || linuxPath.contains('\u0000')) return null
        val resolved = runCatching {
            File(root, linuxPath.removePrefix("/")).canonicalFile
        }.getOrNull() ?: return null
        if (!isWithin(directory, resolved) || !resolved.isFile || !resolved.canRead() ||
            resolved.length() !in 1..maxBytes
        ) return null
        return resolved
    }

    private fun isWithin(parent: File, child: File): Boolean =
        child.path == parent.path || child.path.startsWith(parent.path + File.separator)
}
