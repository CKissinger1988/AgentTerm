package dev.clydevibe.ui

import java.util.Base64

/** Bounded per-project metadata and explicitly user-reported test results, keyed by APK digest. */
internal object ReleaseLabHistory {
    const val MAX_RECORDS = 80
    private const val MAX_ENCODED_CHARS = 400_000
    private val sha = Regex("[0-9a-f]{64}")

    enum class Check(val label: String) {
        INSTALL("Installation"), PHONE("Phone test"), DEX("Samsung DeX test"), EXTERNAL("Other external-display test"),
        SMOKE_COMMAND("Smoke command (install, launch, screenshot)"),
        SMOKE_SCREENSHOT_CONTENT("Smoke screenshot sampled content"),
        SMOKE_REPORT("Smoke report file (install, launch, screenshot)"),
        INSTALL_COMMAND("Install command (install -r)")
    }
    enum class Outcome(val label: String) { PASS("Passed"), FAIL("Failed"), BLOCKED("Blocked") }
    enum class Source {
        USER, AUTOMATED_SMOKE_COMMAND, AUTOMATED_INSTALL_COMMAND, AUTOMATED_SMOKE_SCREENSHOT,
        AUTOMATED_SMOKE_REPORT,
    }

    data class Record(
        val atMs: Long, val path: String, val digest: String, val size: Long,
        val packageId: String?, val versionName: String?, val versionCode: Long?,
        val check: Check? = null, val outcome: Outcome? = null,
        val signers: List<String> = emptyList(),
        val source: Source = Source.USER,
        val screenshotPath: String? = null,
        val screenshotDigest: String? = null,
        val screenshotStatus: ScreenshotContentVerifier.Status? = null,
        val smokeReportPath: String? = null,
    )

    fun fromMetadata(item: ApkReleaseLab.Metadata, now: Long): Record = Record(
        now, item.relativePath.take(512), item.fingerprint.sha256, item.fingerprint.size,
        item.packageName?.filterNot { it.isISOControl() }?.take(200), item.versionName?.filterNot { it.isISOControl() }?.take(120),
        item.versionCode, signers = completeSigners(item.signingCertificates),
    )

    /** Records only the reviewed smoke process exit status; it is not UI or hardware acceptance. */
    fun automatedSmokeResult(base: Record, exitCode: Int?, error: String?, now: Long): Record {
        require(base.check == null && base.outcome == null && base.source == Source.USER) {
            "Automated smoke results require an uninspected metadata baseline."
        }
        val outcome = when {
            exitCode == 0 && error == null -> Outcome.PASS
            exitCode != null && exitCode != 0 -> Outcome.FAIL
            else -> Outcome.BLOCKED
        }
        return base.copy(atMs = now, check = Check.SMOKE_COMMAND, outcome = outcome,
            source = Source.AUTOMATED_SMOKE_COMMAND)
    }

    /** Records only the reviewed install process exit status; it is not launch, UI or hardware acceptance. */
    fun automatedInstallResult(base: Record, exitCode: Int?, error: String?, now: Long): Record {
        require(base.check == null && base.outcome == null && base.source == Source.USER) {
            "Automated install results require an uninspected metadata baseline."
        }
        val outcome = when {
            exitCode == 0 && error == null -> Outcome.PASS
            exitCode != null && exitCode != 0 -> Outcome.FAIL
            else -> Outcome.BLOCKED
        }
        return base.copy(atMs = now, check = Check.INSTALL_COMMAND, outcome = outcome,
            source = Source.AUTOMATED_INSTALL_COMMAND)
    }

