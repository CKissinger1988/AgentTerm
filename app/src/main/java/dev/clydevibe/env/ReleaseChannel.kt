package dev.clydevibe.env

/** Alpha version names carry the Android versionCode, not a misleading SemVer build order. */
object ReleaseChannel {
    private val alpha = Regex("""([0-9]+\.[0-9]+\.[0-9]+)-alpha\.([0-9]+)""")
    private val stable = Regex("""[0-9]+\.[0-9]+\.[0-9]+""")
    private val legacyTest = Regex("""[0-9]+\.[0-9]+\.[0-9]+-test\.[0-9]+""")
    enum class Channel { AUTO, ALPHA, STABLE;
        companion object {
            fun parse(value: String?): Channel = entries.firstOrNull { it.name == value } ?: AUTO
        }
    }
    data class Candidate(val tag: String, val prerelease: Boolean, val url: String)
    data class Selection(val version: String, val url: String)

    fun select(
        currentVersion: String,
        installedCode: Long,
        candidates: List<Candidate>,
        channel: Channel = Channel.AUTO,
    ): Selection? = when (channel) {
        Channel.AUTO -> selectAuto(currentVersion, installedCode, candidates)
        Channel.ALPHA -> selectAlpha(installedCode, candidates)
        Channel.STABLE -> selectStable(currentVersion, candidates)
    }

    private fun selectAlpha(installedCode: Long, candidates: List<Candidate>): Selection? =
        candidates.asSequence().filter { it.prerelease && it.tag.startsWith("test-v") }
            .mapNotNull { candidate ->
                val version = candidate.tag.removePrefix("test-v")
                val code = alpha.matchEntire(version)?.groupValues?.get(2)?.toLongOrNull()
                    ?: return@mapNotNull null
                if (code <= installedCode || code > Int.MAX_VALUE) return@mapNotNull null
                code to Selection(version, candidate.url)
            }.maxByOrNull { it.first }?.second

    private fun selectStable(currentVersion: String, candidates: List<Candidate>): Selection? {
        if (!stable.matches(currentVersion) && !alpha.matches(currentVersion) && !legacyTest.matches(currentVersion)) return null
        return candidates.asSequence().filter { !it.prerelease && it.tag.startsWith("v") }
            .mapNotNull { candidate ->
                val version = candidate.tag.removePrefix("v")
                // A stable release with the same base version is newer than its Alpha.
                // The downloaded APK must still have a higher Android version code.
                if (!stable.matches(version) || VersionComparator.compare(version, currentVersion) <= 0) null
                else Selection(version, candidate.url)
            }.maxWithOrNull { a, b -> VersionComparator.compare(a.version, b.version) }
    }

    private const val downloadPrefix = "https://github.com/CKissinger1988/ClydeVibe/releases/download/"

    fun versionForDownloadUrl(url: String): String? {
        if (!url.startsWith(downloadPrefix)) return null
        val asset = url.removePrefix(downloadPrefix).split('/')
        if (asset.size != 2 || !asset[1].endsWith(".apk", ignoreCase = true) ||
            asset[1].any { it == '?' || it == '#' || it == '%' || it.isISOControl() }) return null
        val tag = asset[0]
        return when {
            tag.startsWith("test-v") -> tag.removePrefix("test-v").takeIf { alpha.matches(it) }
            tag.startsWith("v") -> tag.removePrefix("v").takeIf { stable.matches(it) }
            else -> null
        }
    }

    /** The downloaded metadata must agree with the selected release tag. */
    fun matchesDownload(url: String, version: String?, code: Long): Boolean {
        val expected = versionForDownloadUrl(url) ?: return false
        if (expected != version || code <= 0 || code > Int.MAX_VALUE) return false
        val expectedAlphaCode = alpha.matchEntire(expected)?.groupValues?.get(2)?.toLongOrNull()
        return !alpha.matches(expected) || expectedAlphaCode == code
    }

    private fun selectAuto(currentVersion: String, installedCode: Long, candidates: List<Candidate>): Selection? {
        if (alpha.matches(currentVersion) || currentVersion.contains("-test.")) return selectAlpha(installedCode, candidates)
        if (!stable.matches(currentVersion)) return null
        return selectStable(currentVersion, candidates)
    }
}
