package dev.clydevibe.ui

import dev.clydevibe.env.FileUtil
import java.io.File

/** Parser and policy for bounded logcat output from a reviewed smoke command. */
internal object SmokeLogcatEvidence {
    const val MAX_LOGCAT_BYTES = DeviceTestHistory.MAX_CAPTURE_LOG_BYTES
    private val sha = Regex("[0-9a-f]{64}")

    data class Evaluation(val verified: Boolean)

    fun parseLogcatPaths(commandOutput: String): List<String> =
        commandOutput.lineSequence().map { it.removeSuffix("\r") }
            .filter { it.startsWith("Smoke logcat: ") }
            .map { it.removePrefix("Smoke logcat: ") }
            .toList()

    fun parseLogcatDigests(commandOutput: String): List<String> =
        commandOutput.lineSequence().map { it.removeSuffix("\r") }
            .filter { it.startsWith("Smoke evidence logcat SHA-256: ") }
            .map { it.removePrefix("Smoke evidence logcat SHA-256: ").trim() }
            .toList()

    fun isConfinedRelative(path: String): Boolean = SmokeReportEvidence.isConfinedRelative(path)

    /**
     * Verifies exactly one confined logcat path and digest against the saved file.
     * Returns null when no logcat evidence lines were emitted (snapshot not saved).
     */
    fun evaluate(
        commandOutput: String,
        logcatFile: File?,
        projectRelativeLogcatPath: String?,
    ): Evaluation? {
        val paths = parseLogcatPaths(commandOutput)
        val digests = parseLogcatDigests(commandOutput)
        if (paths.isEmpty() && digests.isEmpty()) return null
        if (paths.size != 1 || digests.size != 1) return Evaluation(verified = false)
        val relative = projectRelativeLogcatPath?.takeIf { isConfinedRelative(it) }
            ?: return Evaluation(verified = false)
        val file = logcatFile ?: return Evaluation(verified = false)
        if (!isConfinedRegularFile(file)) return Evaluation(verified = false)
        val digest = digests.single()
        if (!digest.matches(sha)) return Evaluation(verified = false)
        val fileDigest = runCatching {
            val size = file.length()
            if (size !in 1..MAX_LOGCAT_BYTES) return Evaluation(verified = false)
            FileUtil.sha256(file)
        }.getOrNull() ?: return Evaluation(verified = false)
        if (fileDigest != digest) return Evaluation(verified = false)
        val lines = commandOutput.lineSequence().map { it.removeSuffix("\r") }.toList()
        if (lines.filter { it.startsWith("Smoke logcat: ") }.size != 1 ||
            lines.filter { it.startsWith("Smoke evidence logcat SHA-256: ") }.size != 1
        ) {
            return Evaluation(verified = false)
        }
        return Evaluation(verified = true)
    }

    private fun isConfinedRegularFile(file: File): Boolean =
        file.isFile && runCatching { file.canonicalFile }.getOrNull()?.let { it == file } == true
}