package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class ReleaseLabHistoryTest {
    private val record = ReleaseLabHistory.Record(10, "app/build/outputs/测试.apk", "a".repeat(64), 99,
        "dev.example", "1.0-alpha", 123)

    @Test fun recordsRoundTripAndRetainUserDeclaredOutcome() {
        val report = record.copy(atMs = 20, check = ReleaseLabHistory.Check.DEX, outcome = ReleaseLabHistory.Outcome.PASS)
        val history = ReleaseLabHistory.add(listOf(record), report)
        assertEquals(listOf(report, record), ReleaseLabHistory.decode(ReleaseLabHistory.encode(history)))
        val changedBytes = record.copy(atMs = 30, digest = "b".repeat(64))
        assertEquals(listOf(changedBytes, report, record), ReleaseLabHistory.add(history, changedBytes))
        val reinspection = record.copy(atMs = 40)
        assertEquals(listOf(reinspection, report), ReleaseLabHistory.add(history, reinspection))
    }

    @Test fun rejectsInvalidRecordsAndCapsHistory() {
        assertTrue(runCatching { ReleaseLabHistory.add(emptyList(), record.copy(path = "../outside.apk")) }.isFailure)
        assertTrue(runCatching { ReleaseLabHistory.add(emptyList(), record.copy(digest = "not a hash")) }.isFailure)
        assertTrue(runCatching { ReleaseLabHistory.add(emptyList(), record.copy(check = ReleaseLabHistory.Check.PHONE)) }.isFailure)
        assertEquals(listOf(record), ReleaseLabHistory.decode("broken record\n" + ReleaseLabHistory.encode(listOf(record))))
        var history = emptyList<ReleaseLabHistory.Record>()
        repeat(100) {
            history = ReleaseLabHistory.add(history, record.copy(atMs = it + 1L,
                check = ReleaseLabHistory.Check.INSTALL, outcome = ReleaseLabHistory.Outcome.BLOCKED))
        }
        assertEquals(ReleaseLabHistory.MAX_RECORDS, history.size)
        assertEquals(100L, history.first().atMs)
        assertEquals(history, ReleaseLabHistory.decode(ReleaseLabHistory.encode(history)))
    }

    @Test fun preservesSignerFingerprintsForLineageComparison() {
        val first = "1".repeat(64)
        val second = "2".repeat(64)
        val signed = record.copy(signers = listOf(first, second, second))
        val decoded = ReleaseLabHistory.decode(ReleaseLabHistory.encode(listOf(signed))).single()
        assertEquals(listOf(first, second), decoded.signers)
        assertEquals(listOf(decoded),
            ReleaseLabHistory.previousSigners(listOf(record, decoded), "dev.example"))
        assertTrue(ReleaseLabHistory.previousSigners(listOf(record, decoded), "dev.other").isEmpty())
        assertTrue(ReleaseLabHistory.previousSigners(listOf(record, decoded), null).isEmpty())
        assertTrue(ReleaseLabHistory.previousSigners(listOf(record, signed), "dev.example", record.digest).isEmpty())
        val malformed = signed.copy(signers = listOf(first, "not-a-hex-fingerprint"))
        assertTrue(runCatching { ReleaseLabHistory.add(emptyList(), malformed) }.isFailure)
        assertTrue(ReleaseLabHistory.decode(ReleaseLabHistory.encode(listOf(malformed))).single().signers.isEmpty())
        // Nine-field records from previous versions stay readable.
        val legacy = ReleaseLabHistory.encode(listOf(record)).substringBeforeLast('\t')
        assertEquals(record, ReleaseLabHistory.decode(legacy).single())
    }

    @Test fun automatedSmokeResultsStayDistinctFromUserReportsAndValidateOrigin() {
        val passed = ReleaseLabHistory.automatedSmokeResult(record, 0, null, 50)
        assertEquals(ReleaseLabHistory.Check.SMOKE_COMMAND, passed.check)
        assertEquals(ReleaseLabHistory.Outcome.PASS, passed.outcome)
        assertEquals(ReleaseLabHistory.Source.AUTOMATED_SMOKE_COMMAND, passed.source)
        assertEquals(listOf(passed), ReleaseLabHistory.decode(ReleaseLabHistory.encode(listOf(passed))))
        assertEquals(ReleaseLabHistory.Outcome.FAIL,
            ReleaseLabHistory.automatedSmokeResult(record, 1, null, 51).outcome)
        assertEquals(ReleaseLabHistory.Outcome.BLOCKED,
            ReleaseLabHistory.automatedSmokeResult(record, null, "runtime unavailable", 52).outcome)
        // Automated checks cannot be claimed as user reports, and automated records cannot alter their check.
        assertTrue(runCatching {
            ReleaseLabHistory.add(emptyList(), record.copy(check = ReleaseLabHistory.Check.SMOKE_COMMAND,
                outcome = ReleaseLabHistory.Outcome.PASS))
        }.isFailure)
        assertTrue(runCatching {
            ReleaseLabHistory.add(emptyList(), passed.copy(check = ReleaseLabHistory.Check.INSTALL))
        }.isFailure)
        assertTrue(runCatching { ReleaseLabHistory.automatedSmokeResult(passed, 0, null, 60) }.isFailure)
    }

    @Test fun automatedInstallResultsStayDistinctFromUserReportsAndSmokeEvidence() {
        val passed = ReleaseLabHistory.automatedInstallResult(record, 0, null, 50)
        assertEquals(ReleaseLabHistory.Check.INSTALL_COMMAND, passed.check)
        assertEquals(ReleaseLabHistory.Outcome.PASS, passed.outcome)
        assertEquals(ReleaseLabHistory.Source.AUTOMATED_INSTALL_COMMAND, passed.source)
        assertEquals(listOf(passed), ReleaseLabHistory.decode(ReleaseLabHistory.encode(listOf(passed))))
        assertEquals(ReleaseLabHistory.Outcome.FAIL,
            ReleaseLabHistory.automatedInstallResult(record, 1, null, 51).outcome)
        assertEquals(ReleaseLabHistory.Outcome.BLOCKED,
            ReleaseLabHistory.automatedInstallResult(record, null, "runtime unavailable", 52).outcome)
        // Automated install evidence must keep its install-only check and cannot be created from an already claimed record.
        assertTrue(runCatching {
            ReleaseLabHistory.add(emptyList(), passed.copy(check = ReleaseLabHistory.Check.SMOKE_COMMAND))
        }.isFailure)
        assertTrue(runCatching {
            ReleaseLabHistory.add(emptyList(), passed.copy(source = ReleaseLabHistory.Source.USER))
        }.isFailure)
        assertTrue(runCatching {
            ReleaseLabHistory.add(emptyList(), record.copy(check = ReleaseLabHistory.Check.INSTALL_COMMAND,
                outcome = ReleaseLabHistory.Outcome.PASS))
        }.isFailure)
        assertTrue(runCatching { ReleaseLabHistory.automatedInstallResult(passed, 0, null, 60) }.isFailure)
        val smoke = ReleaseLabHistory.automatedSmokeResult(record, 0, null, 70)
        assertTrue(runCatching {
            ReleaseLabHistory.add(emptyList(), smoke.copy(check = ReleaseLabHistory.Check.INSTALL_COMMAND))
        }.isFailure)
    }

    @Test fun automaticSmokeScreenshotEvidenceRequiresSuccessfulExactReviewedRunAndPersistsCaptureHash() {
        val verified = ScreenshotContentVerifier.Result(ScreenshotContentVerifier.Status.CONTENT,
            "b".repeat(64), 12, 12, "RGB · 8-bit", detail = "PNG decoded.")
        val smokeOutput = "Smoke evidence reviewed APK SHA-256: ${record.digest}\r\n" +
            "Smoke evidence screenshot SHA-256: ${verified.sha256}\r\n" +
            "Screenshot saved: /workspace/app/.clydevibe/device-tests/run_smoke.png\r\n"
        val capture = ReleaseLabHistory.automatedSmokeScreenshotResult(
            record, 0, smokeOutput, "/workspace/app/.clydevibe/device-tests/run_smoke.png",
            ".clydevibe/device-tests/run_smoke.png", verified, 60,
        )
        assertEquals(ReleaseLabHistory.Check.SMOKE_SCREENSHOT_CONTENT, capture.check)
        assertEquals(ReleaseLabHistory.Outcome.PASS, capture.outcome)
        assertEquals(ReleaseLabHistory.Source.AUTOMATED_SMOKE_SCREENSHOT, capture.source)
        assertEquals("b".repeat(64), capture.screenshotDigest)
        assertEquals(ScreenshotContentVerifier.Status.CONTENT, capture.screenshotStatus)
        assertEquals(capture, ReleaseLabHistory.decode(ReleaseLabHistory.encode(listOf(capture))).single())
        assertTrue(runCatching {
            ReleaseLabHistory.automatedSmokeScreenshotResult(record, 1, smokeOutput,
                "/workspace/app/.clydevibe/device-tests/run_smoke.png", ".clydevibe/device-tests/run_smoke.png", verified, 61)
        }.isFailure)
        assertTrue(runCatching {
            ReleaseLabHistory.automatedSmokeScreenshotResult(record, 0,
                smokeOutput.replaceFirst(record.digest, "c".repeat(64)),
                "/workspace/app/.clydevibe/device-tests/run_smoke.png", ".clydevibe/device-tests/run_smoke.png", verified, 61)
        }.isFailure)
        assertTrue(runCatching {
            ReleaseLabHistory.automatedSmokeScreenshotResult(record, 0,
                smokeOutput.replace(verified.sha256!!, "c".repeat(64)),
                "/workspace/app/.clydevibe/device-tests/run_smoke.png", ".clydevibe/device-tests/run_smoke.png", verified, 61)
        }.isFailure)
        assertTrue(runCatching {
            ReleaseLabHistory.automatedSmokeScreenshotResult(record, 0, smokeOutput,
                "/workspace/app/.clydevibe/device-tests/run_smoke.png", ".clydevibe/device-tests/../outside.png", verified, 61)
        }.isFailure)
        assertTrue(runCatching {
            ReleaseLabHistory.automatedSmokeScreenshotResult(record, 0,
                smokeOutput + "Screenshot saved: /workspace/app/.clydevibe/device-tests/old.png\r\n",
                "/workspace/app/.clydevibe/device-tests/run_smoke.png", ".clydevibe/device-tests/run_smoke.png", verified, 61)
        }.isFailure)
        assertTrue(runCatching {
            ReleaseLabHistory.automatedSmokeScreenshotResult(record, 0,
                smokeOutput + "Smoke evidence screenshot SHA-256: ${verified.sha256}\r\n",
                "/workspace/app/.clydevibe/device-tests/run_smoke.png", ".clydevibe/device-tests/run_smoke.png", verified, 61)
        }.isFailure)
        val blank = verified.copy(status = ScreenshotContentVerifier.Status.BLANK)
        val blockedBlank = ReleaseLabHistory.automatedSmokeScreenshotResult(record, 0, smokeOutput,
            "/workspace/app/.clydevibe/device-tests/run_smoke.png", ".clydevibe/device-tests/run_smoke.png", blank, 61)
        assertEquals(ReleaseLabHistory.Outcome.BLOCKED, blockedBlank.outcome)
        assertEquals(ScreenshotContentVerifier.Status.BLANK, blockedBlank.screenshotStatus)
    }

    @Test fun automatedSmokeReportResultsStayDistinctFromUserReportsAndPersistReportPath() {
        val passed = ReleaseLabHistory.automatedSmokeReportResult(record, 0,
            SmokeReportEvidence.Evaluation(ReleaseLabHistory.Outcome.PASS, ".clydevibe/device-tests/run.log"), 80)
        assertEquals(ReleaseLabHistory.Check.SMOKE_REPORT, passed.check)
        assertEquals(ReleaseLabHistory.Source.AUTOMATED_SMOKE_REPORT, passed.source)
        assertEquals(".clydevibe/device-tests/run.log", passed.smokeReportPath)
        assertEquals(passed, ReleaseLabHistory.decode(ReleaseLabHistory.encode(listOf(passed))).single())
        val blocked = ReleaseLabHistory.automatedSmokeReportResult(record, 0,
            SmokeReportEvidence.Evaluation(ReleaseLabHistory.Outcome.BLOCKED), 81)
        assertNull(blocked.smokeReportPath)
        assertTrue(runCatching {
            ReleaseLabHistory.add(emptyList(), record.copy(check = ReleaseLabHistory.Check.SMOKE_REPORT,
                outcome = ReleaseLabHistory.Outcome.PASS))
        }.isFailure)
        assertTrue(runCatching {
            ReleaseLabHistory.automatedSmokeReportResult(passed, 0,
                SmokeReportEvidence.Evaluation(ReleaseLabHistory.Outcome.PASS, ".clydevibe/device-tests/run.log"), 82)
        }.isFailure)
        assertTrue(runCatching {
            ReleaseLabHistory.automatedSmokeReportResult(record, 0,
                SmokeReportEvidence.Evaluation(ReleaseLabHistory.Outcome.PASS), 83)
        }.isFailure)
    }

    @Test fun comparesDistinctHistoricalApksWithoutUnioningSignerSets() {
        val a = "1".repeat(64)
        val b = "2".repeat(64)
        val first = record.copy(signers = listOf(a))
        val second = record.copy(atMs = 20, digest = "b".repeat(64), signers = listOf(b))
        val duplicate = first.copy(atMs = 30, check = ReleaseLabHistory.Check.PHONE,
            outcome = ReleaseLabHistory.Outcome.PASS)
        val unrelated = second.copy(packageId = "dev.other", digest = "c".repeat(64))
        val history = listOf(first, second, duplicate, unrelated)
        val matches = ReleaseLabHistory.comparePrevious(history, "dev.example", "d".repeat(64), listOf(a))
        assertEquals(2, matches.size)
        assertEquals(ApkReleaseLab.Match.SAME, matches.first { it.record.digest == first.digest }.match)
        assertEquals(ApkReleaseLab.Match.DIFFERENT, matches.first { it.record.digest == second.digest }.match)
        assertTrue(ReleaseLabHistory.comparePrevious(history, "dev.example", "d".repeat(64), listOf(a, b))
            .all { it.match == ApkReleaseLab.Match.DIFFERENT })
        assertTrue(ReleaseLabHistory.comparePrevious(history, null, "d".repeat(64), listOf(a)).isEmpty())
    }

    @Test fun unknownEvidenceSourceIsNotInterpretedAsUserAttestation() {
        val manual = record.copy(check = ReleaseLabHistory.Check.PHONE, outcome = ReleaseLabHistory.Outcome.PASS)
        val encoded = ReleaseLabHistory.encode(listOf(manual))
        assertTrue(ReleaseLabHistory.decode(encoded.replace("\tUSER\t", "\tUNKNOWN\t")).isEmpty())
        val legacy = encoded.split('\t').take(9).joinToString("\t")
        assertEquals(listOf(manual), ReleaseLabHistory.decode(legacy))
    }
}
