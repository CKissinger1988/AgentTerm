package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class SmokeReportEvidenceTest {
    private val apkDigest = "a".repeat(64)

    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun reportText(screenshotDigest: String, install: Boolean = true, launch: Boolean = true, shot: Boolean = true) =
        buildString {
            appendLine("Reviewed APK SHA-256: $apkDigest")
            appendLine("Screenshot SHA-256: $screenshotDigest")
            appendLine("Package: dev.example")
            appendLine("Device: TEST")
            if (install) appendLine("Install: accepted")
            if (launch) appendLine("Launch: accepted")
            if (shot) appendLine("Screenshot: captured")
        }

    private fun commandOutput(reportPath: String, screenshotPath: String, screenshotDigest: String) =
        "Smoke report: $reportPath\r\n" +
            "Smoke evidence reviewed APK SHA-256: $apkDigest\r\n" +
            "Smoke evidence screenshot SHA-256: $screenshotDigest\r\n" +
            "Screenshot saved: $screenshotPath\r\n"

    @Test fun passesWhenReportMatchesReviewedApkAndScreenshotDigest() {
        val screenshotBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 1, 2, 3)
        val screenshotDigest = digest(screenshotBytes)
        val dir = Files.createTempDirectory("smoke-report").toFile()
        val screenshot = File(dir, "shot.png").apply { writeBytes(screenshotBytes) }
        val report = File(dir, "report.log").apply { writeText(reportText(screenshotDigest)) }
        val relative = ".clydevibe/device-tests/report.log"
        val evaluation = SmokeReportEvidence.evaluate(
            apkDigest,
            commandOutput(report.absolutePath, screenshot.absolutePath, screenshotDigest),
            report, screenshot, relative,
        )
        assertEquals(ReleaseLabHistory.Outcome.PASS, evaluation.outcome)
        assertEquals(relative, evaluation.projectRelativeReportPath)
        assertNotNull(SmokeReportEvidence.parseReport(report.readText()))
    }

    @Test fun failsWhenReportDigestMismatchesScreenshotFile() {
        val screenshot = File.createTempFile("shot", ".png").apply { writeBytes(byteArrayOf(7, 8, 9)) }
        val actualDigest = digest(byteArrayOf(7, 8, 9))
        val report = File.createTempFile("report", ".log").apply {
            writeText(reportText("b".repeat(64)))
        }
        val evaluation = SmokeReportEvidence.evaluate(
            apkDigest,
            commandOutput(report.absolutePath, screenshot.absolutePath, actualDigest),
            report, screenshot, ".clydevibe/device-tests/report.log",
        )
        assertEquals(ReleaseLabHistory.Outcome.FAIL, evaluation.outcome)
    }

    @Test fun blockedWhenDuplicateReportPathsAreEmitted() {
        val output = commandOutput("/tmp/a.log", "/tmp/a.png", "b".repeat(64)) +
            "Smoke report: /tmp/b.log\r\n"
        val evaluation = SmokeReportEvidence.evaluate(apkDigest, output, null, null, ".clydevibe/device-tests/a.log")
        assertEquals(ReleaseLabHistory.Outcome.BLOCKED, evaluation.outcome)
        assertEquals(2, SmokeReportEvidence.parseReportPaths(output).size)
    }

    @Test fun blockedWhenRelativeReportPathEscapesProject() {
        val evaluation = SmokeReportEvidence.evaluate(apkDigest, "", null, null, ".clydevibe/device-tests/../outside.log")
        assertEquals(ReleaseLabHistory.Outcome.BLOCKED, evaluation.outcome)
        assertFalse(SmokeReportEvidence.isConfinedRelative(".clydevibe/device-tests/../outside.log"))
    }

    @Test fun blockedWhenReportFileIsSymlink() {
        val dir = Files.createTempDirectory("smoke-report-link").toFile()
        val target = File(dir, "report.log").apply { writeText(reportText("b".repeat(64))) }
        val link = File(dir, "linked.log")
        runCatching { Files.createSymbolicLink(link.toPath(), target.toPath()) }.getOrElse { return }
        val screenshot = File(dir, "shot.png").apply { writeBytes(byteArrayOf(1)) }
        val digest = digest(byteArrayOf(1))
        val evaluation = SmokeReportEvidence.evaluate(
            apkDigest,
            commandOutput(link.absolutePath, screenshot.absolutePath, digest),
            link, screenshot, ".clydevibe/device-tests/linked.log",
        )
        assertEquals(ReleaseLabHistory.Outcome.BLOCKED, evaluation.outcome)
    }

    @Test fun failsWhenReviewedApkDigestDoesNotMatch() {
        val screenshotBytes = byteArrayOf(1, 2, 3)
        val screenshotDigest = digest(screenshotBytes)
        val dir = Files.createTempDirectory("smoke-report-apk").toFile()
        val screenshot = File(dir, "shot.png").apply { writeBytes(screenshotBytes) }
        val report = File(dir, "report.log").apply { writeText(reportText(screenshotDigest)) }
        val evaluation = SmokeReportEvidence.evaluate(
            "c".repeat(64),
            commandOutput(report.absolutePath, screenshot.absolutePath, screenshotDigest)
                .replace(apkDigest, "c".repeat(64)),
            report, screenshot, ".clydevibe/device-tests/report.log",
        )
        assertEquals(ReleaseLabHistory.Outcome.FAIL, evaluation.outcome)
    }

    @Test fun blockedWhenReportRepeatsDigestLines() {
        val screenshotBytes = byteArrayOf(4, 5, 6)
        val screenshotDigest = digest(screenshotBytes)
        val dir = Files.createTempDirectory("smoke-report-dup").toFile()
        val screenshot = File(dir, "shot.png").apply { writeBytes(screenshotBytes) }
        val report = File(dir, "report.log").apply {
            writeText(reportText(screenshotDigest) + "Reviewed APK SHA-256: $apkDigest\n")
        }
        val evaluation = SmokeReportEvidence.evaluate(
            apkDigest,
            commandOutput(report.absolutePath, screenshot.absolutePath, screenshotDigest),
            report, screenshot, ".clydevibe/device-tests/report.log",
        )
        assertEquals(ReleaseLabHistory.Outcome.BLOCKED, evaluation.outcome)
        assertNull(SmokeReportEvidence.parseReport(report.readText()))
    }

    @Test fun rejectsDotAndEmptyReportPathSegments() {
        assertFalse(SmokeReportEvidence.isConfinedRelative(".clydevibe/device-tests/./report.log"))
        assertFalse(SmokeReportEvidence.isConfinedRelative(".clydevibe/device-tests//report.log"))
    }

    @Test fun rejectsContradictoryOrDuplicateStatusFields() {
        val valid = reportText("b".repeat(64))
        for (line in listOf("Install: failed", "Launch: rejected", "Screenshot: missing", "Install:accepted")) {
            assertNull(SmokeReportEvidence.parseReport(valid + line + "\n"))
        }
        val failed = valid.replace("Install: accepted", "Install: failed")
        assertFalse(SmokeReportEvidence.parseReport(failed)!!.installAccepted)
    }
}
