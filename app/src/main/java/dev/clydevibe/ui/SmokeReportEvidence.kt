package dev.clydevibe.ui

import dev.clydevibe.env.FileUtil
import java.io.File

/** Parser and policy for the bounded smoke report emitted after a reviewed smoke command. */
internal object SmokeReportEvidence {
    const val MAX_REPORT_BYTES = 16_384L
    private val sha = Regex("[0-9a-f]{64}")

    data class Evaluation(
        val outcome: ReleaseLabHistory.Outcome,
        val projectRelativeReportPath: String? = null,
    )

    data class ParsedReport(
        val reviewedApkDigest: String,
        val screenshotDigest: String,
        val installAccepted: Boolean,
        val launchAccepted: Boolean,
        val screenshotCaptured: Boolean,
    )

    fun parseReportPaths(commandOutput: String): List<String> =
        commandOutput.lineSequence().map { it.removeSuffix("\r") }
            .filter { it.startsWith("Smoke report: ") }
            .map { it.removePrefix("Smoke report: ") }
            .toList()

    fun parseReport(text: String): ParsedReport? {
        if (text.length > MAX_REPORT_BYTES) return null
        var reviewed: String? = null
        var screenshot: String? = null
        var installAccepted = false
        var launchAccepted = false
        var screenshotCaptured = false
        var reviewedLines = 0
        var screenshotLines = 0
        var installLines = 0
        var launchLines = 0
        var capturedLines = 0
        text.lineSequence().forEach { raw ->
            val line = raw.removeSuffix("\r")
            when {
                line.startsWith("Reviewed APK SHA-256: ") -> {
                    reviewedLines++
                    reviewed = line.removePrefix("Reviewed APK SHA-256: ").trim()
                }
                line.startsWith("Screenshot SHA-256: ") -> {
                    screenshotLines++
                    screenshot = line.removePrefix("Screenshot SHA-256: ").trim()
                }
                line == "Install: accepted" -> { installLines++; installAccepted = true }
                line == "Launch: accepted" -> { launchLines++; launchAccepted = true }
                line == "Screenshot: captured" -> { capturedLines++; screenshotCaptured = true }
            }
        }
        if (reviewedLines != 1 || screenshotLines != 1 || installLines > 1 || launchLines > 1 || capturedLines > 1) return null
        if (reviewed?.matches(sha) != true || screenshot?.matches(sha) != true) return null
        return ParsedReport(reviewed!!, screenshot!!, installAccepted, launchAccepted, screenshotCaptured)
    }

    fun isConfinedRelative(path: String): Boolean =
        path.startsWith(".clydevibe/device-tests/") && path.length <= 512 && path.none { it.isISOControl() } &&
            path.split('/').none { it.isEmpty() || it == "." || it == ".." } && '\\' !in path

    fun evaluate(
        reviewedApkDigest: String,
        commandOutput: String,
        reportFile: File?,
        screenshotFile: File?,
        projectRelativeReportPath: String?,
    ): Evaluation {
        val reportPaths = parseReportPaths(commandOutput)
        if (reportPaths.size != 1) return Evaluation(ReleaseLabHistory.Outcome.BLOCKED)
        val relative = projectRelativeReportPath?.takeIf { isConfinedRelative(it) }
            ?: return Evaluation(ReleaseLabHistory.Outcome.BLOCKED)
        if (reportFile == null || screenshotFile == null ||
            !isConfinedRegularFile(reportFile) || !isConfinedRegularFile(screenshotFile)
        ) {
            return Evaluation(ReleaseLabHistory.Outcome.BLOCKED, relative)
        }
        val readable = runCatching {
            val size = reportFile.length()
            if (size !in 1..MAX_REPORT_BYTES) return Evaluation(ReleaseLabHistory.Outcome.BLOCKED, relative)
            reportFile.readText(Charsets.UTF_8)
        }.getOrNull() ?: return Evaluation(ReleaseLabHistory.Outcome.BLOCKED, relative)

        val fields = parseReport(readable) ?: return Evaluation(ReleaseLabHistory.Outcome.BLOCKED, relative)
        if (fields.reviewedApkDigest != reviewedApkDigest) {
            return Evaluation(ReleaseLabHistory.Outcome.FAIL, relative)
        }
        val screenshotDigest = runCatching { FileUtil.sha256(screenshotFile) }.getOrNull()
            ?: return Evaluation(ReleaseLabHistory.Outcome.BLOCKED, relative)
        if (fields.screenshotDigest != screenshotDigest) {
            return Evaluation(ReleaseLabHistory.Outcome.FAIL, relative)
        }
        if (!fields.installAccepted || !fields.launchAccepted || !fields.screenshotCaptured) {
            return Evaluation(ReleaseLabHistory.Outcome.FAIL, relative)
        }
        val lines = commandOutput.lineSequence().map { it.removeSuffix("\r") }.toList()
        val reviewedLines = lines.filter { it.startsWith("Smoke evidence reviewed APK SHA-256: ") }
        val screenshotLines = lines.filter { it.startsWith("Smoke evidence screenshot SHA-256: ") }
        if (reviewedLines.size != 1 || reviewedLines.single() != "Smoke evidence reviewed APK SHA-256: $reviewedApkDigest" ||
            screenshotLines.size != 1 || screenshotLines.single() != "Smoke evidence screenshot SHA-256: $screenshotDigest"
        ) {
            return Evaluation(ReleaseLabHistory.Outcome.FAIL, relative)
        }
        return Evaluation(ReleaseLabHistory.Outcome.PASS, relative)
    }

    private fun isConfinedRegularFile(file: File): Boolean =
        file.isFile && runCatching { file.canonicalFile }.getOrNull()?.let { it == file } == true
}