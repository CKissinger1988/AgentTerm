package dev.clydevibe.ui

import java.util.Base64

/** Bounded per-project metadata and explicitly user-reported test results, keyed by APK digest. */
internal object ReleaseLabHistory {
    const val MAX_RECORDS = 80
    private const val MAX_ENCODED_CHARS = 400_000
    private val sha = Regex("[0-9a-f]{64}")

    enum class Check(val label: String) {
        INSTALL("Installation"), PHONE("Phone test"), DEX("Samsung DeX test"), EXTERNAL("Other external-display test")
    }
    enum class Outcome(val label: String) { PASS("Passed"), FAIL("Failed"), BLOCKED("Blocked") }

    data class Record(
        val atMs: Long, val path: String, val digest: String, val size: Long,
        val packageId: String?, val versionName: String?, val versionCode: Long?,
        val check: Check? = null, val outcome: Outcome? = null,
    )

    fun fromMetadata(item: ApkReleaseLab.Metadata, now: Long): Record = Record(
        now, item.relativePath.take(512), item.fingerprint.sha256, item.fingerprint.size,
        item.packageName?.filterNot { it.isISOControl() }?.take(200), item.versionName?.filterNot { it.isISOControl() }?.take(120), item.versionCode,
    )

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
            (item.check == null) == (item.outcome == null)

    private fun field(value: String?): String = value?.let {
        Base64.getUrlEncoder().withoutPadding().encodeToString(it.toByteArray(Charsets.UTF_8))
    }.orEmpty()

    private fun decodeField(value: String): String? =
        value.takeIf { it.isNotEmpty() }?.let { String(Base64.getUrlDecoder().decode(it), Charsets.UTF_8) }

    fun encode(records: List<Record>): String = records.take(MAX_RECORDS).filter(::valid).joinToString("\n") {
        listOf(it.atMs, field(it.path), it.digest, it.size, field(it.packageId), field(it.versionName),
            it.versionCode ?: "", it.check?.name.orEmpty(), it.outcome?.name.orEmpty()).joinToString("\t")
    }

    fun decode(raw: String): List<Record> {
        if (raw.length > MAX_ENCODED_CHARS) return emptyList()
        return raw.lineSequence().take(MAX_RECORDS).mapNotNull { line ->
            runCatching {
                val fields = line.split('\t')
                require(fields.size == 9)
                Record(fields[0].toLong(), decodeField(fields[1]).orEmpty(), fields[2], fields[3].toLong(),
                    decodeField(fields[4]), decodeField(fields[5]), fields[6].takeIf { it.isNotEmpty() }?.toLong(),
                    fields[7].takeIf { it.isNotEmpty() }?.let { Check.valueOf(it) },
                    fields[8].takeIf { it.isNotEmpty() }?.let { Outcome.valueOf(it) }).takeIf(::valid)
            }.getOrNull()
        }.sortedByDescending { it.atMs }.toList()
    }
}