    /** Records bounded PNG-content evidence bound to this run's exact reviewed APK and capture line. */
    fun automatedSmokeScreenshotResult(
        base: Record,
        exitCode: Int?,
        output: String,
        reportedCapturePath: String,
        projectRelativeCapturePath: String,
        verified: ScreenshotContentVerifier.Result,
        now: Long,
    ): Record {
        require(base.check == null && base.outcome == null && base.source == Source.USER && exitCode == 0) {
            "Screenshot evidence requires a successful reviewed smoke run."
        }
        val lines = output.lineSequence().map { it.removeSuffix("\r") }.toList()
        val reviewedLines = lines.filter { it.startsWith("Smoke evidence reviewed APK SHA-256: ") }
        val screenshotHashLines = lines.filter { it.startsWith("Smoke evidence screenshot SHA-256: ") }
        val captureLines = lines.filter { it.startsWith("Screenshot saved: ") }
        require(reviewedLines.size == 1 && reviewedLines.single() ==
            "Smoke evidence reviewed APK SHA-256: ${base.digest}" && screenshotHashLines.size == 1 &&
            screenshotHashLines.single() == "Smoke evidence screenshot SHA-256: ${verified.sha256}" &&
            captureLines.size == 1 && captureLines.single() == "Screenshot saved: $reportedCapturePath") {
            "Smoke output does not bind this capture to the reviewed APK."
        }
        require(reportedCapturePath.startsWith("/") && reportedCapturePath.length <= 4096 &&
            reportedCapturePath.none { it.isISOControl() })
        require(projectRelativeCapturePath.startsWith(".clydevibe/device-tests/") &&
            projectRelativeCapturePath.length <= 512 && projectRelativeCapturePath.none { it.isISOControl() } &&
            projectRelativeCapturePath.split('/').none { it == ".." } && '\\' !in projectRelativeCapturePath)
        require(verified.sha256?.matches(sha) == true)
        val outcome = if (verified.status == ScreenshotContentVerifier.Status.CONTENT) Outcome.PASS else Outcome.BLOCKED
        return base.copy(atMs = now, check = Check.SMOKE_SCREENSHOT_CONTENT, outcome = outcome,
            source = Source.AUTOMATED_SMOKE_SCREENSHOT, screenshotPath = projectRelativeCapturePath,
            screenshotDigest = verified.sha256, screenshotStatus = verified.status)
    }

    /** Records bounded smoke-report file evidence after a successful reviewed smoke command. */
    fun automatedSmokeReportResult(
        base: Record,
        exitCode: Int?,
        evaluation: SmokeReportEvidence.Evaluation,
        now: Long,
    ): Record {
        require(base.check == null && base.outcome == null && base.source == Source.USER && exitCode == 0) {
            "Smoke report evidence requires a successful reviewed smoke run."
        }
        val path = evaluation.projectRelativeReportPath?.takeIf(SmokeReportEvidence::isConfinedRelative)
        if (evaluation.outcome == Outcome.PASS) {
            require(path != null) { "Passed smoke report evidence requires a confined report path." }
        }
        return base.copy(atMs = now, check = Check.SMOKE_REPORT, outcome = evaluation.outcome,
            source = Source.AUTOMATED_SMOKE_REPORT, smokeReportPath = path)
    }

    fun add(history: List<Record>, record: Record): List<Record> {
        require(valid(record))
        val previous = if (record.check == null) history.filterNot {
            it.check == null && it.digest == record.digest && it.path == record.path
        } else history
        return (listOf(record) + previous).sortedByDescending { it.atMs }.take(MAX_RECORDS)
    }

    private fun valid(item: Record): Boolean =
        item.atMs > 0 && sha.matches(item.digest) && item.size in 1L..ApkReleaseLab.MAX_INSPECT_BYTES &&
            item.path.isNotBlank() && item.path.length <= 512 && !item.path.startsWith("/") &&
            item.path.split('/').none { it == ".." } &&
            item.path.none { it.isISOControl() } && (item.packageId?.length ?: 0) <= 200 &&
            (item.versionName?.length ?: 0) <= 120 &&
            item.packageId?.none { it.isISOControl() } != false && item.versionName?.none { it.isISOControl() } != false &&
            (item.versionCode ?: 0) >= 0 &&
            ((item.screenshotPath == null && item.screenshotDigest == null && item.screenshotStatus == null) ||
                (item.screenshotPath?.startsWith(".clydevibe/device-tests/") == true && item.screenshotPath.length <= 512 &&
                    item.screenshotPath.none { it.isISOControl() } && item.screenshotPath.split('/').none { it == ".." } &&
                    '\\' !in item.screenshotPath &&
                    item.screenshotDigest?.let(sha::matches) == true && item.screenshotStatus != null)) &&
            (item.smokeReportPath == null || SmokeReportEvidence.isConfinedRelative(item.smokeReportPath)) &&
            (item.check == null) == (item.outcome == null) &&
            when (item.source) {
                Source.USER -> item.check != Check.SMOKE_COMMAND && item.check != Check.SMOKE_SCREENSHOT_CONTENT &&
                    item.check != Check.SMOKE_REPORT && item.check != Check.INSTALL_COMMAND &&
                    item.screenshotPath == null && item.screenshotDigest == null && item.screenshotStatus == null &&
                    item.smokeReportPath == null
                Source.AUTOMATED_SMOKE_COMMAND -> item.check == Check.SMOKE_COMMAND && item.outcome != null &&
                    item.screenshotPath == null && item.screenshotDigest == null && item.screenshotStatus == null &&
                    item.smokeReportPath == null
                Source.AUTOMATED_INSTALL_COMMAND -> item.check == Check.INSTALL_COMMAND && item.outcome != null &&
                    item.screenshotPath == null && item.screenshotDigest == null && item.screenshotStatus == null &&
                    item.smokeReportPath == null
                Source.AUTOMATED_SMOKE_SCREENSHOT -> item.check == Check.SMOKE_SCREENSHOT_CONTENT && item.outcome != null &&
                    item.screenshotPath != null && item.screenshotDigest != null && item.smokeReportPath == null &&
                    item.outcome == (if (item.screenshotStatus == ScreenshotContentVerifier.Status.CONTENT) Outcome.PASS else Outcome.BLOCKED)
                Source.AUTOMATED_SMOKE_REPORT -> item.check == Check.SMOKE_REPORT && item.outcome != null &&
                    item.screenshotPath == null && item.screenshotDigest == null && item.screenshotStatus == null &&
                    (item.outcome != Outcome.PASS || item.smokeReportPath != null)
            } &&
            item.signers.size <= 8 && item.signers.all(sha::matches)

    private fun field(value: String?): String = value?.let {
        Base64.getUrlEncoder().withoutPadding().encodeToString(it.toByteArray(Charsets.UTF_8))
    }.orEmpty()

    private fun decodeField(value: String): String? =
        value.takeIf { it.isNotEmpty() }?.let { String(Base64.getUrlDecoder().decode(it), Charsets.UTF_8) }

    // Never silently turn a partial or malformed signer set into a positive match.
    private fun completeSigners(signers: List<String>): List<String> =
        if (signers.any { !sha.matches(it) } || signers.distinct().size > 8) emptyList()
        else signers.distinct().sorted()

    private fun normalize(item: Record): Record = item.copy(signers = completeSigners(item.signers))

    fun encode(records: List<Record>): String = records.take(MAX_RECORDS).map(::normalize).filter(::valid).joinToString("\n") {
        listOf(it.atMs, field(it.path), it.digest, it.size, field(it.packageId), field(it.versionName),
            it.versionCode ?: "", it.check?.name.orEmpty(), it.outcome?.name.orEmpty(),
            it.signers.joinToString(","), it.source.name, field(it.screenshotPath), it.screenshotDigest.orEmpty(),
            it.screenshotStatus?.name.orEmpty(), field(it.smokeReportPath)).joinToString("\t")
    }

    fun decode(raw: String): List<Record> {
        if (raw.length > MAX_ENCODED_CHARS) return emptyList()
        return raw.lineSequence().take(MAX_RECORDS).mapNotNull { line ->
            runCatching {
                val fields = line.split('\t')
                require(fields.size in 9..15)
                Record(fields[0].toLong(), decodeField(fields[1]).orEmpty(), fields[2], fields[3].toLong(),
                    decodeField(fields[4]), decodeField(fields[5]), fields[6].takeIf { it.isNotEmpty() }?.toLong(),
                    fields[7].takeIf { it.isNotEmpty() }?.let { Check.valueOf(it) },
                    fields[8].takeIf { it.isNotEmpty() }?.let { Outcome.valueOf(it) },
                    completeSigners(fields.getOrNull(9)?.takeIf { it.isNotEmpty() }?.split(',').orEmpty()),
                    fields.getOrNull(10)?.takeIf { it.isNotEmpty() }
                        ?.let { runCatching { Source.valueOf(it) }.getOrNull() } ?: Source.USER,
                    decodeField(fields.getOrNull(11).orEmpty()), fields.getOrNull(12)?.takeIf { it.isNotEmpty() },
                    fields.getOrNull(13)?.takeIf { it.isNotEmpty() }?.let { ScreenshotContentVerifier.Status.valueOf(it) },
                    decodeField(fields.getOrNull(14).orEmpty())).takeIf(::valid)
            }.getOrNull()
        }.sortedByDescending { it.atMs }.toList()
    }

    data class HistoricalSignerMatch(val record: Record, val match: ApkReleaseLab.Match)

    /** Compare complete signer sets from distinct prior APKs of the same known package. */
    fun previousSigners(records: List<Record>, packageId: String?, excludeDigest: String? = null): List<Record> {
        if (packageId.isNullOrBlank()) return emptyList()
        return records.asSequence().filter { it.packageId == packageId && it.digest != excludeDigest }
            .sortedByDescending { it.atMs }.groupBy { it.digest }.values
            .map { group -> group.firstOrNull { completeSigners(it.signers).isNotEmpty() } ?: group.first() }
    }

    fun comparePrevious(records: List<Record>, packageId: String?, digest: String, signers: List<String>): List<HistoricalSignerMatch> =
        previousSigners(records, packageId, digest).map { record ->
            HistoricalSignerMatch(record, ApkReleaseLab.signingLineage(signers, completeSigners(record.signers)).match)
        }
}
